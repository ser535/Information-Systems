package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import ru.itmo.lawfirm.api.ApiException;

@Service
class Directory {
  final Data db;
  final PasswordEncoder encoder;

  private final ru.itmo.lawfirm.service.LicenseService licenses;

  Directory(Data db, PasswordEncoder encoder, ru.itmo.lawfirm.service.LicenseService licenses) {
    this.licenses = licenses;
    this.db = db;
    this.encoder = encoder;
  }

  static String login(JsonNode b) {
    String l = text(b, "login").toLowerCase(Locale.ROOT);
    require(l.matches("[a-zа-яё0-9._-]{1,48}"), "Проверьте логин");
    return l;
  }

  static void validatePassword(String pwd) {
    require(
        pwd.length() >= 8 && !pwd.isBlank() && pwd.getBytes(StandardCharsets.UTF_8).length <= 72,
        "Пароль от 8 символов до 72 байт");
  }

  byte[] hash(String pwd) {
    validatePassword(pwd);
    return encoder.encode(pwd).getBytes(StandardCharsets.UTF_8);
  }

  boolean verify(int key, String pwd) {
    byte[] h =
        db.sql.queryForObject("select password_hash from users where id=?", byte[].class, key);
    return pwd.getBytes(StandardCharsets.UTF_8).length <= 72
        && encoder.matches(pwd, new String(h, StandardCharsets.UTF_8));
  }

  void profile(JsonNode b, int actor) {
    db.one("select id from users where id=? for update", actor);
    require(verify(actor, b.path("currentPassword").asText("")), "Неверный текущий пароль");
    var name = b.hasNonNull("name") ? text(b, "name") : null;
    require(name == null || (!name.isBlank() && name.length() <= 255), "Проверьте имя");
    var pwd = b.path("newPassword").asText("");
    db.sql.update(
        "update users set login=?,full_name=coalesce(?,full_name),password_hash=coalesce(?,password_hash),revision=revision+1 where"
            + " id=?",
        login(b),
        name,
        pwd.isEmpty() ? null : hash(pwd),
        actor);
  }

  int staff(JsonNode b, int actor) {
    int key = id(b);
    licenses.lock();
    var status = licenses.status();
    if (status.required() && !status.valid())
      throw new ApiException(HttpStatus.LOCKED, "Требуется лицензия");
    boolean grows =
        key == 0
            || (b.path("active").asBoolean()
                && !db.one("select is_active from users where id=?", key)
                    .path("is_active")
                    .asBoolean());
    if (grows
        && status.maxUsers() != null
        && db.sql.queryForObject("select count(*) from users where is_active", Long.class)
            >= status.maxUsers())
      throw ApiException.conflict(
          "Достигнут лимит активных пользователей по лицензии ("
              + status.maxUsers()
              + "). Отключите ненужную учётную запись.");
    require(key != actor, "Нельзя изменить свой доступ");
    if (key == 0) {
      require(!text(b, "name").isEmpty(), "Укажите имя");
      key =
          db.insert(
              "insert into users(login,password_hash,full_name) values(?,?,?)",
              login(b),
              hash(b.path("password").asText("")),
              text(b, "name"));
    } else {
      db.one("select id from users where id=? for update", key);
      if (db.sql.update(
              "update users set is_active=?,revision=revision+1 where id=? and revision=?",
              b.path("active").asBoolean(),
              key,
              b.path("revision").asLong())
          != 1) stale();
      db.sql.update(
          "delete from user_roles where user_id=? and role_id in(select id from roles where code in"
              + " ('ADMIN','MANAGER'))",
          key);
    }
    db.sql.update(
        "insert into user_roles select ?,id from roles where code=?",
        key,
        b.path("admin").asBoolean() ? "ADMIN" : "MANAGER");
    return key;
  }

