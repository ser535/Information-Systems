package ru.itmo.lawfirm.service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import jakarta.persistence.EntityManager;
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

    public SettingsService(LlmSettingRepository llm, LicenseActivationRepository licenses, @Value("${lawfirm.settings-key}") String settingsKey,
                           EntityManager em, SqlFunctionRepository sql) {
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
        if ((!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null)
            throw ApiException.bad("Invalid base URL");
        sql.lockWorkflow();
        byte[] cipher = encrypt(in.apiToken());
        if (in.active()) llm.findAll().stream().filter(x -> x.isActive).forEach(x -> {
            x.isActive = false;
            x.updatedBy = actor;
        });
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

    private byte[] encrypt(String token) {
        try {
            byte[] key = Base64.getDecoder().decode(settingsKey);
            if (key.length != 32) throw new IllegalArgumentException();
            byte[] nonce = new byte[12];
            new SecureRandom().nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            byte[] data = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return java.nio.ByteBuffer.allocate(1 + nonce.length + data.length).put((byte) 1).put(nonce).put(data).array();
        } catch (Exception ex) {
            throw ApiException.bad("Set SETTINGS_KEY to a base64-encoded 32-byte encryption key");
        }
    }
}
