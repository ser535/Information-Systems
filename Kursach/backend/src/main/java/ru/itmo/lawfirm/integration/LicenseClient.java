package ru.itmo.lawfirm.integration;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ru.itmo.lawfirm.api.ApiException;
import org.springframework.http.HttpStatus;

@Component
public class LicenseClient {
    private final String url;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public LicenseClient(@Value("${lawfirm.license-url}") String url, ObjectMapper json) {
        this.url = url;
        this.json = json;
    }

    public String sync(String activationKey) {
        if (url.isBlank()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"Сервис лицензирования не настроен");
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("activationKey", activationKey)))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException();
            String token = json.readTree(response.body()).path("jwtToken").asText();
            if (token.isBlank()) throw new IllegalStateException();
            return token;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception ex) {
            throw unavailable();
        }
    }

    private ApiException unavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "Licensing server unavailable or invalid response");
    }
}
