package ru.itmo.lawfirm.live;

import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class StreamClock {
  private final String epoch = UUID.randomUUID().toString();
  private volatile long sequence;

  String cursor() {
    return epoch + "-" + sequence;
  }

  String advance() {
    sequence++;
    return cursor();
  }
}
