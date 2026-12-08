package io.github.furlanettoeduardo.radar.domain.port;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/** The fake, held to {@link EnrichmentBudgetContract} like the database adapter. */
public final class InMemoryEnrichmentBudget implements EnrichmentBudget {

  private static final Duration WINDOW = Duration.ofHours(24);

  private final int limit;
  private final Deque<Instant> calls = new ArrayDeque<>();
  private int spent;

  public InMemoryEnrichmentBudget(int limit) {
    this.limit = limit;
  }

  @Override
  public synchronized boolean tryAcquire(Instant now) {
    while (!calls.isEmpty() && !calls.peekFirst().isAfter(now.minus(WINDOW))) {
      calls.removeFirst();
    }
    if (calls.size() >= limit) {
      return false;
    }
    calls.addLast(now);
    spent++;
    return true;
  }

  /** Every call ever acquired, for tests that care how much was paid rather than when. */
  public synchronized int spent() {
    return spent;
  }
}
