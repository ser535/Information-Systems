package ru.itmo.lexflow.license;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

record LicenseRequest(
    String action,
    String keyHash,
    String installationId,
    String keyId,
    String nonce,
    long timestamp) {
  private static final Set<String> FIELDS =
      Set.of("action", "activationKey", "installationId", "publicKey", "nonce", "timestamp");
  private static final ObjectMapper STRICT =
      new ObjectMapper()
          .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  private static void require(boolean valid) {
    if (!valid) throw new IllegalArgumentException();
  }

  private static String uuid(String text) {
    UUID uuid = UUID.fromString(text);
    require(uuid.version() == 4 && uuid.variant() == 2 && uuid.toString().equals(text));
    return text;
  }

  static LicenseRequest authenticate(String action, byte[] raw, String signature)
      throws IOException, GeneralSecurityException {
    var utf8 = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw));
    var json = STRICT.readTree(utf8.toString());
    require(json.isObject() && json.size() == FIELDS.size());
    for (String field : FIELDS) {
      var value = json.path(field);
      if (field.equals("timestamp")) require(value.isIntegralNumber() && value.canConvertToLong());
      else require(value.isTextual());
    }
    require(action.equals(json.get("action").textValue()));
    String key = json.get("activationKey").textValue();
    require(key.matches("[a-zA-Z0-9_-]{1,32}"));
    String device = uuid(json.get("installationId").textValue());
    String nonce = uuid(json.get("nonce").textValue());
    String publicKey = json.get("publicKey").textValue();
    var der = Base64.getDecoder().decode(publicKey);
    RSAPublicKey pub =
        (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    require(
        pub.getModulus().bitLength() == 2048
            && Base64.getEncoder().encodeToString(pub.getEncoded()).equals(publicKey));
    if (signature == null || signature.isEmpty()) throw new SignatureException();
    var verifier = Signature.getInstance("SHA256withRSA");
    verifier.initVerify(pub);
    verifier.update(raw);
    if (!verifier.verify(Base64.getDecoder().decode(signature))) throw new SignatureException();
    return new LicenseRequest(
        action,
        SigningKey.digest(key),
        device,
        SigningKey.digest(publicKey),
        nonce,
        json.get("timestamp").longValue());
  }
}
