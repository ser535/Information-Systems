package ru.itmo.lawfirm.live;

import java.util.List;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.lawfirm.integration.AffiliationClient;
import ru.itmo.lawfirm.integration.AffiliationClient.*;

// Request-local. The first attempt rolls back before the network call. The second
// repeats permission, version, direct conflict and candidate checks under the lock.
final class RegistryLookup {
  private final AffiliationClient client;
  private Request request;
  private Decision decision;
  private int archive;

  RegistryLookup(AffiliationClient client) {
    this.client = client;
  }

  private static final class Pending extends RuntimeException {}

  <T> T execute(TransactionTemplate tx, Supplier<T> command) {
    try {
      return tx.execute(status -> command.get());
    } catch (Pending pending) {
      decision = client.check(request.opponent(), request.protectedClients());
      return tx.execute(status -> command.get());
    }
  }

  Decision resolve(Company opponent, List<Company> candidates, int years) {
    if (candidates.isEmpty() || !client.configured()) return client.check(opponent, candidates);
    var current = new Request(opponent, candidates);
    if (decision == null) {
      request = current;
      archive = years;
      throw new Pending();
    }
    if (!current.equals(request) || archive != years) Data.stale();
    return decision;
  }
}
