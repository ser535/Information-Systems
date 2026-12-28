package ru.itmo.lawfirm.integration;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.itmo.lawfirm.api.ApiException;

@Component
public final class Installation {
  private final Path directory;
  private UUID id;
  private PrivateKey key;
  private String publicKey;

  public Installation(@Value("${lawfirm.identity-dir}") String directory) {
    this.directory = directory.isBlank() ? null : Path.of(directory);
  }

  public synchronized void load(boolean create) {
    if (key != null) return;
    if (directory == null)
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Не задан LICENSE_IDENTITY_DIR");
    try {
      Path file = directory.resolve("identity");
      if (create && Files.notExists(file)) {
        Files.createDirectories(directory);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var temp =
            Files.createTempFile(
                directory,
                "identity-",
                ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
          Files.writeString(
              temp,
              UUID.randomUUID()
                  + "\n"
                  + Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
          try {
            Files.createLink(file, temp);
          } catch (FileAlreadyExistsException concurrent) {
            /* Another process won. */
          }
        } finally {
          Files.deleteIfExists(temp);
        }
      }
      var lines = Files.readAllLines(file);
      if (lines.size() != 2) throw new IllegalStateException();
      id = UUID.fromString(lines.get(0));
      var factory = KeyFactory.getInstance("RSA");
      var privateKey =
          (RSAPrivateCrtKey)
              factory.generatePrivate(
                  new PKCS8EncodedKeySpec(Base64.getDecoder().decode(lines.get(1))));
      var pub =
          factory.generatePublic(
              new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
      publicKey = Base64.getEncoder().encodeToString(pub.getEncoded());
      key = privateKey;
    } catch (Exception e) {
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "Не удалось прочитать идентификатор установки. Восстановите том identity из резервной"
              + " копии.");
    }
  }

  public String id() {
    load(false);
    return id.toString();
  }

  public String publicKey() {
    load(false);
    return publicKey;
  }

  public String sign(byte[] data) throws GeneralSecurityException {
    load(false);
    var signer = Signature.getInstance("SHA256withRSA");
    signer.initSign(key);
    signer.update(data);
    return Base64.getEncoder().encodeToString(signer.sign());
  }
}
