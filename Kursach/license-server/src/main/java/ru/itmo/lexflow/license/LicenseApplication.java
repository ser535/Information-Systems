package ru.itmo.lexflow.license;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Bean;

@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
public class LicenseApplication {
  public static void main(String[] args) throws Exception {
    var params = new java.util.ArrayList<>(java.util.Arrays.asList(args));
    String home = Console.option(params, "--data", null);
    if (home != null) System.setProperty("LEXFLOW_ISSUER_DIR", home);
    if (params.isEmpty()
        || params.getFirst().equals("serve")
        || params.getFirst().startsWith("--server.")) {
      if (!params.isEmpty() && params.getFirst().equals("serve")) params.removeFirst();
      String port = Console.option(params, "--port", null);
      if (port != null) params.add("--server.port=" + Console.positive(port));
      params.add("--server.address=127.0.0.1");
      SpringApplication.run(LicenseApplication.class, params.toArray(String[]::new));
    } else {
      try {
        Console.run(args);
      } catch (Exception e) {
        System.err.println("Ошибка: " + e.getMessage());
        System.exit(1);
      }
    }
  }

  @Bean
  LicenseStore store(@Value("${LEXFLOW_ISSUER_DIR:data}") Path dir) {
    return new LicenseStore(dir);
  }

  @Bean
  SigningKey signingKey(LicenseStore store) throws Exception {
    return store.signer();
  }
}
