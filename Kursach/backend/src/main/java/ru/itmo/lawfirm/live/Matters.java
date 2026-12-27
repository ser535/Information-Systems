package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;
import static ru.itmo.lawfirm.live.Evaluator.*;
import static ru.itmo.lawfirm.live.OfferPolicy.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import ru.itmo.lawfirm.api.ApiException;

@Service
class Matters {
  final Data db;
  final JdbcTemplate sql;

  final ConflictChecks conflicts;

  Matters(Data db, ConflictChecks conflicts) {
    this.conflicts = conflicts;
    this.db = db;
    sql = db.sql;
  }

  ObjectNode load(int key, Rules rules) {
    var m = db.cases(key).get(key);
    if (m == null) throw ApiException.missing("Нет дела");
    describe(m, rules.eval(m));
    return m;
  }

  boolean sync(int key, Rules rules, Integer actor) {
    return sync(load(key, rules), rules, actor);
  }

  boolean sync(ObjectNode m, Rules rules, Integer actor) {
    int key = id(m);
    if (States.Matter.of(m) != States.Matter.WAITING) return false;
    boolean expired = false;
    for (var o : m.get("offers"))
      if (id(o) == m.path("priority").asInt()) {
        if (o.path("expires").asLong() > rules.now) return false;
        sql.update(
            "update leads set status='expired',updated_by=? where id=? and contract_signed_at is"
                + " null",
            actor,
            id(o));
        expired = true;
      }
    if (expired) m = load(key, rules);
    for (var o : m.get("offers"))
      if (o.path("eligible").asBoolean() && (!expired || id(o) == m.path("best").asInt())) {
        sql.update(
            "update leads set status='active',activated_at=now(),updated_by=? where id=?",
            actor,
            id(o));
        return true;
      }
    return expired;
  }

  void touch(int key, Integer actor, String action) {
    sql.update("update cases set version=version+1,updated_by=? where id=?", actor, key);
    sql.update(
        "insert into case_events(case_id,actor,action,version) select id,?,?,version from cases"
            + " where id=?",
        actor,
        action,
        key);
  }

  // The common path locks only candidates. Time-dependent custom programs need the full waiting
  // set.
  void refresh(Rules rules, Integer actor, ObjectNode delta) {
    boolean simple = rules.active.isEmpty();
    String filter =
        simple
            ? " and not exists(select 1 from leads l where l.case_id=c.id and l.status='active' and"
                + " (l.contract_signed_at is not null or l.activated_at>now()-(? * interval '24"
                + " hours')))"
            : "";
    var keys =
        sql.queryForList(
            "select c.id from cases c where c.status='waiting' and exists(select from leads where"
                + " case_id=c.id and status in ('active','waiting'))"
                + filter
                + " order by c.id for update"
                + (actor == null ? " skip locked" : ""),
            Integer.class,
            simple ? new Object[] {rules.policy.get("days").asInt()} : new Object[0]);
    var changed = new ArrayList<Integer>();
    var candidates = db.batch(keys).values();
    rules.preload(candidates);
    for (var m : candidates) {
      describe(m, rules.eval(m));
      if (sync(m, rules, actor)) {
        touch(id(m), actor, "priority");
        changed.add(id(m));
      }
    }
    for (var m : db.batch(changed).values()) {
      describe(m, rules.eval(m));
      delta.withArray("cases").add(m);
    }
  }

  static void allow(JsonNode n, String k) {
    require(text(n, k).isEmpty(), text(n, k));
  }

  void offer(JsonNode b, ObjectNode m, Rules rules, int actor) {
    int key = id(m), agent = b.path("agent").asInt(), lid = id(b);
    var a = b.path("amount");
    var c = b.path("commission");
    require(
        money(a)
            && money(c)
            && a.asDouble() > 0
            && c.decimalValue().compareTo(a.decimalValue()) <= 0,
        "Проверьте сумму и комиссию");
    db.one("select person_id from agents where person_id=?", agent);
    if (lid == 0) {
      allow(m, "lockNew");
      lid =
          db.insert(
              "insert into leads(case_id,agent_id,amount,commission,status,created_by,updated_by)"
                  + " values(?,?,?,?,?,?,?)",
              key,
              agent,
              a.decimalValue(),
              c.decimalValue(),
              text(m, "status").equals("waiting") ? "waiting" : "checking",
              actor,
              actor);
    } else {
      db.one("select id from leads where case_id=? and id=?", key, lid);
      for (var o : m.get("offers")) if (id(o) == lid) allow(o, "lockPrice");
      require(
          sql.update(
                  "update leads set amount=?,commission=?,updated_by=? where id=? and agent_id=?"
                      + " and case_id=? and status in ('active','waiting','checking') and"
                      + " contract_signed_at is null",
                  a.decimalValue(),
                  c.decimalValue(),
                  actor,
                  lid,
                  agent,
                  key)
              == 1,
          "Недоступное предложение");
    }
    var updated = db.cases(key).get(key);
    var limits = rules.eval(updated).limits.get(lid);
    require(!exceeds(b, limits), "Лимит комиссии агента — " + text(limits, "max") + "%");
  }

