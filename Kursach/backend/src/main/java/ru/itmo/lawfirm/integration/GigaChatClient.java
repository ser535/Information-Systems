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

/** An explicit, content-free connectivity check. No access to case data. */
@Component
public class GigaChatClient {
  private final String oauth, base, scope;
  private final ObjectMapper json;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

  public GigaChatClient(
      @Value("${lawfirm.gigachat-oauth:https://ngw.devices.sberbank.ru:9443/api/v2/oauth}")
          String oauth,
      @Value("${lawfirm.gigachat-base:https://api.giga.chat/v1}") String base,
      @Value("${GIGACHAT_SCOPE:GIGACHAT_API_PERS}") String scope,
      ObjectMapper json) {
    this.oauth = oauth;
    this.base = base;
    this.scope = scope;
    this.json = json;
  }

  public String base() {
    return base;
  }

  private HttpRequest.Builder request(String url) {
    return HttpRequest.newBuilder(URI.create(url))
        .timeout(Duration.ofSeconds(12))
        .header("Accept", "application/json");
  }

  private com.fasterxml.jackson.databind.JsonNode post(HttpRequest.Builder request, String body)
      throws Exception {
    var response =
        http.send(
            request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200)
      throw new ApiException(
          HttpStatus.BAD_GATEWAY, "GigaChat отклонил запрос. Проверьте ключ, тариф и модель.");
    return json.readTree(response.body());
  }

  public void probe(String model, String key) {
    try {
      var access =
          post(
                  request(oauth)
                      .header("Content-Type", "application/x-www-form-urlencoded")
                      .header("RqUID", UUID.randomUUID().toString())
                      .header("Authorization", "Basic " + key),
                  "scope="
                      + java.net.URLEncoder.encode(scope, java.nio.charset.StandardCharsets.UTF_8))
              .path("access_token");
      if (!access.isTextual() || access.asText().isBlank()) throw new IllegalStateException();
      var body =
          json.writeValueAsString(
              Map.of(
                  "model",
                  model,
                  "messages",
                  List.of(Map.of("role", "user", "content", "Ответь одним словом ОК.")),
                  "max_tokens",
                  8,
                  "stream",
                  false));
      var answer =
          post(
                  request(base + "/chat/completions")
                      .header("Content-Type", "application/json")
                      .header("Authorization", "Bearer " + access.asText()),
                  body)
              .path("choices")
              .path(0)
              .path("message")
              .path("content");
      if (!answer.isTextual() || answer.asText().isBlank()) throw new IllegalStateException();
    } catch (ApiException ex) {
      throw ex;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw unavailable();
    } catch (HttpTimeoutException ex) {
      throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "GigaChat не ответил вовремя");
    } catch (Exception ex) {
      throw unavailable();
    }
  }

  private ApiException unavailable() {
    return new ApiException(
        HttpStatus.BAD_GATEWAY,
        "Не удалось получить ответ GigaChat. Проверьте подключение и сертификаты.");
  }
}
