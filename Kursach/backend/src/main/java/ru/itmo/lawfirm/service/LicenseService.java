package ru.itmo.lawfirm.service;

import com.fasterxml.jackson.databind.*;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.*;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.integration.*;
import ru.itmo.lawfirm.model.LicenseActivation;
import ru.itmo.lawfirm.repository.LicenseActivationRepository;

@Service
public class LicenseService {
  private final LicenseActivationRepository licenses;
  private final LicenseClient client;
  private final ObjectMapper json;
  private final String publicKey, issuer, audience;
  private final boolean required;
  // Temporary, explicit offline delivery mode. No local fallback for remote licensing.
  private final String localDigest;
  private static final String LOCAL_SLOT = "lexflow-local-v1";

  public boolean localMode() {
    return !localDigest.isEmpty();
  }

  private static String digest(String key) {
    try {
      return java.util.HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private LicenseActivation activateLocal(String key) {
    if (!MessageDigest.isEqual(
        localDigest.getBytes(StandardCharsets.US_ASCII),
        digest(key).getBytes(StandardCharsets.US_ASCII)))
      throw ApiException.bad("Неверный ключ лицензии");
    var row = licenses.findByActivationKey(LOCAL_SLOT).orElseGet(LicenseActivation::new);
    row.activationKey = LOCAL_SLOT;
    row.jwtToken = digest(LOCAL_SLOT + ":" + localDigest);
    row.lastSuccessfulSync = Instant.now();
    return licenses.saveAndFlush(row);
  }

  private final EntityManager em;
  private final Installation installation;

  public LicenseService(
      LicenseActivationRepository licenses,
      LicenseClient client,
      ObjectMapper json,
      EntityManager em,
      Installation installation,
      @Value("${lawfirm.license-public-key}") String publicKey,
      @Value("${lawfirm.license-issuer}") String issuer,
      @Value("${lawfirm.license-audience}") String audience,
      @Value("${lawfirm.license-required}") boolean required,
      @Value("${lawfirm.local-license-digest:}") String localDigest) {
    this.licenses = licenses;
    this.client = client;
    this.json = json;
    this.em = em;
    this.installation = installation;
    this.publicKey = publicKey;
    this.issuer = issuer;
    this.audience = audience;
    this.localDigest = localDigest;
    if (!localDigest.isEmpty() && !localDigest.matches("[a-f0-9]{64}"))
      throw new IllegalStateException("Некорректная конфигурация лицензии");
    this.required = required || localMode();
  }

  public record Status(
      boolean required, boolean valid, Instant lastSuccessfulSync, Integer maxUsers) {}

  public void lock() {
    em.createNativeQuery("select pg_advisory_xact_lock(42390)").getSingleResult();
  }

  private LicenseActivation current() {
    return em.createQuery(
            "select a from LicenseActivation a where a.activationKey <> :slot and a.jwtToken is not"
                + " null order by a.lastSuccessfulSync desc nulls last,a.id desc",
            LicenseActivation.class)
        .setParameter("slot", LOCAL_SLOT)
        .setMaxResults(1)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  @Transactional
  public LicenseActivation activate(String activationKey) {
    if (activationKey == null
        || activationKey.isBlank()
        || activationKey.length() > 32
        || LOCAL_SLOT.equals(activationKey)) throw ApiException.bad("Проверьте ключ лицензии");
    if (localMode()) return activateLocal(activationKey);
    lock();
    var old = current();
    installation.load(old == null);
    var row = licenses.findByActivationKey(activationKey).orElseGet(LicenseActivation::new);
    row.activationKey = activationKey;
    return exchange("activate", row, old);
  }

  @Transactional
  public LicenseActivation sync(long id) {
    return refresh(id, "sync");
  }

  @Transactional
  public LicenseActivation refresh(long id, String action) {
    if (localMode()) throw ApiException.conflict("Локальная лицензия не требует синхронизации");
    lock();
    var row = current();
    if (row == null || (id != 0 && row.id != id))
      throw ApiException.missing("Нет текущей активации");
    return exchange(action, row, row);
  }

  private LicenseActivation exchange(String action, LicenseActivation row, LicenseActivation old) {
    var reply = client.request(action, row.activationKey);
    Instant now = Instant.now();
    JsonNode claims = verify(reply.token(), row.activationKey, now);
    if (claims == null || !reply.nonce().equals(claims.path("nonce").asText()))
      throw new ApiException(HttpStatus.BAD_GATEWAY, "Некорректный ответ сервера лицензий");
    String state = claims.path("status").asText();
    if ("deactivate".equals(action) && !"deactivated".equals(state))
      throw ApiException.conflict("Сервер не подтвердил деактивацию");
    if (!"active".equals(state) && row != old) throw ApiException.bad("Лицензия не активна");

    em.createQuery(
            "update LicenseActivation a set a.jwtToken=null where a.activationKey<>:key and"
                + " a.activationKey<>:slot and a.jwtToken is not null")
        .setParameter("key", row.activationKey)
        .setParameter("slot", LOCAL_SLOT)
        .executeUpdate();
    row.jwtToken = reply.token();
    row.lastSuccessfulSync = "active".equals(state) ? now : null;
    return licenses.saveAndFlush(row);
  }

  @Transactional
  public boolean scheduledRefresh() {
    if (!required || localMode()) return false;
    lock();
    var row = current();
    if (row == null || row.lastSuccessfulSync == null) return false;
    var now = Instant.now();
    var claims = verify(row.jwtToken, row.activationKey, now);
    if (claims != null && !"active".equals(claims.path("status").asText())) return false;
    if (claims != null
        && row.lastSuccessfulSync.plus(Duration.ofHours(6)).isAfter(now)
        && claims.path("exp").asLong() > now.plusSeconds(300).getEpochSecond()) return false;
    exchange("sync", row, row);
    return true;
  }

  @Transactional(readOnly = true)
  public Status status() {
    if (localMode()) {
      var local =
          licenses
              .findByActivationKey(LOCAL_SLOT)
              .filter(row -> digest(LOCAL_SLOT + ":" + localDigest).equals(row.jwtToken));
      return new Status(
          true, local.isPresent(), local.map(row -> row.lastSuccessfulSync).orElse(null), null);
    }
    if (!required) return new Status(false, false, null, null);
    var row = current();
    Instant now = Instant.now();
    Instant last = row == null ? null : row.lastSuccessfulSync;
    var claims =
        last == null || last.isAfter(now) || !last.plus(Duration.ofHours(72)).isAfter(now)
            ? null
            : verify(row.jwtToken, row.activationKey, now);
    boolean valid = claims != null && "active".equals(claims.path("status").asText());
    return new Status(true, valid, last, valid ? claims.path("maxUsers").intValue() : null);
  }

  private JsonNode verify(String token, String activationKey, Instant now) {
    if (token == null || publicKey.isBlank()) return null;
    try {
      String[] parts = token.split("\\.", -1);
      if (parts.length != 3) return null;
      var dec = Base64.getUrlDecoder();
      JsonNode header = json.readTree(dec.decode(parts[0]));
      if (!"RS256".equals(header.path("alg").asText())) return null;
      var key =
          KeyFactory.getInstance("RSA")
              .generatePublic(
                  new X509EncodedKeySpec(
                      Base64.getDecoder().decode(publicKey.replaceAll("\\s", ""))));
      Signature sig = Signature.getInstance("SHA256withRSA");
      sig.initVerify(key);
      sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
      if (!sig.verify(dec.decode(parts[2]))) return null;
      JsonNode claims = json.readTree(dec.decode(parts[1]));
      if (!issuer.equals(claims.path("iss").asText())
          || !installation.id().equals(claims.path("sub").asText())
          || !digest(activationKey).equals(claims.path("keyHash").asText())
          || !digest(installation.publicKey()).equals(claims.path("keyId").asText())) return null;
      JsonNode aud = claims.path("aud");
      boolean allowed = aud.isTextual() && audience.equals(aud.asText());
      if (aud.isArray()) for (JsonNode a : aud) if (audience.equals(a.asText())) allowed = true;
      if (!allowed
          || !claims.path("exp").isIntegralNumber()
          || claims.path("exp").asLong() <= now.getEpochSecond()) return null;
      if (claims.has("nbf")
          && (!claims.path("nbf").canConvertToLong()
              || !claims.path("nbf").isIntegralNumber()
              || claims.path("nbf").asLong() > now.getEpochSecond())) return null;
      var limit = claims.path("maxUsers");
      var state = claims.path("status").asText();
      if (!java.util.Set.of("active", "revoked", "deactivated").contains(state)) return null;
      if (state.equals("active")
          && (!limit.isIntegralNumber() || !limit.canConvertToInt() || limit.intValue() < 1))
        return null;
      return claims;
    } catch (Exception ex) {
      return null;
    }
  }
}
