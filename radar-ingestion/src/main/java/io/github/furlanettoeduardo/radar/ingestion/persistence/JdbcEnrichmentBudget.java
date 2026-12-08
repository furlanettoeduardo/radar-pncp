package io.github.furlanettoeduardo.radar.ingestion.persistence;

import io.github.furlanettoeduardo.radar.domain.port.EnrichmentBudget;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The cost ceiling, counted in PostgreSQL so that it survives a restart and holds across instances.
 *
 * <p>Check and spend are one transaction behind a transaction-scoped advisory lock. Without the
 * lock two callers would each count the same calls, each find room for one more, and both spend it:
 * a ceiling that is exact only when nobody is racing it. The enrichment job already runs under
 * ShedLock, so the race needs two instances misbehaving at once; the lock costs one round trip and
 * makes the ceiling true whoever calls it. {@code JdbcEnrichmentBudgetIT} races twenty callers
 * against it.
 *
 * <p>The same transaction deletes calls that have left the window, so the table never holds more
 * than a day of rows and the count is a short range scan on {@code called_at}.
 */
public final class JdbcEnrichmentBudget implements EnrichmentBudget {

  /** An arbitrary constant naming this lock. Advisory locks share one namespace per database. */
  private static final long LOCK_KEY = 0x7261646172L; // "radar"

  private final JdbcClient jdbc;
  private final TransactionOperations transactions;
  private final int callsPerDay;

  public JdbcEnrichmentBudget(
      JdbcClient jdbc, TransactionOperations transactions, int callsPerDay) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC budget needs a client");
    this.transactions = Objects.requireNonNull(transactions, "a JDBC budget needs transactions");
    if (callsPerDay < 0) {
      throw new IllegalArgumentException("a budget cannot be negative but was " + callsPerDay);
    }
    this.callsPerDay = callsPerDay;
  }

  @Override
  public boolean tryAcquire(Instant now) {
    Objects.requireNonNull(now, "a budget needs to know when it is");
    var at = now.atOffset(ZoneOffset.UTC);
    Boolean granted =
        transactions.execute(
            status -> {
              jdbc.sql("SELECT pg_advisory_xact_lock(:key)")
                  .param("key", LOCK_KEY)
                  .query()
                  .listOfRows();
              jdbc.sql("DELETE FROM enrichment_call WHERE called_at <= :now - INTERVAL '24 hours'")
                  .param("now", at)
                  .update();
              int recent =
                  jdbc.sql("SELECT count(*) FROM enrichment_call").query(Integer.class).single();
              if (recent >= callsPerDay) {
                return false;
              }
              jdbc.sql("INSERT INTO enrichment_call (called_at) VALUES (:now)")
                  .param("now", at)
                  .update();
              return true;
            });
    return Boolean.TRUE.equals(granted);
  }
}
