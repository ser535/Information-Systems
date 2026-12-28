package ru.itmo.lexflow.license;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.springframework.stereotype.Service;

@Service
final class LicenseService {
  private final LicenseStore store;
  private final SigningKey key;
  private final ObjectMapper json;
  private static final long SKEW = 300, OFFLINE = 72 * 3600;

  LicenseService(LicenseStore store, SigningKey key, ObjectMapper json) {
    this.store = store;
    this.key = key;
    this.json = json;
  }

  record Result(int status, String value) {}

  record License(
      long id,
      String name,
      int maxUsers,
      Long expires,
      boolean revoked,
      String device,
      String keyId) {
    boolean boundTo(LicenseRequest req) {
      return req.installationId().equals(device) && req.keyId().equals(keyId);
    }
  }

  Result exchange(LicenseRequest req, RequestLog.Trace trace) {
    return store.tx.execute(status -> process(req, Instant.now().getEpochSecond(), trace));
  }

  private Result process(LicenseRequest r, long now, RequestLog.Trace trace) {
    long timestamp = r.timestamp();
    if (timestamp < now - SKEW || timestamp > now + SKEW) return new Result(400, "clock_skew");
    var db = store.db;
    db.update("DELETE FROM nonces WHERE valid_until < ?", now);
    if (db.update("INSERT OR IGNORE INTO nonces VALUES (?,?)", r.nonce(), timestamp + SKEW) == 0)
      return new Result(409, "replayed_request");
    var matches =
        db.query(
            "SELECT * FROM licenses WHERE digest=?",
            (rs, i) ->
                new License(
                    rs.getLong("id"),
                    rs.getString("name"),
                    rs.getInt("max_users"),
                    rs.getObject("expires") == null ? null : rs.getLong("expires"),
                    rs.getBoolean("revoked"),
                    rs.getString("installation"),
                    rs.getString("key_id")),
            r.keyHash());
    if (matches.isEmpty()) return new Result(403, "invalid_license");
    var license = matches.getFirst();
    long id = license.id();
    trace.identify(id, license.name());
    boolean same = license.boundTo(r);
    String state;
    if (!r.action().equals("activate") && !same) {
      // A former installation may learn that it lost its binding, but cannot change the new one.
      int known =
          db.queryForObject(
              "SELECT count(*) FROM history WHERE license=? AND installation=? AND key_id=?",
              Integer.class,
              id,
              r.installationId(),
              r.keyId());
      if (known == 0) return new Result(403, "unknown_installation");
      state = "deactivated";
    } else if (r.action().equals("deactivate")) {
      db.update("UPDATE licenses SET installation=NULL,key_id=NULL,last_seen=NULL WHERE id=?", id);
      state = "deactivated";
    } else if (license.revoked() || (license.expires() != null && license.expires() <= now)) {
      state = "revoked";
    } else if (license.device() != null && !same) {
      return new Result(409, "already_bound");
    } else {
      if (r.action().equals("activate")) {
        if (!same
            && !db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM history WHERE license=?)", Boolean.class, id))
          trace.firstActivation();
        db.update("INSERT OR IGNORE INTO history VALUES(?,?,?)", id, r.installationId(), r.keyId());
      }
      db.update(
          "UPDATE licenses SET installation=?,key_id=?,last_seen=? WHERE id=?",
          r.installationId(),
          r.keyId(),
          now,
          id);
      state = "active";
    }
    trace.result = state;
    store.audit(id, r.action() + "/" + state, r.installationId());
    trace.captureChange(store, id);
    return new Result(200, token(r, state, now, license));
  }

  private String token(LicenseRequest r, String state, long now, License license) {
    var claims =
        json.createObjectNode()
            .put("iss", "lawfirm-license")
            .put("aud", "lawfirm")
            .put("sub", r.installationId())
            .put("nonce", r.nonce())
            .put("keyHash", r.keyHash())
            .put("keyId", r.keyId())
            .put("status", state)
            .put("iat", now)
            .put("exp", now + 600);
    if (state.equals("active")) {
      claims.put("maxUsers", license.maxUsers());
      claims.put(
          "exp",
          license.expires() == null ? now + OFFLINE : Math.min(now + OFFLINE, license.expires()));
    }
    try {
      return key.sign(json.writeValueAsBytes(claims));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
