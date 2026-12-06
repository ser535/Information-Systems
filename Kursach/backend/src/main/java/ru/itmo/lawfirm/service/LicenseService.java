package ru.itmo.lawfirm.service;

import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.Base64;

import com.fasterxml.jackson.databind.*;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.integration.LicenseClient;
import ru.itmo.lawfirm.model.LicenseActivation;
import ru.itmo.lawfirm.repository.LicenseActivationRepository;

@Service
public class LicenseService {
    private final LicenseActivationRepository licenses;
    private final LicenseClient client;
    private final ObjectMapper json;
    private final String publicKey, issuer, audience;
    private final boolean required;
    private final EntityManager em;

    public LicenseService(LicenseActivationRepository licenses, LicenseClient client, ObjectMapper json, EntityManager em,
                          @Value("${lawfirm.license-public-key}") String publicKey, @Value("${lawfirm.license-issuer}") String issuer,
                          @Value("${lawfirm.license-audience}") String audience, @Value("${lawfirm.license-required}") boolean required) {
        this.licenses = licenses;
        this.client = client;
        this.json = json;
        this.em = em;
        this.publicKey = publicKey;
        this.issuer = issuer;
        this.audience = audience;
        this.required = required;
    }

    public record Status(boolean required, boolean valid, Instant lastSuccessfulSync) {
    }

    @Transactional
    public LicenseActivation activate(String activationKey) {
        if (activationKey == null || activationKey.isBlank() || activationKey.length() > 32)
            throw ApiException.bad("Invalid activation key");
        String token = client.sync(activationKey);
        if (!verify(token, activationKey, Instant.now()))
            throw ApiException.conflict("License token failed signature or claims validation");
        LicenseActivation l = licenses.findByActivationKey(activationKey).orElseGet(LicenseActivation::new);
        l.activationKey = activationKey;
        l.jwtToken = token;
        l.lastSuccessfulSync = Instant.now();
        licenses.saveAndFlush(l);
        em.refresh(l);
        return l;
    }

    @Transactional
    public LicenseActivation sync(long id) {
        var l = licenses.findById(id).orElseThrow(() -> ApiException.missing("License not found"));
        return activate(l.activationKey);
    }

    @Transactional(readOnly = true)
    public Status status() {
        Instant now = Instant.now();
        var latest = licenses.findAll().stream().filter(l -> l.lastSuccessfulSync != null && !l.lastSuccessfulSync.isAfter(now))
                .filter(l -> !l.lastSuccessfulSync.plus(Duration.ofHours(72)).isBefore(now))
                .filter(l -> verify(l.jwtToken, l.activationKey, now)).max(java.util.Comparator.comparing(l -> l.lastSuccessfulSync));
        return new Status(required, latest.isPresent(), latest.map(l -> l.lastSuccessfulSync).orElse(null));
    }

    private boolean verify(String token, String activationKey, Instant now) {
        if (token == null || publicKey.isBlank()) return false;
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) return false;
            var dec = Base64.getUrlDecoder();
            JsonNode header = json.readTree(dec.decode(parts[0]));
            if (!"RS256".equals(header.path("alg").asText())) return false;
            var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey.replaceAll("\\s", ""))));
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(key);
            sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!sig.verify(dec.decode(parts[2]))) return false;
            JsonNode claims = json.readTree(dec.decode(parts[1]));
            if (!issuer.equals(claims.path("iss").asText()) || !activationKey.equals(claims.path("sub").asText()))
                return false;
            JsonNode aud = claims.path("aud");
            boolean allowed = aud.isTextual() && audience.equals(aud.asText());
            if (aud.isArray()) for (JsonNode a : aud) if (audience.equals(a.asText())) allowed = true;
            if (!allowed || !claims.path("exp").isIntegralNumber() || claims.path("exp").asLong() <= now.getEpochSecond())
                return false;
            return !claims.has("nbf") || (claims.path("nbf").isIntegralNumber() && claims.path("nbf").asLong() <= now.getEpochSecond());
        } catch (Exception ex) {
            return false;
        }
    }
}
