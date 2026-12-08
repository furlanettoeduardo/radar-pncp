package io.github.furlanettoeduardo.radar.ingestion.consumer;

import io.github.furlanettoeduardo.radar.domain.procurement.ProcurementContentionException;
import java.time.Duration;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Deciding whether a failed message deserves patience, and how much.
 *
 * <p>The classification looks obvious and is not. Spring has a {@code TransientDataAccessException}
 * hierarchy that reads as though it were exactly this question, and <b>it is the wrong one</b>: a
 * lost connection surfaces as {@code CannotGetJdbcConnectionException}, which extends {@code
 * NonTransientDataAccessResourceException}. Classifying on Spring's own notion of transient would
 * miss the single case this exists for. So the rule is stated the other way round: anything the
 * data access layer raises is the database's problem and worth waiting out, except the one kind
 * that is the payload's fault.
 *
 * <p>Anything unrecognised is poison on purpose. An unknown failure reaching the dead letter queue
 * in ninety seconds is a bug somebody notices; the same failure quietly retried for ten minutes is
 * a bug nobody notices.
 */
public final class ConsumerFailures {

  /** SQS refuses anything longer, and a refused call would lose the backoff entirely. */
  static final int MAX_SQS_VISIBILITY_SECONDS = 43_200;

  /**
   * Why twenty: what has to outlast an outage is the time between the first attempt and the LAST
   * one, and with three receives only two waits separate attempts. The wait after the third receive
   * is never followed by one, because SQS dead-letters a message when a fourth receive is
   * attempted.
   *
   * <p>So the span is base + base x multiplier: 30s + 600s = ten and a half minutes, which outlasts
   * a one to three minute RDS single-AZ maintenance reboot with room to spare. The multiplier was
   * four, chosen by summing all three waits (30 + 120 + 480); the attempts it actually bought
   * spanned two and a half minutes, shorter than the reboot it was sized for. See ADR 0013, which
   * amends the numbers in ADR 0012.
   */
  private static final int MULTIPLIER = 20;

  private ConsumerFailures() {}

  public static FailureKind classify(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof DataIntegrityViolationException) {
        // The one database failure the payload caused: a constraint it will violate every time.
        return FailureKind.POISON;
      }
      if (cause instanceof DataAccessException) {
        return FailureKind.TRANSIENT;
      }
      if (cause instanceof ProcurementContentionException) {
        // Every compare-and-set lost to another writer. The payload is fine, and by the next
        // receive the row has stopped moving: this is the definition of worth waiting out.
        return FailureKind.TRANSIENT;
      }
      if (cause == cause.getCause()) {
        break;
      }
    }
    return FailureKind.POISON;
  }

  /**
   * How long to hide the message before the next receive, growing with each one.
   *
   * <p>The first wait is the queue's own visibility timeout, so the first retry happens exactly
   * when SQS would have redelivered anyway and nothing is slower in the ordinary case.
   */
  public static int backoffSeconds(int receiveCount, Duration baseVisibility) {
    long seconds = baseVisibility.toSeconds();
    for (int receive = 1; receive < receiveCount; receive++) {
      seconds *= MULTIPLIER;
      if (seconds >= MAX_SQS_VISIBILITY_SECONDS) {
        return MAX_SQS_VISIBILITY_SECONDS;
      }
    }
    return (int) Math.min(seconds, MAX_SQS_VISIBILITY_SECONDS);
  }

  /**
   * Whether the redrive policy allows no receive after this one.
   *
   * <p>On the last receive, extending the visibility buys no retry: it only postpones the move to
   * the dead letter queue, by up to hours at the far end of the backoff.
   */
  public static boolean isLastReceive(int receiveCount, int maxReceiveCount) {
    return receiveCount >= maxReceiveCount;
  }

  /**
   * Seconds between the first attempt and the last one, if every receive fails transiently.
   *
   * <p>The sum of the waits that are followed by another attempt, which is every wait but the last.
   * This, not the sum of all of them, is the length of outage the consumer survives.
   */
  public static int attemptSpanSeconds(int maxReceiveCount, Duration baseVisibility) {
    long span = 0;
    for (int receive = 1; receive < maxReceiveCount; receive++) {
      span += backoffSeconds(receive, baseVisibility);
    }
    return (int) Math.min(span, Integer.MAX_VALUE);
  }
}
