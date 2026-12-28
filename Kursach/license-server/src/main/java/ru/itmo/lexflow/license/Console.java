package ru.itmo.lexflow.license;

import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class Console {
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm'Z'").withZone(ZoneOffset.UTC);
  private static final String USAGE =
      """
      lexlicense init | start | status | logs | stop | serve [--port 8787] | public-key
      lexlicense admin-password [--generate]
      lexlicense issue --name NAME --users N [--until 2030-01-01T00:00:00Z] [--out FILE]
      lexlicense list | history ID | limit ID N | expiry ID DATE|never
      lexlicense rename ID NAME
      lexlicense revoke ID | restore ID | release ID
      """;

  static void run(String[] input) throws Exception {
    var args = new ArrayList<>(Arrays.asList(input));
    String data =
        option(args, "--data", System.getenv().getOrDefault("LEXFLOW_ISSUER_DIR", "data"));
    var store = new LicenseStore(Path.of(data));
    if (args.isEmpty()) throw new IllegalArgumentException(USAGE);
    String action = args.removeFirst();
    switch (action) {
      case "--help", "-h" -> System.out.print(USAGE);
      case "admin-password" -> {
        boolean generate = args.equals(List.of("--generate"));
        if (!generate) size(args, 0);
        store.signer();
        AdminAccess.password(Path.of(data), generate);
      }
      case "init" -> {
        size(args, 0);
        store.initialize();
        System.out.println("Хранилище создано " + data);
      }
      case "public-key" -> {
        size(args, 0);
        System.out.println(store.signer().publicText);
      }
      case "list" -> {
        size(args, 0);
        System.out.println(
            "ID  Название  Статус  Лимит  Действует до  UUID установки  Последняя связь");
        for (var row : store.list()) {
          var expires = (Number) row.get("expires");
          var state =
              ((Number) row.get("revoked")).intValue() != 0
                  ? "отозвана"
                  : expires != null && expires.longValue() <= Instant.now().getEpochSecond()
                      ? "истекла"
                      : row.get("installation") == null ? "свободна" : "привязана";
          System.out.printf(
              "%s  %s  %s  %s  %s  %s  %s%n",
              row.get("id"),
              Objects.toString(row.get("name"), "Без названия"),
              state,
              row.get("max_users"),
              stamp(expires),
              Objects.toString(row.get("installation"), "—"),
              stamp(row.get("last_seen")));
        }
      }
      case "history" -> {
        size(args, 1);
        for (var row : store.history(positive(args.getFirst())))
          System.out.printf(
              "%s  %s  %s  %s  %s  %s%n",
              stamp(row.get("at")),
              row.get("event"),
              Objects.toString(row.get("name"), "—"),
              Objects.toString(row.get("installation"), "—"),
              row.get("max_users"),
              stamp(row.get("expires")));
      }
      case "rename" -> {
        size(args, 2);
        int id = positive(args.getFirst());
        store.rename(id, args.getLast());
        System.out.println("Лицензия " + id + " обновлена");
      }
      case "issue" -> {
        String name = LicenseStore.requireName(option(args, "--name", null));
        int count = positive(option(args, "--users", ""));
        Long until = expiry(option(args, "--until", "never"));
        String file = option(args, "--out", null);
        size(args, 0);
        store.signer();
        if (file == null) {
          var issued = store.issue(name, count, until);
          System.out.println(issued + " · сохраните ключ сейчас");
          System.out.println(issued.key());
        } else {
          Path out = Path.of(file);
          SigningKey.createPrivateFile(out);
          var issued = store.issue(name, count, until);
          Files.writeString(out, issued.key() + "\n", StandardOpenOption.WRITE);
          System.out.println(issued + " · " + out);
        }
      }
      case "limit", "expiry", "restore", "release", "revoke" -> {
        size(args, action.equals("limit") || action.equals("expiry") ? 2 : 1);
        int id = positive(args.getFirst());
        Long value =
            switch (action) {
              case "limit" -> (long) positive(args.getLast());
              case "expiry" -> expiry(args.getLast());
              default -> null;
            };
        store.change(id, action, value);
        System.out.println("Лицензия " + id + " обновлена");
      }
      default -> throw new IllegalArgumentException(USAGE);
    }
  }

  static String option(List<String> args, String key, String fallback) {
    int i = args.indexOf(key);
    if (i < 0) return fallback;
    args.remove(i);
    if (i == args.size()) throw new IllegalArgumentException("Укажите значение " + key);
    return args.remove(i);
  }

  private static void size(List<String> args, int n) {
    if (args.size() != n) throw new IllegalArgumentException(USAGE);
  }

  static int positive(String input) {
    try {
      int value = Integer.parseInt(input);
      if (value > 0) return value;
    } catch (NumberFormatException ignored) {
    }
    throw new IllegalArgumentException("Нужно целое число от 1 до 2147483647");
  }

  static Long expiry(String value) {
    if (value.equals("never")) return null;
    try {
      long ts = OffsetDateTime.parse(value).toEpochSecond();
      if (ts > Instant.now().getEpochSecond()) return ts;
    } catch (DateTimeException ignored) {
    }
    throw new IllegalArgumentException(
        "Укажите будущую дату с часовым поясом, например 2030-01-01T00:00:00Z");
  }

  private static String stamp(Object value) {
    return value == null ? "—" : DATE.format(Instant.ofEpochSecond(((Number) value).longValue()));
  }
}
