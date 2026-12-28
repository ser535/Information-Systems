package ru.itmo.lexflow.license;

import static java.nio.charset.StandardCharsets.*;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.*;
import java.util.*;

final class SigningKey {
  private final PrivateKey key;
  final String publicText;

  private SigningKey(PrivateKey key) throws GeneralSecurityException {
    this.key = key;
    var rsa = (RSAPrivateCrtKey) key;
    var pub =
        KeyFactory.getInstance("RSA")
            .generatePublic(new RSAPublicKeySpec(rsa.getModulus(), rsa.getPublicExponent()));
    publicText = Base64.getEncoder().encodeToString(pub.getEncoded());
  }

  static SigningKey generate(Path file) throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(3072);
    var key = generator.generateKeyPair().getPrivate();
    String pem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    createPrivateFile(file);
    Files.writeString(file, pem, US_ASCII, StandardOpenOption.WRITE);
    return new SigningKey(key);
  }

  static void createPrivateFile(Path file) throws java.io.IOException {
    Files.createFile(
        file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
  }

  static SigningKey load(Path file) throws Exception {
    if (!PosixFilePermissions.fromString("rw-------")
        .containsAll(Files.getPosixFilePermissions(file)))
      throw new IllegalStateException(
          "Закройте доступ других пользователей к issuer.pem (chmod 600).");
    var pem =
        Files.readString(file, US_ASCII)
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .replaceAll("\\s", "");
    var privateKey =
        KeyFactory.getInstance("RSA")
            .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
    return new SigningKey(privateKey);
  }

  static String digest(String value) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  String sign(byte[] payload) {
    try {
      var encoder = Base64.getUrlEncoder().withoutPadding();
      String header =
          encoder.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(US_ASCII));
      String data = header + "." + encoder.encodeToString(payload);
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(key);
      signature.update(data.getBytes(US_ASCII));
      return data + "." + encoder.encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
