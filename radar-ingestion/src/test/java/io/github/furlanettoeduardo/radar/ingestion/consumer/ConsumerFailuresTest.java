package io.github.furlanettoeduardo.radar.ingestion.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.procurement.ProcurementContentionException;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

/**
 * Telling a broken message apart from a broken afternoon.
 *
 * <p>A redrive policy counts receives, and it cannot see why a receive failed. Left alone, a
 * Postgres maintenance reboot consumes three receives exactly like a malformed payload does, and
 * sends perfectly good messages to the dead letter queue. Redrive would recover them, because the
 * consumer is idempotent — but a routine maintenance window should not need an operator.
 *
 * <p>So the two get different treatment, and the classification is tested on its own because the
 * obvious implementation of it is wrong. See {@link
 * #aLostConnectionIsNotASpringTransientException}.
 */
class ConsumerFailuresTest {

  @Test
  @DisplayName("a lost database connection is transient, and Spring does not call it that")
  void aLostConnectionIsNotASpringTransientException() {
    CannotGetJdbcConnectionException databaseDown =
        new CannotGetJdbcConnectionException("connection refused", new SQLException());

    assertThat(databaseDown)
        .as("the trap: classifying on Spring's own Transient type misses the case that matters")
        .isNotInstanceOf(TransientDataAccessException.class);
    assertThat(ConsumerFailures.classify(databaseDown)).isEqualTo(FailureKind.TRANSIENT);
  }

  @Test
  @DisplayName("a query timeout is transient too")
  void aQueryTimeoutIsTransient() {
    assertThat(ConsumerFailures.classify(new QueryTimeoutException("took too long")))
        .isEqualTo(FailureKind.TRANSIENT);
  }

  @Test
  @DisplayName("a constraint violation is poison: the payload is wrong and will stay wrong")
  void aConstraintViolationIsPoison() {
    assertThat(ConsumerFailures.classify(new DataIntegrityViolationException("check failed")))
        .as("this is the one database failure that retrying cannot fix")
        .isEqualTo(FailureKind.POISON);
  }

  @Test
  @DisplayName("a contract violation is poison, and so is anything unrecognised")
  void contractViolationsAndUnknownsArePoison() {
    assertThat(ConsumerFailures.classify(new UnsupportedSchemaVersionException(2, 1)))
        .isEqualTo(FailureKind.POISON);
    assertThat(ConsumerFailures.classify(new IllegalStateException("a bug we have not met")))
        .as("an unknown failure should reach the dead letter queue fast, where it is visible")
        .isEqualTo(FailureKind.POISON);
  }

  @Test
  @DisplayName("a transient failure wrapped in something else is still transient")
  void aWrappedTransientFailureIsStillTransient() {
    RuntimeException wrapped =
        new IllegalStateException(
            "while consuming", new CannotGetJdbcConnectionException("connection refused"));

    assertThat(ConsumerFailures.classify(wrapped)).isEqualTo(FailureKind.TRANSIENT);
  }

  @Test
  @DisplayName("losing every compare-and-set race is contention, which waiting out resolves")
  void contentionIsTransient() {
    // Another writer won three times in a row. Nothing about the payload is wrong, and the next
    // receive meets a row that has stopped moving.
    assertThat(
            ConsumerFailures.classify(
                new ProcurementContentionException(
                    new PncpControlNumber("44935278000126-1-000343/2025"), 3)))
        .isEqualTo(FailureKind.TRANSIENT);
  }

  @Test
  @DisplayName("the backoff grows twentyfold per receive, starting at the visibility timeout")
  void theBackoffGrowsPerReceive() {
    Duration base = Duration.ofSeconds(30);

    assertThat(ConsumerFailures.backoffSeconds(1, base)).isEqualTo(30);
    assertThat(ConsumerFailures.backoffSeconds(2, base)).isEqualTo(600);
  }

  @Test
  @DisplayName("the LAST ATTEMPT comes about ten minutes after the first, not two and a half")
  void theLastAttemptComesTenMinutesAfterTheFirst() {
    // The trap this used to fall into: with three receives, the wait after the THIRD one is never
    // followed by an attempt. SQS dead-letters a message when a fourth receive is attempted, so
    // only the waits after receives one and two separate real attempts. Summing all three counted
    // a span no attempt ever reaches: 30 + 120 + 480 = 630 looked right and delivered 150.
    Duration base = Duration.ofSeconds(30);

    assertThat(ConsumerFailures.attemptSpanSeconds(3, base))
        .as("an RDS single-AZ maintenance reboot is one to three minutes; this outlasts it")
        .isEqualTo(630);
    assertThat(ConsumerFailures.attemptSpanSeconds(3, base))
        .as("it is the sum of the waits that are followed by another attempt")
        .isEqualTo(
            ConsumerFailures.backoffSeconds(1, base) + ConsumerFailures.backoffSeconds(2, base));
  }

  @Test
  @DisplayName("a receive is the last one when the redrive policy allows no other")
  void theLastReceiveIsKnown() {
    assertThat(ConsumerFailures.isLastReceive(2, 3)).isFalse();
    assertThat(ConsumerFailures.isLastReceive(3, 3)).isTrue();
    assertThat(ConsumerFailures.isLastReceive(4, 3))
        .as("a count past the policy, from a changed policy or a replay, is still the last")
        .isTrue();
  }

  @Test
  @DisplayName("the backoff never exceeds what SQS will accept")
  void theBackoffIsCappedAtTheSqsMaximum() {
    assertThat(ConsumerFailures.backoffSeconds(10, Duration.ofSeconds(30)))
        .as("SQS refuses a visibility timeout over 12 hours, and a refusal here loses the backoff")
        .isEqualTo(43_200);
  }
}