  int save(JsonNode b, int actor) {
    var p = b.path("person");
    int key = id(p);
    String name = text(p, "name"),
        inn = text(p, "inn"),
        ogrn = text(p, "ogrn"),
        kind = text(p, "kind"),
        birth = text(p, "birth");
    boolean individual = kind.equals("person");
    require(
        (individual || kind.equals("company")) && !name.isBlank() && name.length() <= 512,
        "Проверьте тип и имя");
    require(
        inn.isEmpty() || inn.matches(individual ? "[0-9]{12}" : "[0-9]{10}"),
        "Проверьте длину ИНН");
    require(ogrn.isEmpty() || (!individual && ogrn.matches("[0-9]{13}")), "Проверьте ОГРН");
    if (!birth.isEmpty())
      try {
        require(
            !java.time.LocalDate.parse(birth).isAfter(java.time.LocalDate.now()),
            "Дата рождения в будущем");
      } catch (java.time.format.DateTimeParseException e) {
        throw ApiException.bad("Проверьте дату");
      }
    var roles = p.path("roles");
    require(roles.isArray() && !roles.isEmpty(), "Укажите роль");
    for (var r : roles)
      require(Set.of("agent", "client", "opponent").contains(r.asText()), "Неизвестная роль");
    if (key != 0) {
      var old = db.one("select * from directory where id=?", key);
      require(text(old, "kind").equals(kind), "Нельзя изменить тип");
      for (var r : old.get("roles")) require(Evaluator.has(roles, r.asText()), "Нельзя снять роль");
    }
    var duplicates =
        db.rows(
            """
with d as (select id,name,case when inn<>'' and inn=? then 'ИНН' when ogrn<>'' and ogrn=? then 'ОГРН'
  when email<>'' and lower(email)=lower(?) then 'Электронная почта'
  when phone<>'' and regexp_replace(phone,'[^0-9]','','g')=regexp_replace(?,'[^0-9]','','g') then 'Телефон' end reason,
  case when kind=? then round(similarity(name,?)*100) else 0 end score,birth<>'' and birth=? born
  from directory where id<>?)
select id,name,coalesce(reason,case when born then 'Дата рождения и ФИО' else 'Похожее название' end) reason,
  case when reason is null then score else 100 end score,coalesce(reason in ('ИНН','ОГРН'),false) hard
from d where reason is not null or score>case when born then 30 else 60 end order by hard desc,score desc limit 25
""",
            inn,
            ogrn,
            text(p, "email"),
            text(p, "phone"),
            kind,
            name,
            birth,
            key);
    boolean hard = duplicates.stream().anyMatch(x -> x.get("hard").asBoolean());
    if (hard || (!duplicates.isEmpty() && !b.path("confirmNew").asBoolean()))
      throw new ApiException(
          HttpStatus.CONFLICT,
          hard ? "ИНН или ОГРН уже зарегистрирован" : "Есть похожие записи",
          duplicates);
    if (key == 0)
      key =
          db.insert(
              "insert into persons(phone,email,address) values(?,?,?)",
              text(p, "phone"),
              text(p, "email"),
              text(p, "address"));
    else if (db.sql.update(
            "update persons set phone=?,email=?,address=?,version=version+1 where id=? and"
                + " version=?",
            text(p, "phone"),
            text(p, "email"),
            text(p, "address"),
            key,
            p.path("version").asLong())
        != 1) stale();
    if (individual)
      db.sql.update(
          """
insert into individuals(person_id,full_name,birth_date,inn) values(?,?,nullif(?,'')::date,nullif(?,''))
on conflict(person_id) do update set full_name=excluded.full_name,birth_date=excluded.birth_date,inn=excluded.inn
""",
          key,
          name,
          birth,
          inn);
    else
      db.sql.update(
          """
insert into legal_entities(person_id,name,short_name,inn,ogrn) values(?,?,?,nullif(?,''),nullif(?,''))
on conflict(person_id) do update set name=excluded.name,short_name=excluded.short_name,inn=excluded.inn,ogrn=excluded.ogrn
""",
          key,
          name,
          text(p, "shortName"),
          inn,
          ogrn);
    for (String role : List.of("client", "opponent"))
      if (Evaluator.has(roles, role))
        db.sql.update(
            "insert into " + role + "s(person_id,created_by) values(?,?) on conflict do nothing",
            key,
            actor);
    if (Evaluator.has(roles, "agent")) {
      var rate = p.path("percent");
      if (rate.isMissingNode()) {
        db.sql.update(
            "insert into agents(person_id,created_by) values(?,?) on conflict(person_id) do"
                + " nothing",
            key,
            actor);
        return key;
      }
      require(OfferPolicy.money(rate) && rate.asDouble() <= 100, "Проверьте ставку");
      db.sql.update(
          "insert into agents(person_id,created_by,commission_default) values(?,?,?) on"
              + " conflict(person_id) do update set commission_default=excluded.commission_default",
          key,
          actor,
          rate.decimalValue());
    }
    return key;
  }
}
