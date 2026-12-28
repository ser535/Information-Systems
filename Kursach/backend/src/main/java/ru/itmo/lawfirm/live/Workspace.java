package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.api.Requests;
import ru.itmo.lawfirm.integration.AffiliationClient;
import ru.itmo.lawfirm.service.*;

@RestController
@Profile("!legacy")
@RequestMapping("/api")
public class Workspace {
  final org.springframework.context.ApplicationEventPublisher events;
  final Data db;
  final Directory directory;
  final Matters matters;
  final SettingsService settings;
  final LicenseService license;

  final TransactionTemplate tx;
  final AffiliationClient client;
  final StreamClock clock;
  final ru.itmo.lawfirm.integration.GigaChatClient giga;

  Workspace(
      ru.itmo.lawfirm.integration.GigaChatClient giga,
      PlatformTransactionManager manager,
      AffiliationClient client,
      StreamClock clock,
      org.springframework.context.ApplicationEventPublisher events,
      Data db,
      Directory directory,
      Matters matters,
      SettingsService settings,
      LicenseService license) {
    this.events = events;
    this.tx = new TransactionTemplate(manager);
    this.client = client;
    this.clock = clock;
    this.giga = giga;
    this.db = db;
    this.directory = directory;
    this.matters = matters;
    this.settings = settings;
    this.license = license;
  }

  static void session(HttpServletRequest request, ObjectNode actor) {
    var s = request.getSession();
    s.setAttribute("uid", id(actor));
    s.setAttribute("rev", actor.path("revision").asLong());
  }

  @GetMapping("/auth/csrf")
  public Map<String, String> token(CsrfToken t) {
    return Map.of("token", t.getToken());
  }

  @PostMapping("/auth/login")
  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public ObjectNode login(@RequestBody JsonNode b, HttpServletRequest request) {
    var start = clock.cursor();
    b = Commands.read("auth/login", b);
    var users =
        db.rows(
            "select * from staff where login=? and active",
            text(b, "login").toLowerCase(Locale.ROOT));
    if (users.isEmpty() || !directory.verify(id(users.getFirst()), b.path("password").asText("")))
      throw new ApiException(
          HttpStatus.UNAUTHORIZED, "Неверный логин или пароль либо доступ отключён");
    var actor = users.getFirst();
    var w = view(actor, obj().put("cursor", start));
    if (request.getSession(false) != null) request.getSession().invalidate();
    session(request, actor);
    w.put("sessionSeconds", request.getSession().getMaxInactiveInterval());
    return w;
  }

  @PostMapping("/auth/logout")
  public ObjectNode logout(HttpServletRequest request) {
    request.getSession().invalidate();
    return obj();
  }

  ObjectNode actor(HttpServletRequest request) {
    var a = db.current(request);
    if (a == null) throw unauthorized();
    return a;
  }

  @GetMapping({"/workspace", "/auth/me"})
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public ObjectNode get(HttpServletRequest req, CsrfToken t) {
    var start = clock.cursor();
    t.getToken();
    var a = actor(req);
    if (req.getServletPath().equals("/api/auth/me")) return a;
    return view(a, obj().put("cursor", start))
        .put("sessionSeconds", req.getSession().getMaxInactiveInterval());
  }

