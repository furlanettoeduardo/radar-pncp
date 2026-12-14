package io.github.furlanettoeduardo.radar.ingestion.pncp;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * Spaces requests to PNCP so that they start at least an interval apart, across every thread that
 * shares this pacer, and holds all of them after PNCP says it is being asked too often.
 *
 * <p>PNCP rate limits by burst rather than by any documented quota. Measured 2026-12-14: twelve
 * requests in about two seconds were answered and the thirteenth got a 429, with no {@code
 * Retry-After}, and the refusals lasted about half a minute; thirty requests three seconds apart
 * were all answered. A per-request retry cannot solve that, because every thread retries into the
 * same refusal. A shared spacing prevents the burst, and a shared hold makes a refusal stop
 * everyone rather than only the request that received it.
 *
 * <p>Slots are handed out under a lock and the waiting happens outside it, so a long hold never
 * keeps another thread from reading the clock. The lock is a {@link ReentrantLock} rather than
 * {@code synchronized} because the callers are virtual threads.
 */
final class RequestPacer {

  /** Waits for a duration; {@link Thread#sleep(Duration)} in production, a fake clock in tests. */
  @FunctionalInterface
  interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;
  }

  private final long intervalNanos;
  private final LongSupplier nanoTime;
  private final Sleeper sleeper;
  private final ReentrantLock lock = new ReentrantLock();

  private boolean anyTurnTaken;
  private long nextSlot;
  private boolean held;
  private long holdUntil;

  RequestPacer(Duration interval) {
    this(interval, System::nanoTime, Thread::sleep);
  }

  RequestPacer(Duration interval, LongSupplier nanoTime, Sleeper sleeper) {
    Objects.requireNonNull(interval, "a pacer needs an interval, zero for none");
    if (interval.isNegative()) {
      throw new IllegalArgumentException("the interval between requests cannot be negative");
    }
    this.intervalNanos = interval.toNanos();
    this.nanoTime = Objects.requireNonNull(nanoTime, "a pacer needs a clock");
    this.sleeper = Objects.requireNonNull(sleeper, "a pacer needs a way to wait");
  }

  /**
   * Blocks until this caller may start a request, and books the slot after it.
   *
   * <p>A caller that wakes inside a hold announced while it slept books again behind the hold, so a
   * 429 stops the requests already waiting as well as the ones still to come.
   */
  void awaitTurn() throws InterruptedException {
    long wait = book(false);
    while (wait > 0) {
      sleeper.sleep(Duration.ofNanos(wait));
      wait = book(true);
    }
  }

  /** Makes every caller wait at least this long from now; never brings a later slot forward. */
  void holdFor(Duration pause) {
    lock.lock();
    try {
      long until = nanoTime.getAsLong() + pause.toNanos();
      if (!held || until - holdUntil > 0) {
        holdUntil = until;
        held = true;
      }
      if (!anyTurnTaken || holdUntil - nextSlot > 0) {
        nextSlot = holdUntil;
        anyTurnTaken = true;
      }
    } finally {
      lock.unlock();
    }
  }

  /**
   * Books the next free slot and answers how long to wait for it. After a wait, only a hold that
   * still lies ahead makes the caller book again: its own slot has arrived otherwise.
   */
  private long book(boolean afterWaiting) {
    lock.lock();
    try {
      long now = nanoTime.getAsLong();
      if (afterWaiting && !(held && holdUntil - now > 0)) {
        return 0;
      }
      long slot = now;
      if (anyTurnTaken && nextSlot - slot > 0) {
        slot = nextSlot;
      }
      if (held && holdUntil - slot > 0) {
        slot = holdUntil;
      }
      anyTurnTaken = true;
      nextSlot = slot + intervalNanos;
      return slot - now;
    } finally {
      lock.unlock();
    }
  }
}
