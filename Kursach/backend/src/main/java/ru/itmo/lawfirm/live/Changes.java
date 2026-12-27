package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;

// HTTP acknowledges the operation. Only the allowlisted state changes go to other sessions.
record Changes(ObjectNode shared, ObjectNode admin, ObjectNode response) {
  static final Set<String> COMMON = Set.of("cases", "people", "policy", "custom", "license");
  static final Set<String> PRIVATE = Set.of("users", "rules", "programs", "removedPrograms", "llm");

  static Changes from(ObjectNode response, ObjectNode old) {
    var common = obj();
    var restricted = obj();
    response
        .properties()
        .forEach(
            e -> {
              if (COMMON.contains(e.getKey())) common.set(e.getKey(), e.getValue());
              if (PRIVATE.contains(e.getKey())) restricted.set(e.getKey(), e.getValue());
            });
    if (old != null) {
      var next = common.remove("cases").get(0);
      var diff =
          common
              .putObject("casePatch")
              .put("id", id(next))
              .put("base", old.get("version").asLong());
      next.properties()
          .forEach(
              e -> {
                if (!e.getValue().equals(old.get(e.getKey()))) diff.set(e.getKey(), e.getValue());
              });
      // Offers are updated in place. Conflict checks are an append-only history.
      for (String key : List.of("offers", "checks")) {
        var items = diff.remove(key);
        if (items == null) continue;
        var previous = new HashMap<Integer, com.fasterxml.jackson.databind.JsonNode>();
        for (var item : old.path(key)) previous.put(id(item), item);
        for (var item : items)
          if (!item.equals(previous.remove(id(item)))) diff.withArray(key).add(item);
        if (!previous.isEmpty()) throw new IllegalStateException("Unexpected removal from " + key);
      }
      old.fieldNames()
          .forEachRemaining(
              k -> {
                if (!next.has(k)) diff.putNull(k);
              });
    }
    return new Changes(common, restricted, response);
  }

  boolean empty() {
    return shared.isEmpty() && admin.isEmpty();
  }

  static void compare(
      ObjectNode output,
      String key,
      Collection<ObjectNode> previous,
      Collection<ObjectNode> current) {
    var old = new HashMap<Integer, ObjectNode>();
    for (var row : previous) old.put(id(row), row);
    for (var row : current) if (!row.equals(old.remove(id(row)))) output.withArray(key).add(row);
    if (key.equals("programs"))
      for (int id : old.keySet()) output.withArray("removedPrograms").add(id);
  }
}