  @GetMapping("/persons")
  public List<ObjectNode> search(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "") String role,
      @RequestParam(defaultValue = "0") int offset) {
    if (!validLicense()) throw new ApiException(HttpStatus.LOCKED, "Требуется лицензия");
    require(
        offset >= 0 && Set.of("", "client", "agent", "opponent").contains(role),
        "Проверьте параметры поиска");
    return db.rows(
        "select * from directory where (?='' or ?=any(roles)) and concat_ws('"
            + " ',name,inn,phone,email,ogrn) ilike ? order by name,id limit 40 offset ?",
        role,
        role,
        "%" + q + "%",
        Math.max(0, offset));
  }

  boolean validLicense() {
    var s = license.status();
    return !s.required() || s.valid();
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public ObjectNode snapshot(ObjectNode actor) {
    return view(actor, obj().put("cursor", clock.cursor()));
  }

  private ObjectNode licenseJson(LicenseService.Status s) {
    boolean valid = !s.required() || s.valid();
    var lic = obj().put("valid", valid).put("required", s.required()).put("offlineHours", 72);
    if (s.maxUsers() != null) lic.put("maxUsers", s.maxUsers());
    if (license.localMode()) lic.put("local", true).remove("offlineHours");
    if (s.lastSuccessfulSync() != null) lic.put("sync", s.lastSuccessfulSync().toEpochMilli());
    return lic;
  }

  ObjectNode view(ObjectNode actor, ObjectNode w) {
    var s = license.status();
    boolean valid = !s.required() || s.valid(), admin = actor.get("admin").asBoolean();
    w.set("me", actor);
    w.put("live", true);
    w.set("license", licenseJson(s));
    for (String k : List.of("users", "rules", "people", "cases", "programs")) w.putArray(k);
    w.putObject("policy");
    if (!valid) return w;
    var rules = new Rules(db);
    w.set("policy", rules.policy);
    w.put("custom", !rules.active.isEmpty());
    w.set("people", db.json.valueToTree(rules.people.values()));
    var cases = db.cases(0);
    for (var m : cases.values()) OfferPolicy.describe(m, rules.eval(m));
    w.set("cases", db.json.valueToTree(cases.values()));
    if (admin) {
      w.set("users", db.json.valueToTree(db.rows("select * from staff order by id")));
      w.set("rules", db.json.valueToTree(rules.rules));
      w.set("programs", db.json.valueToTree(rules.entries));
      w.set("llm", llm());
      w.put("registryConfigured", client.configured());
    }
    return w;
  }

  ObjectNode llm() {
    var configs =
        db.rows(
            "select provider,model,base_url url,is_active active,(case when"
                + " octet_length(api_token_encrypted)>0 then get_byte(api_token_encrypted,0)=1 else"
                + " false end) configured from llm_settings order by id desc limit 1");
    return configs.isEmpty() || !configs.getFirst().path("configured").asBoolean()
        ? obj()
            .put("provider", "GigaChat")
            .put("url", giga.base())
            .put("model", "GigaChat")
            .put("configured", false)
            .put("active", false)
        : configs.getFirst();
  }

  void lock(boolean exclusive) {
    db.sql.queryForList(
        exclusive
            ? "select pg_advisory_xact_lock(42388)"
            : "select pg_advisory_xact_lock_shared(42388)");
  }

  @PostMapping("/admin/llm/check")
  public ObjectNode checkLlm() {
    if (!validLicense()) throw new ApiException(HttpStatus.LOCKED, "Требуется лицензия");
    settings.probe(giga);
    return obj().put("delta", true).put("available", true);
  }

  @PostMapping("/admin/preview")
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public ObjectNode preview(@RequestBody JsonNode b) {
    if (!validLicense()) throw new ApiException(HttpStatus.LOCKED, "Требуется лицензия");
    b = Commands.read("admin/preview", b);
    var r = new Rules(db, false);
    var p = r.decode(b.path("rule")).put("id", id(b) == 0 ? Integer.MAX_VALUE : id(b));
    r.active.removeIf(x -> id(x) == id(p));
    r.active.add(p);
    r.sort();
    var out = obj();
    var rows = out.putArray("cases");
    int matches = 0, expires = 0, changed = 0;
    var before = new Rules(db, false, false, r.now);
    var openRows = db.batch(openIds(0)).values();
    before.preload(openRows);
    r.preload(openRows);
    for (var m : openRows)
      if (Evaluator.open(m)) {
        var e = r.eval(m);
        var old = before.eval(m);
        if (!old.base.equals(e.base) || !old.limits.equals(e.limits)) changed++;
        for (var hit : e.hits)
          if (hit.path("program").asInt() == id(p)) {
            matches++;
            break;
          }
        OfferPolicy.describe(m, e);
        for (var o : m.get("offers"))
          if (o.has("expires") && o.path("expires").asLong() <= r.now) expires++;
        if (id(m) == b.path("caseId").asInt() || !b.has("caseId")) {
          var row = rows.addObject();
          row.set("matter", m);
          row.set("hits", e.hits);
          row.set("base", e.base);
        }
      }
    return out.put("matches", matches).put("expires", expires).put("changed", changed);
  }

  List<Integer> openIds(int person) {
    String filter =
        person == 0
            ? ""
            : " and (client_id=? or opponent_id=? or exists(select from leads where case_id=c.id"
                + " and agent_id=?))";
    return db.sql.queryForList(
        "select id from cases c where status in ('new','waiting','checking')"
            + filter
            + " order by id",
        Integer.class,
        person == 0 ? new Object[0] : new Object[] {person, person, person});
  }

  // Exclusive rule/directory lock held. Compare projections using the same raw rows.
  void recompute(Rules before, Rules after, int person, int actor, ObjectNode out) {
    var items = db.batch(openIds(person)).values();
    before.preload(items);
    after.preload(items);
    for (var m : items) {
      var old = m.deepCopy();
      OfferPolicy.describe(old, before.eval(old));
      OfferPolicy.describe(m, after.eval(m));
      if (matters.sync(m, after, actor)) {
        matters.touch(id(m), actor, "priority");
        m = matters.load(id(m), after);
      }
      if (!m.equals(old)) out.withArray("cases").add(m);
    }
  }

  @PostMapping({
    "/persons",
    "/cases",
    "/cases/check",
    "/cases/review",
    "/cases/offer",
    "/cases/select",
    "/cases/sign",
    "/cases/close",
    "/cases/cancel",
    "/cases/restore",
    "/admin/expire",
    "/admin/users",
    "/admin/rules",
    "/admin/programs",
    "/admin/license",
    "/admin/sync",
    "/admin/deactivate",
    "/admin/llm",
    "/auth/profile"
  })
  public ObjectNode mutate(HttpServletRequest req, @RequestBody JsonNode body) {
    var op = req.getServletPath().substring(5);
    var b = Commands.read(op, body);
    var lookup = new RegistryLookup(client);
    return lookup.execute(tx, () -> dispatch(req, op, b, lookup));
  }

  ObjectNode dispatch(HttpServletRequest req, String op, JsonNode b, RegistryLookup lookup) {
    var a = actor(req);
    int uid = id(a);
    boolean licenseOp =
        op.equals("admin/license") || op.equals("admin/sync") || op.equals("admin/deactivate");
    if (!licenseOp && !validLicense())
      throw new ApiException(HttpStatus.LOCKED, "Требуется лицензия");
    if (op.startsWith("admin/") && !a.path("admin").asBoolean())
      throw new ApiException(HttpStatus.FORBIDDEN, "Доступ запрещён");
    boolean exclusive = Set.of("admin/rules", "admin/programs", "persons").contains(op);
    if (exclusive || op.startsWith("cases") || op.equals("admin/expire")) lock(exclusive);
    var out = obj().put("delta", true);
    ObjectNode old = null;
    switch (op) {
      case "auth/profile" -> {
        directory.profile(b, uid);
        var me = db.one("select * from staff where id=?", uid);
        session(req, me);
        out.set("me", me);
        out.putArray("users").add(me);
      }
      case "admin/users" ->
          out.putArray("users")
              .add(db.one("select * from staff where id=?", directory.staff(b, uid)));
      case "admin/programs", "admin/rules" -> {
        var before = new Rules(db, true, false);
        if (op.equals("admin/rules")) before.base(b, uid);
        else out.put("savedProgramId", before.save(b, uid));
        var after = new Rules(db, true, false, before.now);
        Changes.compare(out, "programs", before.entries, after.entries);
        Changes.compare(out, "rules", before.rules, after.rules);
        boolean policy = !before.policy.equals(after.policy);
        if (policy) out.set("policy", after.policy);
        if (before.active.isEmpty() != after.active.isEmpty())
          out.put("custom", !after.active.isEmpty());
        if (policy || !before.active.equals(after.active)) recompute(before, after, 0, uid, out);
      }
      case "admin/llm" -> {
        if ("GigaChat".equalsIgnoreCase(text(b, "provider")))
          require(giga.base().equals(text(b, "url")), "Проверьте адрес GigaChat");
        settings.save(
            new Requests.LlmInput(
                text(b, "provider"),
                text(b, "url"),
                text(b, "model"),
                text(b, "token"),
                b.path("active").asBoolean()),
            uid);
        out.set("llm", llm());
      }
      case "admin/license", "admin/sync", "admin/deactivate" -> {
        if (op.equals("admin/license")) license.activate(text(b, "key"));
        else license.refresh(0, op.equals("admin/sync") ? "sync" : "deactivate");
        out = view(a, obj().put("cursor", clock.cursor()));
        events.publishEvent(new Changes(obj().put("reset", true), obj(), out));
        return out;
      }
      case "admin/expire" -> matters.refresh(new Rules(db, false), uid, out);
      case "persons" -> {
        var before = id(b.path("person")) > 0 ? new Rules(db, false) : null;
        if (before != null && !before.active.isEmpty())
          before.fetch(new HashSet<>(Set.of(id(b.path("person")))));
        int key = directory.save(b, uid);
        out.put("savedPersonId", key);
        out.putArray("people").add(db.one("select * from directory where id=?", key));
        if (before != null && !before.active.isEmpty())
          recompute(before, new Rules(db, false, false, before.now), key, uid, out);
      }
      default ->
          old = matters.change(op.equals("cases") ? op : op.substring(6), b, uid, out, lookup);
    }
    var changes = Changes.from(out, old);
    if (!a.path("admin").asBoolean()) out.remove("users");
    if (!changes.empty()) events.publishEvent(changes);
    return out;
  }

  @Scheduled(
      initialDelayString = "${lawfirm.license-check-ms:30000}",
      fixedDelayString = "${lawfirm.license-check-ms:300000}")
  public void renewLicense() {
    try {
      tx.executeWithoutResult(
          status -> {
            boolean before = validLicense();
            if (license.scheduledRefresh()) {
              var next = license.status();
              ObjectNode change = obj();
              if (before && next.valid()) change.set("license", licenseJson(next));
              else change.put("reset", true);
              events.publishEvent(new Changes(change, obj(), obj()));
            }
          });
    } catch (ApiException ex) {
      org.slf4j.LoggerFactory.getLogger(Workspace.class)
          .warn("Не удалось обновить лицензию. Повтор при следующей проверке.");
    }
  }

  @Scheduled(
      initialDelayString = "${lawfirm.expire-delay-ms}",
      fixedDelayString = "${lawfirm.expire-delay-ms}")
  @Transactional
  public void expire() {
    if (!validLicense()) return;
    lock(false);
    var out = obj();
    matters.refresh(new Rules(db, false), null, out);
    if (!out.isEmpty()) events.publishEvent(Changes.from(out, null));
  }
}
