package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.util.*;
import ru.itmo.lawfirm.api.ApiException;

final class Rules {
  final Data db;
  final Map<Integer, ObjectNode> people;
  final long now;
  final ObjectNode policy = obj().put("max", 30).put("days", 90).put("years", 5);
  final List<ObjectNode> rules = new ArrayList<>(),
      entries = new ArrayList<>(),
      active = new ArrayList<>();
  static final Map<String, String> types =
      Map.of(
          "days",
          "agent_priority_duration_days",
          "years",
          "conflict_of_interest",
          "max",
          "commission_max_percent");
  static final Map<String, String> keys =
      Map.of("days", "days", "years", "archive_years", "max", "max_percent");

  Rules(Data db) {
    this(db, true);
  }

  Rules(Data db, boolean full) {
    this(db, full, full);
  }

  Rules(Data db, boolean full, boolean loadDirectory) {
    this(db, full, loadDirectory, System.currentTimeMillis());
  }

  Rules(Data db, boolean full, boolean loadDirectory, long now) {
    this.now = now;
    this.db = db;
    people = loadDirectory ? db.people() : new HashMap<>();
    var rows =
        db.rows(
            """
select b.id,b.name,b.rule_type,b.definition,b.draft,b.version,b.is_active enabled,b.has_published,
coalesce(u.full_name,'—') as "by",floor(extract(epoch from b.updated_at)*1000)::bigint at
from business_rules b left join users u on u.id=b.updated_by
"""
                + (full ? "" : " where b.is_active")
                + " order by b.id");
    if (!loadDirectory) {
      var references = new HashSet<Integer>();
      for (var row : rows)
        if ("case_policy".equals(text(row, "rule_type"))) {
          references(row.path("definition"), references);
          if (full) references(row.path("draft"), references);
        }
      fetch(references);
    }
    for (var r : rows) {
      String type = text(r, "rule_type");
      if (type.equals("case_policy")) {
        var e =
            obj()
                .put("id", id(r))
                .put("by", text(r, "by"))
                .put("at", r.get("at").asLong())
                .put("version", r.get("version").asLong())
                .put("enabled", r.get("enabled").asBoolean());
        if (r.get("has_published").asBoolean()) {
          var p = decode(r);
          if (full) e.set("published", display(p));
          if (e.get("enabled").asBoolean()) active.add(p);
        }
        if (full && r.hasNonNull("draft"))
          e.set("draft", display(decode(((ObjectNode) r.get("draft")).put("id", id(r)))));
        entries.add(e);
      } else
        for (var t : types.entrySet())
          if (t.getValue().equals(type)) {
            String k = t.getKey();
            var v = r.path("definition").path(keys.get(k));
            boolean on = r.get("enabled").asBoolean();
            rules.add(
                obj()
                    .put("id", id(r))
                    .put("active", on)
                    .put("name", text(r, "name"))
                    .put("type", k)
                    .set("value", v));
            if (on) policy.set(k, v);
          }
    }
    sort();
  }

  void sort() {
    active.sort(
        Comparator.comparingInt((ObjectNode p) -> p.path("priority").asInt())
            .thenComparingInt(Data::id));
  }

  void references(JsonNode node, Set<Integer> ids) {
    for (var tests : node.findValues("tests"))
      for (var condition : tests) {
        if (condition.has("rhs") || !Evaluator.fields.path(text(condition, "field")).has("role"))
          continue;
        var value = condition.path("value");
        if (value.isIntegralNumber() && value.canConvertToInt()) ids.add(value.asInt());
      }
  }

  void fetch(Set<Integer> keys) {
    keys.removeAll(people.keySet());
    if (!keys.isEmpty())
      for (var p :
          db.rows("select * from directory where id=any(?)", (Object) keys.toArray(Integer[]::new)))
        people.put(id(p), p);
  }

  void preload(Collection<ObjectNode> rows) {
    if (active.isEmpty()) return;
    var keys = new HashSet<Integer>();
    for (var m : rows) {
      keys.add(m.path("client").asInt());
      keys.add(m.path("opponent").asInt());
      for (var offer : m.path("offers")) keys.add(offer.path("agent").asInt());
    }
    fetch(keys);
  }

  Evaluator eval(ObjectNode m) {
    if (!active.isEmpty()) preload(List.of(m));
    return new Evaluator(m, people, policy, active, now);
  }

  ObjectNode decode(JsonNode r) {
    var d = r.path("definition");
    Evaluator.valid(
        d.path("schema").isIntegralNumber()
            && d.path("schema").asInt() == 1
            && text(d, "root").equals("cases")
            && d.path("blocks").isArray());
    var p = obj().put("id", id(r)).put("name", text(r, "name"));
    p.set("priority", d.path("priority"));
    p.set("blocks", d.path("blocks").deepCopy());
    var ids = new HashSet<Integer>();
    references(d, ids);
    fetch(ids);
    Evaluator.validate(p, people);
    return p;
  }

