package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.util.*;

final class Evaluator {
  static final JsonNode fields;

  static {
    try (var stream = Evaluator.class.getResourceAsStream("/rule-fields.json")) {
      fields = new ObjectMapper().readTree(stream);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  static void valid(boolean ok) {
    require(ok, "Проверьте структуру правила, поля и допустимые значения");
  }

  static JsonNode field(String key, boolean offers, boolean checks) {
    var f = fields.path(key);
    valid(
        switch (text(f, "scope")) {
          case "case" -> true;
          case "offers" -> offers;
          case "checks" -> checks;
          default -> false;
        });
    return f;
  }

  static void validate(JsonNode p, Map<Integer, ObjectNode> people) {
    valid(
        !text(p, "name").isEmpty()
            && text(p, "name").length() <= 120
            && p.path("priority").isIntegralNumber()
            && p.path("priority").canConvertToInt());
    validate(p.path("blocks"), people, false, false, 1, new int[] {500});
  }

  static void validate(
      JsonNode blocks,
      Map<Integer, ObjectNode> people,
      boolean offers,
      boolean checks,
      int depth,
      int[] budget) {
    valid(depth <= 32 && blocks.isArray() && !blocks.isEmpty());
    for (var b : blocks) {
      valid(--budget[0] >= 0);
      String kind = text(b, "kind");
      switch (kind) {
        case "if" -> {
          var tests = b.path("tests");
          valid(
              tests.isArray()
                  && !tests.isEmpty()
                  && List.of("all", "any").contains(text(b, "mode")));
          for (var t : tests) {
            valid(--budget[0] >= 0);
            var f = field(text(t, "field"), offers, checks);
            valid(has(f.get("ops"), text(t, "op")));
            var v = t.path("value");
            if (t.has("rhs")) {
              var r = field(text(t, "rhs"), offers, checks);
              for (String k : List.of("unit", "choices", "role")) valid(r.has(k) == f.has(k));
              if (f.has("choices")) {
                boolean overlap = false;
                for (var it = f.get("choices").fieldNames(); it.hasNext(); )
                  overlap |= r.get("choices").has(it.next());
                valid(overlap);
              }
            } else if (f.has("role"))
              valid(
                  v.isIntegralNumber()
                      && v.canConvertToInt()
                      && people.containsKey(v.asInt())
                      && has(people.get(v.asInt()).path("roles"), text(f, "role")));
            else if (f.has("choices")) valid(f.get("choices").has(v.asText()));
            else if (f.has("unit")) valid(v.isNumber() && Double.isFinite(v.asDouble()));
            else valid(v.isTextual() && !v.asText().isBlank() && v.asText().length() <= 255);
          }
          validate(b.path("body"), people, offers, checks, depth + 1, budget);
          valid(b.path("otherwise").isArray());
          if (!b.path("otherwise").isEmpty())
            validate(b.get("otherwise"), people, offers, checks, depth + 1, budget);
        }
        case "leads.case_id", "conflict_checks.case_id" ->
            validate(
                b.path("body"),
                people,
                offers || kind.startsWith("leads"),
                checks || kind.startsWith("conflict"),
                depth + 1,
                budget);
        case "set" -> {
          var f = fields.path(text(b, "key"));
          var v = b.path("value");
          valid(f.path("action").asBoolean());
          if (!f.has("unit"))
            valid(
                !b.has("from")
                    && v.isTextual()
                    && !v.asText().isBlank()
                    && v.asText().length() <= 200);
          else {
            boolean integer = List.of("days", "years").contains(text(f, "key"));
            valid(
                v.isNumber()
                    && Double.isFinite(v.asDouble())
                    && v.decimalValue().stripTrailingZeros().scale() <= (integer ? 0 : 2)
                    && v.decimalValue().abs().compareTo(f.get("max").decimalValue()) <= 0);
            if (b.has("from"))
              valid(
                  !integer
                      && field(text(b, "from"), offers, checks)
                          .path("unit")
                          .equals(f.path("unit")));
            else valid(v.asDouble() >= f.get("min").asDouble());
          }
        }
        default -> valid(false);
      }
    }
  }

  static boolean has(JsonNode a, String key) {
    for (var x : a) if (x.asText().equals(key)) return true;
    return false;
  }

  static BigDecimal ratio(BigDecimal n, BigDecimal d) {
    return d.signum() == 0
        ? BigDecimal.ZERO
        : n.movePointRight(2).divide(d, 2, RoundingMode.HALF_UP);
  }

  final Map<Integer, ObjectNode> people;
  final ObjectNode m, base;
  final Map<Integer, ObjectNode> limits = new LinkedHashMap<>();
  final long now;
  final ArrayNode hits = JsonNodeFactory.instance.arrayNode();
  int steps = 50000;

  Evaluator(
      ObjectNode m,
      Map<Integer, ObjectNode> people,
      ObjectNode policy,
      List<ObjectNode> rules,
      long now) {
    this.m = m;
    this.people = people;
    this.now = now;
    base = policy.deepCopy();
    for (var o : m.path("offers")) limits.put(id(o), base.deepCopy());
    if (open(m)) for (var p : rules) run(p, p.get("blocks"), null, null);
  }

  static boolean open(JsonNode m) {
    return States.Matter.of(m).open();
  }

  JsonNode read(String k, JsonNode o, JsonNode c) {
    var n = JsonNodeFactory.instance;
    String key = text(fields.path(k), "key");
    return switch (key) {
      case "caseAge", "checkAge" ->
          n.numberNode(
              (now - (key.equals("caseAge") ? m.path("created") : c.path("at")).asLong())
                  / 86400000);
      case "client", "opponent", "description", "status" -> m.path(key);
      case "result" ->
          m.path("checks").isEmpty() ? n.textNode("none") : m.path("checks").get(0).path("result");
      case "offerCount", "checkCount" ->
          n.numberNode(m.path(key.startsWith("offer") ? "offers" : "checks").size());
      case "agent", "amount", "commission", "profit", "margin" -> o.path(key);
      case "offerState" -> o.path("status");
      case "percent" ->
          n.numberNode(ratio(o.path("commission").decimalValue(), o.path("amount").decimalValue()));
      case "author", "reason" -> c.path(key);
      case "verdict" -> c.path("result");
      default -> {
        String who =
            key.startsWith("client") ? "client" : key.startsWith("opponent") ? "opponent" : "agent";
        var person = people.get((who.equals("agent") ? o : m).path(who).asInt());
        if (key.endsWith("Contact"))
          yield n.textNode(
              (text(person, "phone") + text(person, "email")).isEmpty() ? "no" : "yes");
        yield person.path(
            key.equals("rate") ? "percent" : key.substring(who.length()).toLowerCase(Locale.ROOT));
      }
    };
  }

  void step() {
    require(--steps >= 0, "Превышен объём вычислений правила");
  }

  boolean test(JsonNode t, JsonNode o, JsonNode c) {
    step();
    var a = read(text(t, "field"), o, c);
    var b = t.has("rhs") ? read(text(t, "rhs"), o, c) : t.path("value");
    var x = a.asText().strip().toLowerCase(Locale.ROOT);
    var y = b.asText().strip().toLowerCase(Locale.ROOT);
    int cmp =
        a.isNumber() && b.isNumber()
            ? a.decimalValue().compareTo(b.decimalValue())
            : x.compareTo(y);
    return switch (text(t, "op")) {
      case "eq" -> cmp == 0;
      case "ne" -> cmp != 0;
      case "gt" -> cmp > 0;
      case "ge" -> cmp >= 0;
      case "lt" -> cmp < 0;
      case "le" -> cmp <= 0;
      case "has" -> x.contains(y);
      default -> !x.contains(y);
    };
  }

  void run(JsonNode p, JsonNode blocks, JsonNode o, JsonNode c) {
    for (var b : blocks) {
      step();
      switch (text(b, "kind")) {
        case "if" -> {
          boolean all = text(b, "mode").equals("all"), pass = all;
          for (var t : b.get("tests"))
            if (test(t, o, c) != all) {
              pass = !all;
              break;
            }
          run(p, b.get(pass ? "body" : "otherwise"), o, c);
        }
        case "leads.case_id" -> {
          for (var row : m.get("offers")) run(p, b.get("body"), row, c);
        }
        case "conflict_checks.case_id" -> {
          for (var row : m.get("checks")) run(p, b.get("body"), o, row);
        }
        case "set" -> {
          var spec = fields.get(text(b, "key"));
          String k = text(spec, "key");
          JsonNode v = b.get("value");
          if (b.has("from"))
            v =
                DecimalNode.valueOf(
                    read(text(b, "from"), o, c)
                        .decimalValue()
                        .add(v.decimalValue())
                        .setScale(2, RoundingMode.HALF_UP)
                        .max(spec.get("min").decimalValue())
                        .min(spec.get("max").decimalValue()));
          if (o != null && !Set.of("years", "lockParties", "lockCancel", "lockNew").contains(k))
            limits.get(id(o)).set(k, v);
          else {
            base.set(k, v);
            for (var l : limits.values()) {
              step();
              l.set(k, v);
            }
          }
          var hit =
              hits.addObject().put("program", id(p)).put("name", text(p, "name")).put("key", k);
          hit.set("value", v);
          if (o != null) hit.put("offer", id(o));
          if (c != null) hit.put("check", id(c));
        }
      }
    }
  }
}
