package ru.itmo.lawfirm.service;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.api.Requests.LlmInput;
import ru.itmo.lawfirm.model.*;
import ru.itmo.lawfirm.repository.*;

@Service
public class SettingsService {
  private final LlmSettingRepository llm;
  private final LicenseActivationRepository licenses;
  private final String settingsKey;
  private final EntityManager em;
  private final SqlFunctionRepository sql;

  public SettingsService(
      LlmSettingRepository llm,
      LicenseActivationRepository licenses,
      @Value("${lawfirm.settings-key}") String settingsKey,
      EntityManager em,
      SqlFunctionRepository sql) {
    this.llm = llm;
    this.licenses = licenses;
    this.settingsKey = settingsKey;
    this.em = em;
    this.sql = sql;
  }

  @Transactional(readOnly = true)
  public List<LlmSetting> llmSettings() {
    return llm.findAll();
  }

  @Transactional(readOnly = true)
  public List<LicenseActivation> licenseActivations() {
    return licenses.findAll();
  }

  @Transactional
  public LlmSetting save(LlmInput in, int actor) {
    java.net.URI uri;
    try {
      uri = java.net.URI.create(in.baseUrl());
    } catch (IllegalArgumentException ex) {
      throw ApiException.bad("Invalid base URL");
    }
    if ((!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme()))
        || uri.getHost() == null) throw ApiException.bad("Invalid base URL");
    sql.lockWorkflow();
    if (in.model().isBlank() || in.provider().isBlank())
      throw ApiException.bad("Заполните провайдера и модель");
    byte[] cipher =
        in.apiToken().isBlank()
            ? llm.findFirstByOrderByIdDesc()
                .filter(
                    s ->
                        s.baseUrl.equals(in.baseUrl())
                            && s.provider.equals(in.provider())
                            && s.apiTokenEncrypted.length > 0
                            && s.apiTokenEncrypted[0] == 1)
                .orElseThrow(() -> ApiException.bad("Для этого подключения нужен новый токен"))
                .apiTokenEncrypted
            : encrypt(in.apiToken());
    llm.findByIsActiveTrue()
        .forEach(
            x -> {
              x.isActive = false;
              x.updatedBy = actor;
            });
    llm.flush();
    LlmSetting s = new LlmSetting();
    s.provider = in.provider();
    s.baseUrl = in.baseUrl();
    s.model = in.model();
    s.apiTokenEncrypted = cipher;
    s.isActive = in.active();
    s.updatedBy = actor;
    llm.saveAndFlush(s);
    em.refresh(s);
    return s;
  }

  // Only the deployment-configured GigaChat endpoint can receive a credential.
  public void probe(ru.itmo.lawfirm.integration.GigaChatClient client) {
    var s =
        llm.findFirstByOrderByIdDesc()
            .orElseThrow(() -> ApiException.conflict("Сначала настройте GigaChat"));
    if (!s.isActive || !"GigaChat".equalsIgnoreCase(s.provider) || !client.base().equals(s.baseUrl))
      throw ApiException.conflict("Включите и сохраните настройки GigaChat");
    String key;
    try {
      var bytes = s.apiTokenEncrypted;
      if (bytes.length < 30 || bytes[0] != 1) throw new IllegalStateException();
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(Base64.getDecoder().decode(settingsKey), "AES"),
          new GCMParameterSpec(128, bytes, 1, 12));
      key = new String(cipher.doFinal(bytes, 13, bytes.length - 13), StandardCharsets.UTF_8);
    } catch (Exception e) {
      throw new ApiException(
          org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
          "Проверьте ключ шифрования настроек");
    }
    client.probe(s.model, key);
  }

  private byte[] encrypt(String token) {
    try {
      byte[] key = Base64.getDecoder().decode(settingsKey);
      if (key.length != 32) throw new IllegalArgumentException();
      byte[] nonce = new byte[12];
      new SecureRandom().nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
      byte[] data = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
      return java.nio.ByteBuffer.allocate(1 + nonce.length + data.length)
          .put((byte) 1)
          .put(nonce)
          .put(data)
          .array();
    } catch (Exception ex) {
      throw new ApiException(
          org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
          "Шифрование настроек не настроено");
    }
  }
}
