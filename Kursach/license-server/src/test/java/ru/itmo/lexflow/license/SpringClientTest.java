package ru.itmo.lexflow.license;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("client")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SpringClientTest {
  @TempDir static Path root;
  @Autowired LicenseStore store;
  @Autowired ObjectMapper json;
  @LocalServerPort int issuerPort;
  private static final String PG_PORT = System.getenv("PGPORT");
  private static final String PASSWORD = UUID.randomUUID().toString();
  private Path jar;
  private int port;
  private Process child;
  private HttpClient client;
  private String csrf;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry props) throws Exception {
    new LicenseStore(root).initialize();
    props.add("LEXFLOW_ISSUER_DIR", root::toString);
  }

  private void checkDatabase(String name) throws Exception {
    assertEquals("127.0.0.1", System.getenv("PGHOST"));
    assertTrue(PG_PORT.matches("[0-9]{1,5}"));
    assertTrue(name.matches("lex_test_[a-z0-9_]+"));
    Process p =
        new ProcessBuilder("psql", "-XAt", "-d", name, "-c", "select count(*) from users").start();
    assertEquals(0, p.waitFor());
    assertEquals(
        "0", new String(p.getInputStream().readAllBytes()).trim(), "A fresh database is required");
  }

  private JsonNode start(String database, String key) throws Exception {
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      port = socket.getLocalPort();
    }
    var pb =
        new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-jar",
            jar.toString());
    pb.directory(root.toFile());
    var env = pb.environment();
    env.put("DB_URL", "jdbc:postgresql://127.0.0.1:" + PG_PORT + "/" + database);
    env.put("DB_USER", System.getenv("PGUSER"));
    env.put("DB_PASSWORD", System.getenv("PGPASSWORD"));
    env.put("LICENSE_REQUIRED", "true");
    env.put("LICENSE_URL", "http://127.0.0.1:" + issuerPort + "/api/v1/licenses");
    env.put("LICENSE_PUBLIC_KEY", store.signer().publicText);
    env.put("LICENSE_IDENTITY_DIR", root.resolve(database).toString());
    env.put("SERVER_ADDRESS", "127.0.0.1");
    env.put("SERVER_PORT", Integer.toString(port));
    env.put("LEXFLOW_SETUP_KEY", key);
    env.put("LEXFLOW_ADMIN_LOGIN", "admin");
    env.put("LEXFLOW_ADMIN_PASSWORD", PASSWORD);
    env.put("LEXFLOW_SETUP", "false");
    child = pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
    client =
        HttpClient.newBuilder()
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
            .build();
    csrf = null;
    for (int i = 0; i < 120; i++) {
      assertTrue(child.isAlive(), "Client failed to start");
      try {
        csrf = call("auth/csrf", null, 200).get("token").asText();
        break;
      } catch (ConnectException e) {
        Thread.sleep(250);
      }
    }
    assertNotNull(csrf);
    return call("auth/login", Map.of("login", "admin", "password", PASSWORD), 200);
  }

  JsonNode call(String path, Object body, int expected) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/" + path))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json");
    if (csrf != null) request.header("X-XSRF-TOKEN", csrf);
    if (body != null)
      request.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
    var result = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    assertEquals(expected, result.statusCode(), path);
    return json.readTree(result.body());
  }

  @AfterEach
  void stop() throws Exception {
    if (child != null && child.isAlive()) {
      child.destroy();
      if (!child.waitFor(15, TimeUnit.SECONDS)) child.destroyForcibly().waitFor();
    }
  }

  @Test
  void transferBetweenTwoBackends() throws Exception {
    String a = System.getenv("PGDATABASE"), b = System.getenv("PGDATABASE_SECOND");
    assertNotEquals(a, b);
    checkDatabase(a);
    checkDatabase(b);
    jar =
        Path.of(
                System.getenv()
                    .getOrDefault("LEXFLOW_JAR", "../backend/build/libs/lawfirm-backend-0.1.0.jar"))
            .toRealPath();
    var issued = store.issue("ООО «Маяк»", 1, null);
    assertEquals(1, start(a, issued.key()).at("/license/maxUsers").asInt());
    var staff =
        Map.of("name", "Lawyer", "login", "lawyer", "password", UUID.randomUUID().toString());
    call("admin/users", staff, 409);
    store.change(issued.number(), "limit", 2L);
    assertEquals(2, call("admin/sync", Map.of(), 200).at("/license/maxUsers").asInt());
    call("admin/users", staff, 200);
    store.change(issued.number(), "revoke", null);
    assertFalse(call("admin/sync", Map.of(), 200).at("/license/valid").asBoolean());
    call("persons", null, 423);
    store.change(issued.number(), "restore", null);
    assertTrue(call("admin/sync", Map.of(), 200).at("/license/valid").asBoolean());
    assertFalse(call("admin/deactivate", Map.of(), 200).at("/license/valid").asBoolean());
    stop();
    assertTrue(start(b, issued.key()).at("/license/valid").asBoolean());
    assertTrue(call("admin/sync", Map.of(), 200).at("/license/valid").asBoolean());
    stop();
    start(a, "");
    assertFalse(call("admin/sync", Map.of(), 200).at("/license/valid").asBoolean());
    assertEquals(
        Files.readAllLines(root.resolve(b).resolve("identity")).getFirst(),
        store.list().getFirst().get("installation"));
  }
}
