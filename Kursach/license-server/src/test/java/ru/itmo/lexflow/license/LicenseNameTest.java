package ru.itmo.lexflow.license;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LicenseNameTest {
  @Test
  void upgradeAndRename(@TempDir Path home) throws Exception {
    var old = new LicenseStore(home);
    old.initialize();
    var issued = old.issue("А", 7, null);
    old.db.update("UPDATE licenses SET installation='host',key_id='key'");
    old.db.execute("ALTER TABLE events DROP COLUMN name");
    old.db.execute("ALTER TABLE licenses DROP COLUMN name");
    var store = new LicenseStore(home);
    var id = issued.number();
    assertNull(store.list().getFirst().get("name"));
    store.rename(id, "  ООО «Маяк»  ");
    store.rename(id, "ООО «Маяк»");
    var reopened = new LicenseStore(home);
    var row = reopened.list().getFirst();
    assertEquals("ООО «Маяк»", row.get("name"));
    assertEquals(7, row.get("max_users"));
    assertEquals("host", row.get("installation"));
    assertEquals(
        SigningKey.digest(issued.key()),
        reopened.db.queryForObject("SELECT digest FROM licenses", String.class));
    var history = reopened.history(id);
    assertEquals(2, history.size());
    assertNull(history.getLast().get("name"));
    assertEquals("rename", history.getFirst().get("event"));
    assertEquals("ООО «Маяк»", history.getFirst().get("name"));
    assertThrows(IllegalArgumentException.class, () -> reopened.rename(id, " \u00a0 "));
    assertThrows(IllegalArgumentException.class, () -> reopened.rename(id, "а".repeat(161)));
    assertThrows(IllegalArgumentException.class, () -> reopened.rename(id, "ООО\nМаяк"));
    assertEquals("ООО «Маяк»", reopened.list().getFirst().get("name"));
  }
}
