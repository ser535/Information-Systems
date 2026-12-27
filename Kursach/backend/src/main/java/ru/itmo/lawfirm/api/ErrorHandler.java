package ru.itmo.lawfirm.api;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
public class ErrorHandler {
  @ExceptionHandler(ApiException.class)
  ResponseEntity<Map<String, Object>> handle(ApiException ex) {
    var body = new LinkedHashMap<String, Object>();
    body.put("message", ex.getMessage());
    if (ex.details != null) body.put("details", ex.details);
    return ResponseEntity.status(ex.status).body(body);
  }

  @ExceptionHandler({
    DataIntegrityViolationException.class,
    org.hibernate.exception.ConstraintViolationException.class
  })
  ResponseEntity<Map<String, String>> integrity(RuntimeException ex) {
    for (Throwable t = ex; t != null; t = t.getCause()) {
      if (t instanceof java.sql.SQLException sql) {
        var code = sql.getSQLState();
        if ("23505".equals(code) || "23503".equals(code))
          return ResponseEntity.status(409)
              .body(Map.of("message", "Дубликат или зависимая запись"));
        if ("23514".equals(code) || "23502".equals(code) || code != null && code.startsWith("22"))
          return ResponseEntity.badRequest()
              .body(Map.of("message", "Проверьте значения и длину полей"));
      }
    }
    throw ex;
  }

  @ExceptionHandler(org.springframework.web.ErrorResponseException.class)
  ResponseEntity<Map<String, String>> http(org.springframework.web.ErrorResponseException ex) {
    return ResponseEntity.status(ex.getStatusCode())
        .headers(ex.getHeaders())
        .body(Map.of("message", "Ошибка HTTP " + ex.getStatusCode().value()));
  }

  @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
  ResponseEntity<Map<String, String>> method(
      org.springframework.web.HttpRequestMethodNotSupportedException ex) {
    return ResponseEntity.status(405)
        .headers(ex.getHeaders())
        .body(Map.of("message", "Недопустимый метод"));
  }

  @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
  ResponseEntity<Map<String, String>> content(
      org.springframework.web.HttpMediaTypeNotSupportedException ex) {
    return ResponseEntity.status(415)
        .headers(ex.getHeaders())
        .body(Map.of("message", "Требуется JSON"));
  }

  @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
  ResponseEntity<Map<String, String>> missing(Exception ex) {
    return ResponseEntity.status(404).body(Map.of("message", "Адрес не найден"));
  }

  @ExceptionHandler({
    org.springframework.http.converter.HttpMessageNotReadableException.class,
    org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
    MethodArgumentNotValidException.class
  })
  ResponseEntity<Map<String, String>> validation(Exception ex) {
    return ResponseEntity.badRequest().body(Map.of("message", "Некорректный запрос"));
  }
}
