package ru.itmo.lawfirm.live;

import static ru.itmo.lawfirm.live.Data.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.cfg.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.*;
import ru.itmo.lawfirm.api.ApiException;

/** Typed input boundary. Read-only fields from UI projections cannot be persisted. */
final class Commands {
  enum Role {
    client,
    opponent,
    agent
  }

  enum Kind {
    person,
    company
  }

  enum Operation {
    save,
    publish,
    toggle,
    delete,
    discard
  }

  enum Policy {
    max,
    days,
    years
  }

  record Login(String login, String password) {}

  record Profile(String name, String login, String currentPassword, String newPassword) {}

  record User(
      Integer id,
      Long revision,
      String name,
      String login,
      String password,
      Boolean admin,
      Boolean active) {}

  record Person(
      Integer id,
      Long version,
      Kind kind,
      String name,
      String shortName,
      String inn,
      String ogrn,
      String birth,
      String email,
      String phone,
      String address,
      List<Role> roles,
      BigDecimal percent) {}

  record Participant(Person person, Boolean confirmNew) {}

  record Matter(
      Integer id,
      Long version,
      Integer client,
      Integer opponent,
      String description,
      Boolean confirmNew) {}

  record State(Integer caseId, Long version) {}

  record Lead(Integer caseId, Long version, Integer id) {}

  record Offer(
      Integer caseId,
      Long version,
      Integer id,
      Integer agent,
      BigDecimal amount,
      BigDecimal commission) {}

  record Review(Integer caseId, Long version, String reason, Boolean conflict) {}

  record Rule(Integer id, Policy type, BigDecimal value, String name) {}

  record Definition(String name, String ruleType, ObjectNode definition) {}

  record Program(Integer id, Long version, Operation operation, Definition rule) {}

  record Preview(Integer id, Integer caseId, Definition rule) {}

  record Llm(String url, String provider, String model, String token, Boolean active) {}

  record License(String key) {}

  record Empty() {}

  private static final ObjectMapper JSON =
      JsonMapper.builder()
          .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
          .disable(
              DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
              DeserializationFeature.ACCEPT_FLOAT_AS_INT)
          .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
          .serializationInclusion(JsonInclude.Include.NON_NULL)
          .withCoercionConfig(
              com.fasterxml.jackson.databind.type.LogicalType.Textual,
              c -> {
                for (var shape :
                    List.of(
                        CoercionInputShape.Integer,
                        CoercionInputShape.Float,
                        CoercionInputShape.Boolean)) c.setCoercion(shape, CoercionAction.Fail);
              })
          .build();

  static ObjectNode read(String op, JsonNode input) {
    require(input.isObject(), "Ожидался JSON-объект");
    Class<?> type =
        switch (op) {
          case "auth/login" -> Login.class;
          case "auth/profile" -> Profile.class;
          case "persons" -> Participant.class;
          case "cases" -> Matter.class;
          case "cases/offer" -> Offer.class;
          case "cases/sign", "cases/select" -> Lead.class;
          case "cases/review" -> Review.class;
          case "cases/check", "cases/close", "cases/cancel", "cases/restore" -> State.class;
          case "admin/users" -> User.class;
          case "admin/programs" -> Program.class;
          case "admin/preview" -> Preview.class;
          case "admin/rules" -> Rule.class;
          case "admin/license" -> License.class;
          case "admin/llm" -> Llm.class;
          case "admin/sync", "admin/deactivate", "admin/expire" -> Empty.class;
          default -> throw ApiException.missing("Нет операции");
        };
    ObjectNode b;
    try {
      b = JSON.valueToTree(JSON.treeToValue(input, type));
    } catch (Exception e) {
      throw ApiException.bad("Проверьте типы полей команды");
    }
    var target = op.equals("persons") ? input.path("person") : input;
    require(
        target.isObject()
            && (!target.has("id") || target.path("id").isIntegralNumber() && id(target) >= 0),
        "Проверьте идентификатор");
    if (op.equals("admin/preview") && input.has("caseId"))
      require(b.has("caseId") && b.get("caseId").asInt() >= 0, "Проверьте дело для предпросмотра");
    if (op.startsWith("cases/")) positive(b, "caseId");
    if (op.startsWith("cases/")
        || id(target) > 0
            && Set.of("cases", "persons", "admin/programs", "admin/users").contains(op))
      positive(target, op.equals("admin/users") ? "revision" : "version");
    switch (op) {
      case "auth/login" ->
          require(
              !text(b, "login").isEmpty() && !text(b, "password").isEmpty(),
              "Укажите логин и пароль");
      case "cases" -> {
        positive(b, "client");
        positive(b, "opponent");
      }
      case "cases/sign", "cases/select" -> positive(b, "id");
      case "cases/offer" -> positive(b, "agent");
      case "admin/users" -> {
        if (id(b) > 0) require(b.has("active") && b.has("admin"), "Укажите права доступа");
      }
      case "admin/programs" -> {
        require(b.has("operation"), "Укажите действие");
        if (!Set.of("save", "publish").contains(text(b, "operation"))) positive(b, "id");
      }
      case "admin/llm" -> require(b.has("active"), "Укажите состояние подключения");
      default -> {}
    }
    return b;
  }

  static void positive(JsonNode n, String key) {
    require(n.path(key).isIntegralNumber() && n.path(key).asLong() > 0, "Проверьте поле " + key);
  }
}
