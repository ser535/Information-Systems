package ru.itmo.lexflow.license;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.*;
import jakarta.websocket.*;
import jakarta.websocket.server.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.*;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;

@Component
public class RequestLog extends Endpoint implements HttpSessionListener {
  private static final Logger log = LoggerFactory.getLogger(RequestLog.class);
  private final ObjectMapper json;
  private final AtomicLong ids = new AtomicLong();
  private final Deque<Entry> recent = new ArrayDeque<>();
  private final Map<Session, HttpSession> peers = new ConcurrentHashMap<>();
  private int port;

  RequestLog(ObjectMapper json) {
    this.json = json;
  }

  // This is the entire wire format. Raw requests, signatures and signed responses never enter it.
  record Entry(
      long id, long at, String action, Long license, String name, int status, String result) {}

  final class Trace {
    private final long id = ids.incrementAndGet();
    private final long at = System.currentTimeMillis();
    private String action;
    private Long license;
    private String name;
    private Map<String, Object> updated;
    String result;

    void captureChange(LicenseStore store, long id) {
      if (!peers.isEmpty()) updated = store.summary(id);
    }

    Trace(String action) {
      this.action = action;
      log.info("#{} Входящий запрос /api/v1/licenses/{}", id, action);
      publish(new Entry(id, at, action, null, null, 0, "pending"), null);
    }

    void identify(long number, String recipient) {
      license = number;
      name = recipient;
    }

    void firstActivation() {
      action = "first";
    }

    void finish(int status, String outcome) {
      log.info(
          "#{} {} HTTP {} {} лицензия={} получатель={}",
          id,
          action.equals("first") ? "Первая активация" : action,
          status,
          outcome,
          Objects.toString(license, "—"),
          Objects.toString(name, "—"));
      publish(
          new Entry(id, at, action, license, name, status, outcome),
          status == 200 ? updated : null);
    }
  }

  Trace start(String action) {
    return new Trace(action);
  }

  private synchronized void publish(Entry entry, Map<String, Object> updated) {
    recent.removeIf(e -> e.id() == entry.id());
    recent.addFirst(entry);
    if (recent.size() > 100) recent.removeLast();
    if (peers.isEmpty()) return;
    com.fasterxml.jackson.databind.node.ObjectNode message = json.valueToTree(entry);
    if (updated != null) message.set("updated", json.valueToTree(updated));
    String text = message.toString();
    peers.forEach((s, http) -> send(s, http, text));
  }

  @EventListener
  public void install(ServletWebServerInitializedEvent event) throws DeploymentException {
    port = event.getWebServer().getPort();
    var container =
        (ServerContainer)
            event
                .getApplicationContext()
                .getServletContext()
                .getAttribute(ServerContainer.class.getName());
    container.addEndpoint(
        ServerEndpointConfig.Builder.create(RequestLog.class, "/api/admin/requests")
            .configurator(
                new ServerEndpointConfig.Configurator() {
                  @Override
                  public <T> T getEndpointInstance(Class<T> type) {
                    return type.cast(RequestLog.this);
                  }

                  @Override
                  public boolean checkOrigin(String origin) {
                    return ("http://127.0.0.1:" + port).equals(origin)
                        || ("http://localhost:" + port).equals(origin);
                  }

                  @Override
                  public void modifyHandshake(
                      ServerEndpointConfig cfg, HandshakeRequest req, HandshakeResponse res) {
                    if (req.getHttpSession() != null)
                      cfg.getUserProperties().put("session", req.getHttpSession());
                  }
                })
            .build());
  }

  @Override
  public synchronized void onOpen(Session session, EndpointConfig config) {
    if (!(config.getUserProperties().get("session") instanceof HttpSession http)) {
      close(session, 4001);
      return;
    }
    session.getAsyncRemote().setSendTimeout(5000);
    peers.put(session, http);
    send(session, http, json.valueToTree(recent).toString());
  }

  private boolean authorized(HttpSession http) {
    try {
      Object ctx =
          http.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
      if (!(ctx instanceof SecurityContext security)) return false;
      var auth = security.getAuthentication();
      return auth != null
          && auth.isAuthenticated()
          && auth.getAuthorities().stream()
              .anyMatch(a -> "ROLE_SUPERADMIN".equals(a.getAuthority()));
    } catch (IllegalStateException expired) {
      return false;
    }
  }

  private void send(Session s, HttpSession http, String text) {
    if (!authorized(http)) {
      close(s, 4001);
      return;
    }
    try {
      s.getAsyncRemote()
          .sendText(
              text,
              result -> {
                if (!result.isOK()) close(s, 1011);
              });
    } catch (RuntimeException e) {
      close(s, 1011);
    }
  }

  @Override
  public void sessionDestroyed(HttpSessionEvent event) {
    peers.forEach(
        (s, http) -> {
          if (http.getId().equals(event.getSession().getId())) close(s, 4001);
        });
  }

  @Override
  public void onClose(Session session, CloseReason reason) {
    peers.remove(session);
  }

  private void close(Session s, int code) {
    peers.remove(s);
    try {
      s.close(new CloseReason(CloseReason.CloseCodes.getCloseCode(code), ""));
    } catch (Exception ignored) {
    }
  }
}
