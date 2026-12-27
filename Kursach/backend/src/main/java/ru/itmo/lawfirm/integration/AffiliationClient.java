package ru.itmo.lawfirm.integration;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AffiliationClient {
    public record Company(Integer personId, String name, String inn, String ogrn) {
    }

    public record Request(Company opponent, List<Company> protectedClients) {
    }

    public record Decision(String result, String reason) {
    }

    private final String url, token;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public AffiliationClient(@Value("${lawfirm.affiliation-url}") String url, @Value("${lawfirm.affiliation-token}") String token, ObjectMapper json) {
        this.url = url;
        this.token = token;
        this.json = json;
    }

    public boolean configured(){ return !url.isBlank(); }

    public Decision check(Company opponent, List<Company> clients) {
        if (opponent == null || clients.isEmpty())
            return new Decision("ok", "No corporate affiliation candidates in the configured scope");
        if (url.isBlank())
            return new Decision("warning", "Corporate affiliation check requires a configured registry or documented manual review");
        try {
            var req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(new Request(opponent, clients))));
            if (!token.isBlank()) req.header("Authorization", "Bearer " + token);
            var response = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return unknown();
            JsonNode n = json.readTree(response.body());
            String result = n.path("result").asText(), reason = n.path("reason").asText();
            if (!List.of("ok", "blocked", "warning").contains(result) || reason.isBlank()) return unknown();
            return new Decision(result, reason);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return unknown();
        } catch (Exception ex) {
            return unknown();
        }
    }

    private Decision unknown() {
        return new Decision("warning", "External affiliation result unavailable or incomplete; manual review required");
    }
}
