package ru.itmo.lawfirm.live;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;

final class States {
  enum Matter {
    NEW,
    CHECKING,
    WAITING,
    ACTIVE,
    CANCELLED,
    CLOSED;

    static Matter of(JsonNode m) {
      return valueOf(Data.text(m, "status").toUpperCase(Locale.ROOT));
    }

    boolean open() {
      return this == NEW || this == CHECKING || this == WAITING;
    }
  }

  enum Offer {
    NEW,
    CHECKING,
    WAITING,
    ACTIVE,
    CANCELLED,
    EXPIRED,
    CLOSED;

    static Offer of(JsonNode o) {
      return valueOf(Data.text(o, "status").toUpperCase(Locale.ROOT));
    }

    boolean editable() {
      return this == ACTIVE || this == WAITING || this == CHECKING;
    }
  }

  enum Result {
    OK,
    WARNING,
    BLOCKED;

    static Result from(String result) {
      return valueOf(result.toUpperCase(Locale.ROOT));
    }

    String sql() {
      return name().toLowerCase(Locale.ROOT);
    }
  }
}
