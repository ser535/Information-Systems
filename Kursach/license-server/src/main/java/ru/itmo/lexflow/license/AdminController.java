package ru.itmo.lexflow.license;

import java.time.Instant;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin")
class AdminController {
  private final LicenseStore store;

  AdminController(LicenseStore store) {
    this.store = store;
  }

  @GetMapping("/session")
  Map<String, Object> session(Authentication auth, CsrfToken csrf) {
    return Map.of("authenticated", auth != null && auth.isAuthenticated(), "csrf", csrf.getToken());
  }

  @GetMapping("/licenses")
  List<Map<String, Object>> list() {
    return store.list();
  }

  @GetMapping("/licenses/{id}/history")
  List<Map<String, Object>> history(@PathVariable long id) {
    return store.history(id);
  }

  record Limits(Integer maxUsers, Long expires) {
    void validate(Long previous) {
      if (maxUsers == null || maxUsers < 1)
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
      if (expires != null
          && !expires.equals(previous)
          && (expires <= Instant.now().getEpochSecond() || expires > 253402300799L))
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
  }

  private static String validName(String name) {
    try {
      return LicenseStore.requireName(name);
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
    }
  }

  record Issue(String name, Integer maxUsers, Long expires) {}

  @PostMapping("/licenses")
  @ResponseStatus(HttpStatus.CREATED)
  LicenseStore.Issued issue(@RequestBody Issue input) {
    var limits = new Limits(input.maxUsers(), input.expires());
    limits.validate(null);
    return store.issue(validName(input.name()), limits.maxUsers(), limits.expires());
  }

  record Update(long revision, String name, Limits limits) {}

  @PostMapping("/licenses/{id}/{action:edit|release|revoke|restore}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void update(@PathVariable long id, @PathVariable String action, @RequestBody Update input) {
    store.tx.executeWithoutResult(
        tx -> {
          var rows =
              store.db.queryForList(
                  """
                  SELECT max_users,expires,revoked,installation,
                    (SELECT max(e.id) FROM events e WHERE e.license=licenses.id) AS revision
                  FROM licenses WHERE id=?
                  """,
                  id);
          if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
          var row = rows.getFirst();
          if (((Number) row.get("revision")).longValue() != input.revision())
            throw new ResponseStatusException(HttpStatus.CONFLICT);
          boolean revoked = ((Number) row.get("revoked")).intValue() != 0;
          if (action.equals("edit")) {
            Limits limits = input.limits();
            if (limits == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            Long previous =
                row.get("expires") == null ? null : ((Number) row.get("expires")).longValue();
            limits.validate(previous);
            if (input.name() != null) store.rename(id, validName(input.name()));
            if (!limits.maxUsers().equals(row.get("max_users")))
              store.change(id, "limit", limits.maxUsers().longValue());
            if (!Objects.equals(previous, limits.expires()))
              store.change(id, "expiry", limits.expires());
          } else {
            if ((action.equals("release") && row.get("installation") == null)
                || (action.equals("restore") && !revoked)
                || (action.equals("revoke") && revoked))
              throw new ResponseStatusException(HttpStatus.CONFLICT);
            store.change(id, action, null);
          }
        });
  }
}
