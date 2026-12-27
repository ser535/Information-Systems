package ru.itmo.lawfirm.live;

import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.*;
import jakarta.websocket.server.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.*;

@Component
@Profile("!legacy")
public class Events extends Endpoint {
  private final Map<Session, HttpSession> peers = new ConcurrentHashMap<>();
  private final ExecutorService sender = Executors.newSingleThreadExecutor();
  private final ReentrantLock commitOrder = new ReentrantLock();
  private final StreamClock clock;
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Events.class);
  private final Workspace workspace;
  private final Data db;

  Events(Workspace workspace, Data db, StreamClock clock) {
    this.clock = clock;
    this.workspace = workspace;
    this.db = db;
  }

  @EventListener
  public void install(ServletWebServerInitializedEvent e) throws Exception {
    var container =
        (ServerContainer)
            e.getApplicationContext()
                .getServletContext()
                .getAttribute(ServerContainer.class.getName());
    container.addEndpoint(
        ServerEndpointConfig.Builder.create(Events.class, "/api/events")
            .configurator(
                new ServerEndpointConfig.Configurator() {
                  @Override
                  public <T> T getEndpointInstance(Class<T> type) {
                    return type.cast(Events.this);
                  }

                  @Override
                  public void modifyHandshake(
                      ServerEndpointConfig cfg, HandshakeRequest req, HandshakeResponse response) {
                    if (req.getHttpSession() != null)
                      cfg.getUserProperties().put("session", req.getHttpSession());
                  }
                })
            .build());
  }

  @Override
  public void onOpen(Session session, EndpointConfig config) {
    if (!(config.getUserProperties().get("session") instanceof HttpSession http)) {
      close(session, 4001);
      return;
    }
    session.getAsyncRemote().setSendTimeout(8000);
    var cursor = session.getRequestParameterMap().getOrDefault("cursor", List.of("")).getFirst();
    sender.execute(
        () -> {
          if (!session.isOpen()) return;
          peers.put(session, http);
          try {
            var actor = authorized(session, http, null);
            if (actor == null) return;
            var current = clock.cursor();
            var initial =
                current.equals(cursor)
                    ? Data.obj().put("ready", true).put("cursor", current)
                    : workspace.snapshot(actor);
            send(session, initial.toString());
          } catch (Exception e) {
            failure(session, e);
          }
        });
  }

  @Override
  public void onClose(Session s, CloseReason reason) {
    peers.remove(s);
  }

  void close(Session s, int code) {
    peers.remove(s);
    try {
      s.close(new CloseReason(CloseReason.CloseCodes.getCloseCode(code), ""));
    } catch (Exception ignored) {
    }
  }

  // Sequence only the commit boundary, never the command, network I/O or serialization.
  @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
  public void order(Changes changes) {
    commitOrder.lock();
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          public void afterCommit() {
            String cursor = clock.advance();
            if (changes.response().has("delta")) changes.response().put("ack", cursor);
            sender.execute(() -> broadcast(changes, cursor));
          }

          public void afterCompletion(int status) {
            commitOrder.unlock();
          }
        });
  }

  ObjectNode authorized(Session s, HttpSession http, Map<Integer, ObjectNode> staff) {
    try {
      var uid = (Integer) http.getAttribute("uid");
      var rev = (Long) http.getAttribute("rev");
      var a =
          staff == null
              ? db.rows("select * from staff where id=? and active", uid).stream()
                  .findFirst()
                  .orElse(null)
              : staff.get(uid);
      if (a != null && rev != null && rev == a.path("revision").asLong()) return a;
    } catch (IllegalStateException expired) {
    }
    close(s, 4001);
    return null;
  }

  void broadcast(Changes changes, String cursor) {
    if (peers.isEmpty()) return;
    try {
      var ids = new HashSet<Integer>();
      peers.forEach(
          (s, h) -> {
            try {
              ids.add((Integer) h.getAttribute("uid"));
            } catch (IllegalStateException expired) {
              close(s, 4001);
            }
          });
      var staff = new HashMap<Integer, ObjectNode>();
      for (var a :
          db.rows(
              "select * from staff where active and id=any(?)",
              (Object) ids.toArray(Integer[]::new))) staff.put(Data.id(a), a);
      Map<Boolean, String> messages = new HashMap<>();
      peers.forEach(
          (s, http) -> {
            try {
              var a = authorized(s, http, staff);
              if (a == null) return;
              if (changes.shared().has("reset")) {
                send(s, workspace.snapshot(a).toString());
                return;
              }
              boolean admin = a.path("admin").asBoolean();
              if (!admin && changes.shared().isEmpty()) return;
              send(
                  s,
                  messages.computeIfAbsent(
                      admin,
                      privileged -> {
                        var payload = Data.obj().put("delta", true).put("cursor", cursor);
                        payload.setAll(changes.shared());
                        if (privileged) payload.setAll(changes.admin());
                        return payload.toString();
                      }));
            } catch (Exception e) {
              failure(s, e);
            }
          });
    } catch (Exception e) {
      log.warn("Cannot deliver committed changes", e);
      peers.keySet().forEach(s -> close(s, 1011));
    }
  }

  void failure(Session s, Exception e) {
    log.warn("Cannot deliver workspace event", e);
    close(s, 1011);
  }

  void send(Session s, String json) {
    s.getAsyncRemote()
        .sendText(
            json,
            result -> {
              if (!result.isOK()) close(s, 1011);
            });
  }

  @EventListener(org.springframework.context.event.ContextClosedEvent.class)
  void stop() {
    sender.shutdownNow();
  }
}
