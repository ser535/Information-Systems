package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;
import static ru.itmo.lawfirm.live.Evaluator.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.util.*;

final class OfferPolicy {
  static boolean money(JsonNode v) {
    return v.isNumber()
        && v.asDouble() >= 0
        && v.asDouble() <= 999999999999.99
        && v.decimalValue().stripTrailingZeros().scale() <= 2;
  }

  static boolean exceeds(JsonNode o, JsonNode l) {
    return o.path("commission")
            .decimalValue()
            .compareTo(
                o.path("amount")
                    .decimalValue()
                    .multiply(l.path("max").decimalValue())
                    .movePointLeft(2)
                    .setScale(2, RoundingMode.HALF_UP))
        > 0;
  }

  static String restriction(JsonNode o, JsonNode l) {
    if (!money(o.path("amount"))
        || o.path("amount").asDouble() == 0
        || !money(o.path("commission"))) return "Неполные условия";
    if (exceeds(o, l)) return "Лимит комиссии агента — " + text(l, "max") + "%";
    if (o.path("amount").asDouble() < l.path("minAmount").asDouble())
      return "Минимальная сумма — " + text(l, "minAmount") + " ₽";
    if (o.path("profit").asDouble() < l.path("floor").asDouble())
      return "Минимальная прибыль — " + text(l, "floor") + " ₽";
    if (o.path("margin").asDouble() < l.path("minMargin").asDouble())
      return "Минимальная маржа — " + text(l, "minMargin") + "%";
    return text(l, "deny");
  }

  static void describe(ObjectNode m, Evaluator e) {
    for (String k : List.of("lockParties", "lockCancel", "lockNew", "note"))
      m.put(k.equals("note") ? "ruleNote" : k, text(e.base, k));
    ObjectNode best = null;
    for (var row : m.path("offers")) {
      var o = (ObjectNode) row;
      var l = e.limits.get(id(o));
      boolean editable = open(m) && !o.hasNonNull("signed") && States.Offer.of(o).editable();
      o.put("eligible", false);
      if (!editable) continue;
      o.set("limit", l.get("max"));
      o.put("lockPrice", text(l, "lockPrice")).put("note", text(l, "note"));
      String reason = restriction(o, l);
      o.put("restriction", reason);
      if (States.Offer.of(o) == States.Offer.ACTIVE) {
        m.put("priority", id(o));
        o.put("expires", o.path("activated").asLong() + 86400000L * l.get("days").asLong());
      }
      if (reason.isEmpty() && States.Offer.of(o) != States.Offer.CHECKING) {
        o.put("eligible", true);
        if (best == null
            || o.path("profit").decimalValue().compareTo(best.path("profit").decimalValue()) > 0)
          best = o;
      }
    }
    if (best != null) m.put("best", id(best));
  }
}
