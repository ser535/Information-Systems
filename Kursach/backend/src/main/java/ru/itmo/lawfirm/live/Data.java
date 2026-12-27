package ru.itmo.lawfirm.live;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import ru.itmo.lawfirm.api.ApiException;

@Component
class Data {
  final JdbcTemplate sql;
  final ObjectMapper json;

  Data(JdbcTemplate sql, ObjectMapper json) {
    this.sql = sql;
    this.json = json;
  }

  static void require(boolean ok, String msg) {
    if (!ok) throw ApiException.bad(msg);
  }

  static void stale() {
    throw ApiException.conflict("Запись уже изменена. Сверьте новую версию с вашим черновиком.");
  }

  static String text(JsonNode n, String key) {
    return n.path(key).asText("").strip();
  }

  static int id(JsonNode n) {
    return n.path("id").asInt();
  }

  static ObjectNode obj() {
    return JsonNodeFactory.instance.objectNode();
  }

  ObjectNode parse(String v) {
    try {
      return (ObjectNode) json.readTree(v);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  List<ObjectNode> rows(String query, Object... params) {
    return sql.query(
        "select row_to_json(t)::text from (" + query + ") t",
        (rs, i) -> parse(rs.getString(1)),
        params);
  }

  ObjectNode one(String query, Object... params) {
    return rows(query, params).stream()
        .findFirst()
        .orElseThrow(() -> ApiException.missing("Запись не найдена"));
  }

  int insert(String query, Object... params) {
    return sql.queryForObject(query + " returning id", Integer.class, params);
  }

  ObjectNode current(HttpServletRequest req) {
    var s = req.getSession(false);
    if (s == null || s.getAttribute("uid") == null) return null;
    return rows(
            "select * from staff where id=? and revision=? and active",
            s.getAttribute("uid"),
            s.getAttribute("rev"))
        .stream()
        .findFirst()
        .orElse(null);
  }

  static ApiException unauthorized() {
    return new ApiException(HttpStatus.UNAUTHORIZED, "Войдите в систему");
  }

  Map<Integer, ObjectNode> people() {
    var people = new LinkedHashMap<Integer, ObjectNode>();
    for (var p : rows("select * from directory order by id")) people.put(id(p), p);
    return people;
  }

  Map<Integer, ObjectNode> cases(int key) {
    return batch(key == 0 ? null : List.of(key));
  }

  Map<Integer, ObjectNode> batch(Collection<Integer> keys) {
    var cases = new LinkedHashMap<Integer, ObjectNode>();
    if (keys != null && keys.isEmpty()) return cases;
    Object[] args = keys == null ? new Object[0] : new Object[] {keys.toArray(Integer[]::new)};
    String filter = keys == null ? "" : " where id=any(?)";
    for (var c : rows("select * from matters" + filter + " order by id", args)) {
      c.putArray("offers");
      c.putArray("checks");
      cases.put(id(c), c);
    }
    for (String table : List.of("offers", "reviews")) {
      boolean offers = table.equals("offers");
      String where = keys == null ? "" : " where case_id=any(?)";
      for (var row :
          rows(
              "select * from "
                  + table
                  + where
                  + (offers ? " order by id" : " order by at desc,id desc"),
              args)) {
        var c = cases.get(row.remove("case_id").asInt());
        if (c != null) c.withArray(offers ? "offers" : "checks").add(row);
      }
    }
    return cases;
  }
}
