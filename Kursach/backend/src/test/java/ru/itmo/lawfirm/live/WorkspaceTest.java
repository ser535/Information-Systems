package ru.itmo.lawfirm.live;

import static org.junit.jupiter.api.Assertions.*;
import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.lawfirm.api.ApiException;

@SpringBootTest(
    properties = {
      "lawfirm.expire-delay-ms=3600000",
      "lawfirm.affiliation-url=",
      "lawfirm.license-required=false"
    })
@EnabledIfEnvironmentVariable(named = "RUN_DB_TESTS", matches = "true")
@Transactional
class WorkspaceTest {
  @Autowired Data db;
  @Autowired Matters matters;
  @Autowired Directory directory;

  @Test
  void personInn() {
    assertThrows(
        DataIntegrityViolationException.class,
        () -> db.sql.update("update individuals set inn='1234567890' where person_id=1"));
  }

  @Test
  void companyInn() {
    assertThrows(
        DataIntegrityViolationException.class,
        () -> db.sql.update("update legal_entities set inn='123456789012' where person_id=2"));
  }

  @Test
  void preserveRate() {
    var p = db.one("select * from directory where id=5");
    var body = obj().put("confirmNew", true);
    body.set("person", p);
    p.put("percent", 15);
    directory.save(body, 1);
    p = db.one("select * from directory where id=5");
    p.withArray("roles").add("client");
    body.set("person", p);
    directory.save(body, 1);
    p = db.one("select * from directory where id=5");
    assertEquals(15, p.path("percent").asInt());
    p.put("percent", 0);
    body.set("person", p);
    directory.save(body, 1);
    assertEquals(0, db.one("select * from directory where id=5").get("percent").asInt());
  }

  @Test
  void expiry() {
    var r = new Rules(db);
    int key =
        db.insert(
            "insert into cases(client_id,opponent_id,status,description)"
                + " values(2,1,'waiting','expiry')");
    int first =
        db.insert(
            "insert into leads(case_id,agent_id,status,amount,commission,activated_at)"
                + " values(?,5,'active',100,0,to_timestamp(?/1000.0))",
            key,
            r.now - 90 * 86400000L);
    for (int a : new int[] {150, 350, 250})
      db.sql.update(
          "insert into leads(case_id,agent_id,status,amount,commission) values(?,6,'waiting',?,5)",
          key,
          a);
    assertTrue(matters.sync(key, r, 1));
    assertEquals(
        "expired", db.one("select status from leads where id=?", first).get("status").asText());
    assertEquals(
        350,
        db.one("select amount from leads where case_id=? and status='active'", key)
            .get("amount")
            .asInt());
    db.sql.update(
        "update leads set activated_at=now()-interval '200 days',contract_signed_at=now() where"
            + " case_id=? and status='active'",
        key);
    db.sql.update("update cases set status='active' where id=?", key);
    assertFalse(matters.sync(key, r, 1));
  }

  @Test
  void program() {
    var r = new Rules(db);
    var p =
        db.parse(
            """
{"ruleType":"case_policy","name":"Limits","definition":{"root":"cases","schema":1,"priority":1,"blocks":[
 {"kind":"leads.case_id","body":[{"kind":"conflict_checks.case_id","body":[{"kind":"if","mode":"any","tests":[
 {"field":"leads.amount","op":"ge","value":30000},{"field":"lead.commission_percent","op":"gt","value":150}],
 "body":[{"kind":"set","key":"commission.max_percent","value":9}],"otherwise":[{"kind":"set","key":"commission.max_percent","value":20}]}]}]}]}}
""");
    var b = obj().put("operation", "save").put("version", 0);
    b.set("rule", p);
    int id = r.save(b, 1);
    assertTrue(new Rules(db).active.isEmpty());
    b.put("operation", "publish").put("id", id).put("version", 1);
    new Rules(db).save(b, 1);
    var live = new Rules(db);
    var m =
        db.parse(
            """
{"status":"waiting","offers":[{"id":11,"amount":20000,"commission":50},{"id":12,"amount":50000,"commission":100}],"checks":[{"id":1}]}
""");
    var e = live.eval(m);
    assertEquals(20, e.limits.get(11).get("max").asInt());
    assertEquals(9, e.limits.get(12).get("max").asInt());
    assertThrows(ApiException.class, () -> live.save(b, 1));
    var action = (ObjectNode) p.at("/definition/blocks/0/body/0/body/0/body/0");
    action.put("value", 101);
    assertThrows(ApiException.class, () -> live.decode(p));
    action.put("value", 1).put("key", "cases.updated_at");
    assertThrows(ApiException.class, () -> live.decode(p));
  }

  @Test
  void roleReferencesAndTogglesOnLargeDirectory() {
    db.sql.update(
        """
with added as (
  insert into persons(address) select 'registry-'||i from generate_series(1,10000) i returning id,address
) insert into individuals(person_id,full_name) select id,address from added
""");
    int client = db.sql.queryForObject("select max(id) from persons", Integer.class);
    db.sql.update("insert into clients(person_id,created_by) values(?,1)", client);
    int key =
        db.insert(
            "insert into cases(client_id,opponent_id,status,description) values(?,1,'waiting','rule"
                + " test')",
            client);
    db.sql.update(
        "insert into leads(case_id,agent_id,status,amount,commission)"
            + " values(?,5,'waiting',1000,30)",
        key);
    var program =
        db.parse(
            """
  {"name":"Roles","ruleType":"case_policy","definition":{"root":"cases","schema":1,"priority":5,
    "blocks":[{"kind":"if","mode":"all","tests":[
      {"field":"cases.client_id","op":"eq","value":%d},
      {"field":"cases.opponent_id","op":"eq","value":1}],
      "otherwise":[],"body":[{"kind":"leads.case_id","body":[{"kind":"if","mode":"all","tests":[
      {"field":"leads.agent_id","op":"eq","value":5}],"otherwise":[],
      "body":[{"kind":"set","key":"commission.max_percent","value":9}]}]}]}]}}
"""
                .formatted(client));
    var command = obj().put("operation", "save").put("version", 0);
    command.set("rule", program);
    int id = new Rules(db, true, false).save(command, 1);
    var draft = new Rules(db, true, false);
    assertEquals(java.util.Set.of(client, 1, 5), draft.people.keySet());
    assertEquals(30, matters.load(key, draft).path("offers").get(0).path("limit").asInt());
    command.put("operation", "publish").put("id", id).put("version", 1);
    draft.save(command, 1);
    for (int v = 2; v <= 4; v++) {
      var active = new Rules(db, false);
      assertEquals(
          v == 3 ? 30 : 9, matters.load(key, active).path("offers").get(0).path("limit").asInt());
      assertTrue(active.people.size() <= 3);
      new Rules(db, true, false).save(command.put("operation", "toggle").put("version", v), 1);
    }
    var test = (ObjectNode) program.at("/definition/blocks/0/tests/0");
    test.put("value", client - 1);
    assertThrows(ApiException.class, () -> new Rules(db, false).decode(program));
    test.put("value", 4294967296L + client);
    assertThrows(ApiException.class, () -> new Rules(db, false).decode(program));
  }
}