  ObjectNode display(ObjectNode p) {
    var copy = p.deepCopy();
    convert(copy.get("blocks"));
    return copy;
  }

  void convert(JsonNode blocks) {
    for (var n : blocks) {
      var b = (ObjectNode) n;
      switch (text(b, "kind")) {
        case "if" -> {
          for (var t : b.get("tests")) {
            replace((ObjectNode) t, "field");
            replace((ObjectNode) t, "rhs");
            if (t.has("rhs")) ((ObjectNode) t).put("value", 0);
          }
          convert(b.get("otherwise"));
          convert(b.get("body"));
        }
        case "set" -> {
          replace(b, "key");
          replace(b, "from");
        }
        default -> {
          b.put("kind", text(b, "kind").startsWith("leads") ? "offers" : "checks");
          convert(b.get("body"));
        }
      }
    }
  }

  void replace(ObjectNode b, String k) {
    if (b.has(k)) b.put(k, text(Evaluator.fields.get(text(b, k)), "key"));
  }

  void base(JsonNode b, int actor) {
    if (id(b) > 0) {
      if (db.sql.update(
              "update business_rules set is_active=false,updated_by=? where id=? and"
                  + " rule_type<>'case_policy'",
              actor,
              id(b))
          == 0) throw ApiException.missing("Правило не найдено");
      return;
    }
    String k = text(b, "type");
    var v = b.path("value");
    require(
        types.containsKey(k)
            && !text(b, "name").isEmpty()
            && v.isNumber()
            && v.asDouble() >= (k.equals("days") ? 1 : 0)
            && v.asDouble() <= (k.equals("days") ? 3650 : 100)
            && v.decimalValue().stripTrailingZeros().scale() <= (k.equals("max") ? 2 : 0),
        "Проверьте параметры правила");
    var def = obj();
    def.set(keys.get(k), v);
    if (k.equals("years"))
      def.put("scope", v.asInt() == 0 ? "current_only" : "current_and_archive");
    db.sql.update(
        "update business_rules set is_active=false,updated_by=? where rule_type=? and is_active",
        actor,
        types.get(k));
    db.sql.update(
        "insert into business_rules(rule_type,name,definition,created_by,updated_by)"
            + " values(?,?,?::jsonb,?,?)",
        types.get(k),
        text(b, "name"),
        def.toString(),
        actor,
        actor);
  }

  int save(JsonNode b, int actor) {
    String op = text(b, "operation");
    var r = b.path("rule");
    int key = id(b);
    if (op.equals("save") || op.equals("publish")) {
      require(text(r, "ruleType").equals("case_policy"), "Неизвестный тип");
      decode(r);
      if (key == 0) {
        require(b.path("version").asLong() == 0, "Проверьте версию");
        boolean publish = op.equals("publish");
        return db.insert(
            "insert into"
                + " business_rules(rule_type,name,definition,is_active,has_published,draft,created_by,updated_by)"
                + " values('case_policy',?,?::jsonb,?,?,?::jsonb,?,?)",
            text(r, "name"),
            r.get("definition").toString(),
            publish,
            publish,
            publish ? null : r.toString(),
            actor,
            actor);
      }
    }
    var e =
        entries.stream()
            .filter(x -> id(x) == key)
            .findFirst()
            .orElseThrow(() -> ApiException.missing("Правило не найдено"));
    if (e.path("version").asLong() != b.path("version").asLong()) stale();
    String update = "update business_rules set version=version+1,updated_by=?,";
    switch (op) {
      case "save" -> db.sql.update(update + "draft=?::jsonb where id=?", actor, r.toString(), key);
      case "publish" ->
          db.sql.update(
              update
                  + "draft=null,is_active=true,has_published=true,name=?,definition=?::jsonb where"
                  + " id=?",
              actor,
              text(r, "name"),
              r.get("definition").toString(),
              key);
      case "toggle" -> {
        require(e.has("published"), "Нет публикации");
        db.sql.update(update + "is_active=not is_active where id=?", actor, key);
      }
      case "discard", "delete" -> {
        boolean discard = op.equals("discard");
        require(discard ? e.has("draft") : !e.path("enabled").asBoolean(), "Операция недоступна");
        if (discard && e.has("published"))
          db.sql.update(update + "draft=null where id=?", actor, key);
        else db.sql.update("delete from business_rules where id=?", key);
      }
      default -> throw ApiException.bad("Нет такой операции");
    }
    return key;
  }
}
