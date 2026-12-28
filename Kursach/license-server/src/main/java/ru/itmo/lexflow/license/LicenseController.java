package ru.itmo.lexflow.license;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.*;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.NoHandlerFoundException;

@RestController
class LicenseController {
  private static final int LIMIT = 8192;
  private final LicenseService service;
  private final LicenseStore store;

  private final RequestLog requests;

  LicenseController(LicenseService service, LicenseStore store, RequestLog requests) {
    this.requests = requests;
    this.service = service;
    this.store = store;
  }

  @GetMapping("/health")
  ResponseEntity<?> health() {
    store.fingerprint();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "ok"));
  }

  @RequestMapping("/api/v1/licenses/{action:activate|sync|deactivate}")
  ResponseEntity<?> handle(@PathVariable String action, HttpServletRequest request) {
    var trace = requests.start(action);
    try {
      var response = process(action, request, trace);
      int status = response.getStatusCode().value();
      // Only public error codes are logged. A successful response contains the JWT.
      trace.finish(status, status == 200 ? trace.result : response.getBody().get("error"));
      return response;
    } catch (DataAccessException | TransactionException ex) {
      trace.finish(503, "unavailable");
      throw ex;
    } catch (RuntimeException ex) {
      trace.finish(500, "server_error");
      throw ex;
    }
  }

  private ResponseEntity<Map<String, String>> process(
      String action, HttpServletRequest request, RequestLog.Trace trace) {
    if (!request.getMethod().equals("POST"))
      return ResponseEntity.status(405)
          .allow(HttpMethod.POST)
          .cacheControl(CacheControl.noStore())
          .body(Map.of("error", "post_required"));
    var type = request.getContentType();
    if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json"))
      return reply(415, "json_required");
    if (request.getContentLengthLong() > LIMIT) return reply(413, "invalid_size");
    LicenseRequest authenticated;
    try {
      byte[] raw = request.getInputStream().readNBytes(LIMIT + 1);
      if (raw.length > LIMIT || raw.length == 0)
        return reply(raw.length > LIMIT ? 413 : 400, "invalid_size");
      authenticated =
          LicenseRequest.authenticate(action, raw, request.getHeader("X-Installation-Signature"));
    } catch (SignatureException e) {
      return reply(401, "invalid_signature");
    } catch (IllegalArgumentException | GeneralSecurityException | IOException e) {
      return reply(400, "invalid_request");
    }
    var response = service.exchange(authenticated, trace);
    return reply(response.status(), response.value());
  }

  static ResponseEntity<Map<String, String>> reply(int status, String message) {
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of(status == 200 ? "jwtToken" : "error", message));
  }
}

@RestControllerAdvice
class LicenseErrors {
  @ExceptionHandler(NoHandlerFoundException.class)
  ResponseEntity<?> missing() {
    return LicenseController.reply(404, "not_found");
  }

  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  ResponseEntity<?> unavailable() {
    return LicenseController.reply(503, "unavailable");
  }
}
