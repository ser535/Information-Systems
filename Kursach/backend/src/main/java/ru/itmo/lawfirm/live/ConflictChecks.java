package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;
import static ru.itmo.lawfirm.live.Evaluator.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import ru.itmo.lawfirm.integration.AffiliationClient;

@Service
class ConflictChecks {
  final Data db;
  final JdbcTemplate sql;

  ConflictChecks(Data db) {
    this.db = db;
    this.sql = db.sql;
  }

  AffiliationClient.Company company(JsonNode p) {
    return new AffiliationClient.Company(id(p), text(p, "name"), text(p, "inn"), text(p, "ogrn"));
  }

  boolean check(
      ObjectNode m,
      Rules rules,
      int actor,
      JsonNode review,
      boolean signing,
      RegistryLookup lookup) {
    int key = id(m), opponent = m.get("opponent").asInt(), client = m.get("client").asInt();
    int years = rules.eval(m).base.get("years").asInt();
    boolean direct =
        sql.queryForObject(
            """
select exists(select from cases where id<>? and client_id=? and
(status='active' or (status='closed' and ?>0 and closed_at>=now()-make_interval(years=>?))))
""",
            Boolean.class,
            key,
            opponent,
            years,
            years);
    States.Result result = States.Result.OK;
    String reason = "Прямых совпадений нет.";
    if (direct) {
      result = States.Result.BLOCKED;
      reason = "Оппонент является клиентом по другому делу.";
    } else if (signing) return true;
    else if (review != null) {
      require(
          text(m.path("checks").path(0), "result").equals("warning")
              && !text(review, "reason").isEmpty()
              && review.path("conflict").isBoolean(),
          "Нужно обоснование ручной проверки");
      result = review.get("conflict").asBoolean() ? States.Result.BLOCKED : States.Result.OK;
      reason = "Ручная проверка. " + text(review, "reason");
    } else {
      var opponentRows =
          db.rows(
              "select person_id id,name,inn,ogrn from legal_entities where person_id=?", opponent);
      if (!opponentRows.isEmpty()) {
        var companies =
            db
                .rows(
                    """
select person_id id,name,inn,ogrn from legal_entities where person_id=? or person_id in
(select client_id from cases where id<>? and (status='active' or (status='closed' and ?>0 and closed_at>=now()-make_interval(years=>?)))) order by person_id
""",
                    client,
                    key,
                    years,
                    years)
                .stream()
                .map(this::company)
                .toList();
        var d = lookup.resolve(company(opponentRows.getFirst()), companies, years);
        result = States.Result.from(d.result());
        reason =
            result == States.Result.WARNING
                ? "Требуется ручная проверка связей юридических лиц."
                : result == States.Result.OK ? reason : d.reason();
      }
    }
    sql.update(
        "insert into conflict_checks(case_id,result,reason,checked_by) values(?,?,?,?)",
        key,
        result.sql(),
        reason,
        actor);
    boolean ok = result == States.Result.OK;
    sql.update("update cases set status=? where id=?", ok ? "waiting" : "checking", key);
    if (ok)
      sql.update(
          "update leads set status='waiting' where case_id=? and status in ('checking','new')",
          key);
    else
      sql.update(
          "update leads set status='checking',activated_at=null where case_id=? and status in"
              + " ('active','waiting','new') and contract_signed_at is null",
          key);
    return ok;
  }
}
