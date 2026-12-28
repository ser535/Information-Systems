package ru.itmo.lexflow.license;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LicenseServerTest {
  @TempDir static Path home;
  @Autowired LicenseStore store;
  @Autowired ObjectMapper mapper;
  @LocalServerPort int port;
  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  private LicenseStore.Issued issued;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry props) throws Exception {
    new LicenseStore(home).initialize();
    props.add("LEXFLOW_ISSUER_DIR", home::toString);
  }

  record Device(String id, KeyPair pair) {
    static Device create() throws Exception {
      var generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return new Device(UUID.randomUUID().toString(), generator.generateKeyPair());
    }
  }

  private static Device first, second;

  @BeforeAll
  static void setup() throws Exception {
    first = Device.create();
    second = Device.create();
  }

  @BeforeEach
  void issue() {
    issued = store.issue("ООО «Маяк»", 3, null);
  }

  record Packet(byte[] body, String signature) {}

  Packet request(String action, Device device, Map<String, Object> extra) throws Exception {
    Map<String, Object> body = new TreeMap<>();
    body.put("action", action);
    body.put("activationKey", issued.key());
    body.put("installationId", device.id());
    body.put("timestamp", Instant.now().getEpochSecond());
    body.put("nonce", UUID.randomUUID().toString());
    body.put(
        "publicKey", Base64.getEncoder().encodeToString(device.pair().getPublic().getEncoded()));
    body.putAll(extra);
    var bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(body);
    var signature = Signature.getInstance("SHA256withRSA");
    signature.initSign(device.pair().getPrivate());
    signature.update(bytes);
    return new Packet(bytes, Base64.getEncoder().encodeToString(signature.sign()));
  }

  HttpRequest.Builder endpoint(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
  }

  HttpResponse<String> send(String action, Packet packet) throws Exception {
    var req =
        endpoint("/api/v1/licenses/" + action)
            .header("Content-Type", "application/json")
            .header("X-Installation-Signature", packet.signature())
            .POST(HttpRequest.BodyPublishers.ofByteArray(packet.body()))
            .build();
    return CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
  }

  int status(HttpRequest.Builder req) throws Exception {
    return CLIENT.send(req.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  JsonNode call(String action, Device device) throws Exception {
    var packet = request(action, device, Map.of());
    var reply = send(action, packet);
    assertEquals(200, reply.statusCode());
    var parts = mapper.readTree(reply.body()).get("jwtToken").asText().split("\\.");
    var decode = Base64.getUrlDecoder();
    assertEquals("RS256", mapper.readTree(decode.decode(parts[0])).get("alg").asText());
    var signature = Signature.getInstance("SHA256withRSA");
    var pub =
        java.security.KeyFactory.getInstance("RSA")
            .generatePublic(
                new java.security.spec.X509EncodedKeySpec(
                    Base64.getDecoder().decode(store.signer().publicText)));
    signature.initVerify(pub);
    signature.update(
        (parts[0] + "." + parts[1]).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    assertTrue(signature.verify(decode.decode(parts[2])));
    var claims = mapper.readTree(decode.decode(parts[1]));
    var original = mapper.readTree(packet.body());
    assertEquals(original.get("nonce"), claims.get("nonce"));
    assertEquals(device.id(), claims.get("sub").asText());
    assertEquals(SigningKey.digest(issued.key()), claims.get("keyHash").asText());
    assertEquals(
        SigningKey.digest(original.get("publicKey").asText()), claims.get("keyId").asText());
    assertFalse(claims.has("name"));
    assertEquals("lawfirm-license", claims.get("iss").asText());
    assertEquals("lawfirm", claims.get("aud").asText());
    assertTrue(claims.path("exp").asLong() > Instant.now().getEpochSecond());
    return claims;
  }

  @Test
  void contract() throws Exception {
    assertEquals(200, status(endpoint("/health")));
    assertEquals(404, status(endpoint("/admin")));
    var url = "/api/v1/licenses/activate";
    assertEquals(405, status(endpoint(url)));
    assertEquals(415, status(endpoint(url).POST(HttpRequest.BodyPublishers.noBody())));
    var packet = request("activate", first, Map.of());
    assertEquals(
        413, send("activate", new Packet(new byte[8193], packet.signature())).statusCode());
    assertEquals(400, send("sync", packet).statusCode());
    var changed = packet.body().clone();
    changed[1] = ' ';
    assertEquals(401, send("activate", new Packet(changed, packet.signature())).statusCode());
    assertEquals(
        401,
        status(
            endpoint(url)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(packet.body()))));
    for (var bad :
        List.<Map<String, Object>>of(
            Map.of("timestamp", Long.MIN_VALUE),
            Map.of("timestamp", Instant.now().getEpochSecond() + 350),
            Map.of("nonce", "x"),
            Map.of("timestamp", "bad"),
            Map.of("extra", true),
            Map.of("publicKey", "???"))) {
      assertEquals(400, send("activate", request("activate", first, bad)).statusCode());
    }
    assertEquals(
        403,
        send("activate", request("activate", first, Map.of("activationKey", "unknown")))
            .statusCode());
    assertEquals(1, store.history(issued.number()).size());
  }

  private void race(Packet a, Packet b, String error) throws Exception {
    try (var pool = Executors.newFixedThreadPool(2)) {
      var barrier = new CyclicBarrier(2);
      var results =
          List.of(a, b).stream()
              .map(
                  p ->
                      pool.submit(
                          () -> {
                            barrier.await();
                            return send("activate", p);
                          }))
              .toList();
      var codes = new ArrayList<Integer>();
      for (var f : results) {
        var reply = f.get(10, TimeUnit.SECONDS);
        codes.add(reply.statusCode());
        if (reply.statusCode() == 409)
          assertEquals(error, mapper.readTree(reply.body()).path("error").asText());
      }
      assertEquals(List.of(200, 409), codes.stream().sorted().toList());
    }
  }

  @Test
  void twoDevices() throws Exception {
    race(
        request("activate", first, Map.of()),
        request("activate", second, Map.of()),
        "already_bound");
  }

  @Test
  void replayAndRetry() throws Exception {
    var p = request("activate", first, Map.of());
    race(p, p, "replayed_request");
    assertEquals(409, send("activate", p).statusCode());
    assertEquals(3, call("activate", first).path("maxUsers").asInt());
  }

  @Test
  void transfer() throws Exception {
    assertEquals(403, send("sync", request("sync", first, Map.of())).statusCode());
    call("activate", first);
    assertEquals(403, send("deactivate", request("deactivate", second, Map.of())).statusCode());
    assertEquals(
        403,
        send("sync", request("sync", second, Map.of("installationId", first.id()))).statusCode());
    assertEquals("deactivated", call("deactivate", first).path("status").asText());
    call("activate", second);
    for (String action : List.of("deactivate", "sync"))
      assertEquals("deactivated", call(action, first).path("status").asText());
    assertEquals("active", call("sync", second).path("status").asText());
    store.change(issued.number(), "release", null);
    assertEquals("deactivated", call("sync", second).path("status").asText());
    assertEquals("active", call("activate", first).path("status").asText());
  }

  @Test
  void revokeAndRenew() throws Exception {
    var initial = call("activate", first);
    assertEquals(72 * 3600, initial.path("exp").asLong() - initial.path("iat").asLong());
    long id = issued.number();
    store.change(id, "limit", 5L);
    assertEquals(5, call("sync", first).path("maxUsers").asInt());
    store.change(id, "revoke", null);
    var revoked = call("sync", first);
    assertEquals("revoked", revoked.path("status").asText());
    assertFalse(revoked.has("maxUsers"));
    store.change(id, "restore", null);
    store.change(id, "expiry", 1L);
    assertEquals("revoked", call("sync", first).path("status").asText());
    long until = Instant.now().getEpochSecond() + 6000;
    store.change(id, "expiry", until);
    assertEquals(until, call("sync", first).path("exp").asLong());
    assertThrows(IllegalStateException.class, store::initialize);
    assertThrows(IllegalArgumentException.class, () -> Console.positive("0"));
  }
}
