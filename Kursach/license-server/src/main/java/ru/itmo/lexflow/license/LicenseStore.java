package ru.itmo.lexflow.license;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.sqlite.*;

final class LicenseStore {
  private final Path home;
  private final Path privateKey;
  private final Path database;
  private final SQLiteDataSource source;
  final JdbcTemplate db;
  final TransactionTemplate tx;

  LicenseStore(Path directory) {
    home = directory.toAbsolutePath().normalize();
    privateKey = home.resolve("issuer.pem");
    database = home.resolve("licenses.sqlite");
    SQLiteConfig config = new SQLiteConfig();
    config.enforceForeignKeys(true);
    config.setBusyTimeout(3000);
    // Writers must reserve the database before looking up the current binding.
    config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
    config.resetOpenMode(SQLiteOpenMode.CREATE);
    source = new SQLiteDataSource(config);
    source.setUrl("jdbc:sqlite:" + database);
    db = new JdbcTemplate(source);
    tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    if (Files.isRegularFile(database)) migrateNames();
  }

  // Existing licenses and events have no known recipient. Preserve their original IDs and history.
  private void migrateNames() {
    tx.executeWithoutResult(
        status -> {
          for (String table : List.of("licenses", "events")) {
            if (db.queryForObject(
                    "SELECT count(*) FROM pragma_table_info(?) WHERE name='name'",
                    Integer.class,
                    table)
                == 0)
              db.execute(
                  "ALTER TABLE "
                      + table
                      + " ADD COLUMN name TEXT CHECK(length(trim(name)) BETWEEN 1 AND 160)");
          }
        });
  }

  static String requireName(String value) {
    String name =
        value == null
            ? ""
            : value.replace('\u00a0', ' ').replace('\u202f', ' ').replace('\u2007', ' ').strip();
    if (name.isEmpty()
        || name.length() > 160
        || name.codePoints().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("Укажите название лицензии от 1 до 160 символов");
    return name;
  }

  void rename(long id, String input) {
    String name = requireName(input);
    tx.executeWithoutResult(
        status -> {
          if (db.update("UPDATE licenses SET name=? WHERE id=? AND name IS NOT ?", name, id, name)
              == 1) audit(id, "rename", null);
          else if (db.queryForObject("SELECT count(*) FROM licenses WHERE id=?", Integer.class, id)
              == 0) throw new IllegalArgumentException("Лицензия не найдена");
        });
  }

  Path adminFile() {
    return home.resolve("admin.bcrypt");
  }

  void initialize() throws Exception {
    Files.createDirectories(
        home, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    if (Files.exists(privateKey) || Files.exists(database))
      throw new IllegalStateException("Хранилище уже существует. Проверьте комплект БД и ключа.");
    var signer = SigningKey.generate(privateKey);
    SigningKey.createPrivateFile(database);
    tx.executeWithoutResult(
        status -> {
          new ResourceDatabasePopulator(new ClassPathResource("license-schema.sql"))
              .execute(source);
          db.update("INSERT INTO issuer VALUES(1,?)", SigningKey.digest(signer.publicText));
        });
  }

  SigningKey signer() throws Exception {
    var signer = SigningKey.load(privateKey);
    if (!SigningKey.digest(signer.publicText).equals(fingerprint()))
      throw new IllegalStateException("Ключ подписи не соответствует базе лицензий.");
    return signer;
  }

  String fingerprint() {
    return db.queryForObject("SELECT fingerprint FROM issuer WHERE singleton=1", String.class);
  }

  void audit(long id, String event, String device) {
    db.update(
        """
        INSERT INTO events(at,license,event,installation,max_users,expires,name)
        SELECT ?,id,?,coalesce(?,installation),max_users,expires,name FROM licenses WHERE id=?
        """,
        Instant.now().getEpochSecond(),
        event,
        device,
        id);
  }

  record Issued(long number, String key) {
    @Override
    public String toString() {
      return "Лицензия " + number;
    }
  }

  Issued issue(String input, int users, Long expires) {
    String name = requireName(input);
    byte[] random = new byte[14];
    new SecureRandom().nextBytes(random);
    String key = "LF-" + HexFormat.of().withUpperCase().formatHex(random);
    return tx.execute(
        status -> {
          db.update(
              "INSERT INTO licenses(digest,max_users,expires,name) VALUES (?,?,?,?)",
              SigningKey.digest(key),
              users,
              expires,
              name);
          long id = db.queryForObject("SELECT last_insert_rowid()", Long.class);
          audit(id, "issue", null);
          return new Issued(id, key);
        });
  }

  void change(long id, String command, Long value) {
    tx.executeWithoutResult(
        status -> {
          var rows =
              db.queryForList("SELECT installation FROM licenses WHERE id=?", String.class, id);
          if (rows.isEmpty()) throw new IllegalArgumentException("Лицензия не найдена");
          switch (command) {
            case "limit" -> db.update("UPDATE licenses SET max_users=? WHERE id=?", value, id);
            case "expiry" -> db.update("UPDATE licenses SET expires=? WHERE id=?", value, id);
            case "release" ->
                db.update(
                    "UPDATE licenses SET installation=NULL,key_id=NULL,last_seen=NULL WHERE id=?",
                    id);
            case "revoke", "restore" ->
                db.update(
                    "UPDATE licenses SET revoked=? WHERE id=?",
                    command.equals("revoke") ? 1 : 0,
                    id);
            default -> throw new IllegalArgumentException("Неизвестная команда");
          }
          audit(id, command, rows.getFirst());
        });
  }

  // Explicit projection shared by the admin list and real-time updates.
  private static final String SUMMARY =
      """
      SELECT id,name,max_users,expires,revoked,installation,last_seen,
        (SELECT max(e.id) FROM events e WHERE e.license=licenses.id) AS revision
      FROM licenses
      """;

  List<Map<String, Object>> list() {
    return db.queryForList(SUMMARY + " ORDER BY id DESC");
  }

  Map<String, Object> summary(long id) {
    return db.queryForMap(SUMMARY + " WHERE id=?", id);
  }

  List<Map<String, Object>> history(long id) {
    return db.queryForList(
        "SELECT at,event,name,installation,max_users,expires FROM events WHERE license=? ORDER BY"
            + " id DESC LIMIT 100",
        id);
  }
}