  ObjectNode change(String op, JsonNode b, int actor, ObjectNode out, RegistryLookup lookup) {
    int key = op.equals("cases") ? id(b) : b.path("caseId").asInt();
    if (key != 0) {
      var v = db.one("select version from cases where id=? for update", key);
      if (v.path("version").asLong() != b.path("version").asLong()) stale();
    } else require(op.equals("cases"), "Нет дела");
    var rules = new Rules(db, false);
    var m = key == 0 ? null : load(key, rules);
    var previous = m;
    if (op.equals("cases")) {
      int c = b.path("client").asInt(), o = b.path("opponent").asInt();
      if (m != null && !open(m)) throw ApiException.conflict("Дело недоступно для редактирования");
      String desc = text(b, "description");
      require(c != o && !desc.isEmpty() && desc.length() <= 4000, "Проверьте стороны и описание");
      db.one("select person_id from clients where person_id=?", c);
      db.one("select person_id from opponents where person_id=?", o);
      boolean changed =
          m == null || c != m.path("client").asInt() || o != m.path("opponent").asInt();
      if (changed && m != null) allow(m, "lockParties");
      if (changed && !b.path("confirmNew").asBoolean()) {
        var similar =
            db.rows(
                "select * from matters where id<>? and status not in ('closed','cancelled') and"
                    + " (client=? or opponent=?)",
                key,
                c,
                o);
        if (!similar.isEmpty())
          throw new ApiException(HttpStatus.CONFLICT, "Есть похожие дела", similar);
      }
      if (key == 0) {
        key =
            db.insert(
                "insert into cases(client_id,opponent_id,description,created_by,updated_by)"
                    + " values(?,?,?,?,?)",
                c,
                o,
                desc,
                actor,
                actor);
        out.put("createdCaseId", key);
      } else
        sql.update(
            "update cases set client_id=?,opponent_id=?,description=? where id=?", c, o, desc, key);
      if (changed) conflicts.check(load(key, rules), rules, actor, null, false, lookup);
    } else if (op.equals("close")) {
      if (!text(m, "status").equals("active"))
        throw ApiException.conflict("Закрыть можно только принятое дело");
      sql.update("update cases set status='closed' where id=?", key);
      sql.update(
          "update leads set status='closed' where case_id=? and contract_signed_at is not null",
          key);
    } else if (op.equals("restore")) {
      if (!text(m, "status").equals("cancelled"))
        throw ApiException.conflict("Вернуть можно только отменённое дело");
      require(
          !sql.queryForObject(
              "select exists(select from leads where case_id=? and contract_signed_at is not"
                  + " null)",
              Boolean.class,
              key),
          "Восстановление недоступно");
      sql.update("update cases set status='new' where id=?", key);
      sql.update(
          "update leads set status=suspended_status,suspended_status=null where case_id=? and"
              + " status='cancelled' and suspended_status is not null",
          key);
      conflicts.check(load(key, rules), rules, actor, null, false, lookup);
    } else {
      if (!open(m)) throw ApiException.conflict("Дело недоступно для редактирования");
      switch (op) {
        case "cancel" -> {
          allow(m, "lockCancel");
          sql.update("update cases set status='cancelled' where id=?", key);
          sql.update(
              "update leads set suspended_status=status,status='cancelled' where case_id=? and"
                  + " status in ('new','checking','active','waiting') and contract_signed_at is"
                  + " null",
              key);
        }
        case "check", "review" ->
            conflicts.check(m, rules, actor, op.equals("review") ? b : null, false, lookup);
        case "offer" -> offer(b, m, rules, actor);
        case "select", "sign" -> {
          db.one("select id from leads where case_id=? and id=?", key, id(b));
          if (sync(m, rules, actor)) m = load(key, rules);
          boolean eligible = false;
          for (var l : m.get("offers"))
            if (id(l) == id(b)) eligible = l.path("eligible").asBoolean();
          if (!eligible
              || m.path("priority").asInt() != id(b)
              || States.Matter.of(m) != States.Matter.WAITING) stale();
          if (op.equals("sign")) {
            sql.queryForList(
                "select id from persons where id in (?,?) order by id for update",
                m.get("client").asInt(),
                m.get("opponent").asInt());
            boolean ok = conflicts.check(m, rules, actor, null, true, lookup);
            out.put("signed", ok);
            if (ok) {
              sql.update(
                  "update leads set contract_signed_at=now(),updated_by=? where id=?",
                  actor,
                  id(b));
              sql.update(
                  "update leads set status='cancelled' where case_id=? and status='waiting'", key);
              sql.update("update cases set status='active' where id=?", key);
            }
          }
        }
        default -> throw ApiException.missing("Нет операции");
      }
    }
    if (!Set.of("sign", "select", "cancel", "close").contains(op)) sync(key, rules, actor);
    touch(key, actor, op);
    out.putArray("cases").add(load(key, rules));
    return previous;
  }
}
