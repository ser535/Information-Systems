package ru.itmo.lawfirm.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.itmo.lawfirm.api.ApiException;

@Component
public class LicenseClient {
  private final String url;
  private final ObjectMapper json;
  private final Installation installation;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

  public LicenseClient(
      @Value("${lawfirm.license-url}") String url, ObjectMapper json, Installation installation) {
    this.url = url.replaceAll("/+$", "");
    this.json = json;
    this.installation = installation;
  }

  public record Reply(String token, String nonce) {}

  public Reply request(String action, String activationKey) {
    if (url.isBlank())
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Сервис лицензирования не настроен");
    try {
      var uri = URI.create(url + "/" + action);
      boolean loopback = "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
      boolean dockerHost = url.equals("http://host.docker.internal:8787/api/v1/licenses");
      if (uri.getHost() == null
          || uri.getRawUserInfo() != null
          || uri.getRawQuery() != null
          || uri.getRawFragment() != null
          || !("https".equals(uri.getScheme()) || loopback || dockerHost))
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Проверьте адрес сервера лицензий");
      var nonce = UUID.randomUUID().toString();
      byte[] data =
          json.writeValueAsBytes(
              Map.of(
                  "action",
                  action,
                  "activationKey",
                  activationKey,
                  "installationId",
                  installation.id(),
                  "publicKey",
                  installation.publicKey(),
                  "nonce",
                  nonce,
                  "timestamp",
                  java.time.Instant.now().getEpochSecond()));
      var request =
          HttpRequest.newBuilder(uri)
              .timeout(Duration.ofSeconds(8))
              .header("Content-Type", "application/json")
              .header("X-Installation-Signature", installation.sign(data))
              .POST(HttpRequest.BodyPublishers.ofByteArray(data))
              .build();
      var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
      try (var stream = response.body()) {
        byte[] bytes = stream.readNBytes(16385);
        if (bytes.length > 16384) throw unavailable();
        var body = json.readTree(bytes);
        if (response.statusCode() != 200) {
          String error = body.path("error").asText();
          if (response.statusCode() == 403 && error.equals("invalid_license"))
            throw ApiException.bad("Неверный ключ лицензии");
          if (response.statusCode() == 409 && error.equals("already_bound"))
            throw ApiException.conflict("Лицензия уже привязана к другой установке");
          if (response.statusCode() == 400 && error.equals("clock_skew"))
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Проверьте системное время");
          throw unavailable();
        }
        String token = body.path("jwtToken").asText();
        if (token.isBlank()) throw unavailable();
        return new Reply(token, nonce);
      }
    } catch (ApiException ex) {
      throw ex;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw unavailable();
    } catch (Exception ex) {
      throw unavailable();
    }
  }

  private ApiException unavailable() {
    return new ApiException(
        HttpStatus.BAD_GATEWAY, "Сервер лицензирования недоступен или вернул неверный ответ");
  }
}
