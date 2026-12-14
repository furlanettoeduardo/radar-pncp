package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.api.notification.PendingNotifications.Recipient;
import io.github.furlanettoeduardo.radar.domain.notification.DeliveryOutcome;
import io.github.furlanettoeduardo.radar.domain.notification.Digest;
import io.github.furlanettoeduardo.radar.domain.notification.DigestPolicy;
import io.github.furlanettoeduardo.radar.domain.port.DigestSender;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * One notification run: a digest for every company that has open matches it was not told about.
 *
 * <p>Send first, then record. A digest recorded and then lost would hide its matches for good; a
 * digest sent and then not recorded is repeated on the next run, which is the cheaper mistake. So
 * only a delivered digest is recorded, a refused one is left for the next run, and a mail server
 * that cannot be used stops the run, because every remaining digest would meet the same wall.
 */
public final class NotificationJob {

  private static final Logger LOG = LoggerFactory.getLogger(NotificationJob.class);

  private final PendingNotifications pending;
  private final DigestSender sender;
  private final DigestPolicy policy;
  private final TransactionOperations transactions;
  private final Clock clock;
  private final Counter delivered;
  private final Counter rejected;
  private final Counter unavailable;

  public NotificationJob(
      PendingNotifications pending,
      DigestSender sender,
      DigestPolicy policy,
      TransactionOperations transactions,
      Clock clock,
      MeterRegistry meters) {
    this.pending = Objects.requireNonNull(pending, "a job needs to know what is pending");
    this.sender = Objects.requireNonNull(sender, "a job needs a way to send");
    this.policy = Objects.requireNonNull(policy, "a job needs to know what a digest says");
    this.transactions = Objects.requireNonNull(transactions, "a job needs transactions");
    this.clock = Objects.requireNonNull(clock, "a job needs a clock");
    Objects.requireNonNull(meters, "a job needs somewhere to count");
    this.delivered = digests(meters, "delivered");
    this.rejected = digests(meters, "rejected");
    this.unavailable = digests(meters, "unavailable");
  }

  private static Counter digests(MeterRegistry meters, String outcome) {
    return Counter.builder("radar.notifications.digests")
        .description("Digests a notification run tried to send, by outcome")
        .tag("outcome", outcome)
        .register(meters);
  }

  public NotificationReport run() {
    Instant now = clock.instant();
    List<Recipient> recipients;
    try {
      recipients = pending.pending(now);
    } catch (DataAccessException failure) {
      LOG.error("notifications could not read what is pending: {}", failure.toString());
      return new NotificationReport(0, 0, 0, 0, 0, Optional.of("reading failed"));
    }

    int sent = 0;
    int notices = 0;
    int refused = 0;
    int unrecorded = 0;
    for (Recipient recipient : recipients) {
      Optional<Digest> composed =
          policy.compose(recipient.company(), recipient.address(), recipient.candidates(), now);
      if (composed.isEmpty()) {
        continue;
      }
      Digest digest = composed.get();
      DeliveryOutcome outcome;
      try {
        outcome = sender.send(digest);
      } catch (RuntimeException broken) {
        // The port promises outcomes, not exceptions; a sender that breaks it fails this digest,
        // not the run.
        outcome = new DeliveryOutcome.Rejected("sender failed: " + broken);
      }
      switch (outcome) {
        case DeliveryOutcome.Delivered ignored -> {
          delivered.increment();
          sent++;
          notices += digest.entries().size() + digest.omitted();
          if (!record(digest, now)) {
            unrecorded++;
          }
        }
        case DeliveryOutcome.Rejected rejection -> {
          rejected.increment();
          refused++;
          LOG.warn(
              "digest for company {} was refused: {}",
              digest.company().value(),
              rejection.reason());
        }
        case DeliveryOutcome.Unavailable outage -> {
          unavailable.increment();
          LOG.error("notifications stopped, mail server unavailable: {}", outage.reason());
          return new NotificationReport(
              recipients.size(),
              sent,
              notices,
              refused,
              unrecorded,
              Optional.of("mail server unavailable: " + outage.reason()));
        }
      }
    }
    return new NotificationReport(
        recipients.size(), sent, notices, refused, unrecorded, Optional.empty());
  }

  private boolean record(Digest digest, Instant now) {
    try {
      transactions.executeWithoutResult(
          status -> pending.recordSent(digest.company(), digest.covered(), now));
      return true;
    } catch (RuntimeException failure) {
      // Delivered but not remembered: the next run sends these matches again. A repeat is the
      // cheaper mistake, so the run goes on.
      LOG.error(
          "digest for company {} was delivered but not recorded, it may be repeated: {}",
          digest.company().value(),
          failure.toString());
      return false;
    }
  }
}
