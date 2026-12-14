package io.github.furlanettoeduardo.radar.api.notification;

import static io.github.furlanettoeduardo.radar.api.notification.Digests.candidate;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.notification.DeliveryOutcome;
import io.github.furlanettoeduardo.radar.domain.notification.Digest;
import io.github.furlanettoeduardo.radar.domain.notification.DigestCandidate;
import io.github.furlanettoeduardo.radar.domain.notification.DigestPolicy;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionOperations;

/** One notification run: a digest per company with something new, and only delivered ones kept. */
class NotificationJobTest {

  private static final Instant NOW = Instant.parse("2026-12-14T11:10:00Z");
  private static final Instant SOON = NOW.plus(Duration.ofDays(3));

  private final FakePending pending = new FakePending();
  private final FakeSender sender = new FakeSender();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private NotificationJob job() {
    return new NotificationJob(
        pending,
        sender,
        DigestPolicy.standard(),
        TransactionOperations.withoutTransaction(),
        Clock.fixed(NOW, ZoneOffset.UTC),
        meters);
  }

  @Test
  @DisplayName("each company with something new gets one digest, and its matches are recorded")
  void oneDigestPerCompany() {
    CompanyId a =
        pending.company("a@empresa.com.br", candidate(1, 80, SOON), candidate(2, 70, SOON));
    CompanyId b = pending.company("b@empresa.com.br", candidate(3, 60, SOON));

    NotificationReport report = job().run();

    assertThat(sender.sent).extracting(Digest::company).containsExactly(a, b);
    assertThat(pending.recorded.get(a)).hasSize(2);
    assertThat(pending.recorded.get(b)).hasSize(1);
    assertThat(report.sent()).isEqualTo(2);
    assertThat(report.notices()).isEqualTo(3);
    assertThat(report.stopped()).isEmpty();
    assertThat(meters.counter("radar.notifications.digests", "outcome", "delivered").count())
        .isEqualTo(2);
  }

  @Test
  @DisplayName("a company whose new matches have all closed gets nothing and nothing is recorded")
  void nothingOpenNothingSent() {
    pending.company("a@empresa.com.br", candidate(1, 80, NOW));

    NotificationReport report = job().run();

    assertThat(sender.sent).isEmpty();
    assertThat(pending.recorded).isEmpty();
    assertThat(report.sent()).isZero();
  }

  @Test
  @DisplayName("a rejected digest is not recorded, and the next company is still tried")
  void aRejectionSkipsOneCompany() {
    CompanyId a = pending.company("a@empresa.com.br", candidate(1, 80, SOON));
    CompanyId b = pending.company("b@empresa.com.br", candidate(2, 80, SOON));
    sender.outcomes.add(new DeliveryOutcome.Rejected("550 mailbox unavailable"));

    NotificationReport report = job().run();

    assertThat(sender.sent).extracting(Digest::company).containsExactly(a, b);
    assertThat(pending.recorded).containsOnlyKeys(b);
    assertThat(report.rejected()).isEqualTo(1);
    assertThat(report.sent()).isEqualTo(1);
  }

  @Test
  @DisplayName("an unreachable mail server stops the run, since every other digest would fail too")
  void anOutageStopsTheRun() {
    pending.company("a@empresa.com.br", candidate(1, 80, SOON));
    pending.company("b@empresa.com.br", candidate(2, 80, SOON));
    sender.outcomes.add(new DeliveryOutcome.Unavailable("connection refused"));

    NotificationReport report = job().run();

    assertThat(sender.sent).hasSize(1);
    assertThat(pending.recorded).isEmpty();
    assertThat(report.stopped()).contains("mail server unavailable: connection refused");
  }

  @Test
  @DisplayName("a digest that blows up is counted as refused, and the next company is still tried")
  void aBrokenDigestSkipsOneCompany() {
    pending.company("a@empresa.com.br", candidate(1, 80, SOON));
    CompanyId b = pending.company("b@empresa.com.br", candidate(2, 80, SOON));
    sender.throwOnce = true;

    NotificationReport report = job().run();

    assertThat(pending.recorded).containsOnlyKeys(b);
    assertThat(report.rejected()).isEqualTo(1);
    assertThat(report.sent()).isEqualTo(1);
  }

  @Test
  @DisplayName("when nothing can be read the run says so and sends nothing")
  void readingFails() {
    pending.failing = true;

    NotificationReport report = job().run();

    assertThat(sender.sent).isEmpty();
    assertThat(report.stopped()).contains("reading failed");
  }

  @Test
  @DisplayName("a delivered digest that cannot be recorded is counted, and the run goes on")
  void recordingFails() {
    pending.company("a@empresa.com.br", candidate(1, 80, SOON));
    CompanyId b = pending.company("b@empresa.com.br", candidate(2, 80, SOON));
    pending.failRecordingOnce = true;

    NotificationReport report = job().run();

    assertThat(sender.sent).hasSize(2);
    assertThat(pending.recorded).containsOnlyKeys(b);
    assertThat(report.unrecorded()).isEqualTo(1);
  }

  private static final class FakePending implements PendingNotifications {
    private final List<Recipient> recipients = new ArrayList<>();
    private final Map<CompanyId, Set<MatchId>> recorded = new HashMap<>();
    private boolean failing;
    private boolean failRecordingOnce;

    CompanyId company(String address, DigestCandidate... candidates) {
      CompanyId id = new CompanyId(UUID.randomUUID());
      recipients.add(new Recipient(id, new EmailAddress(address), List.of(candidates)));
      return id;
    }

    @Override
    public List<Recipient> pending(Instant now) {
      if (failing) {
        throw new DataAccessResourceFailureException("down");
      }
      return recipients;
    }

    @Override
    public void recordSent(CompanyId company, Set<MatchId> matches, Instant at) {
      if (failRecordingOnce) {
        failRecordingOnce = false;
        throw new DataAccessResourceFailureException("down");
      }
      recorded.put(company, Set.copyOf(matches));
    }
  }

  private static final class FakeSender
      implements io.github.furlanettoeduardo.radar.domain.port.DigestSender {
    private final List<Digest> sent = new ArrayList<>();
    private final Deque<DeliveryOutcome> outcomes = new ArrayDeque<>();
    private boolean throwOnce;

    @Override
    public DeliveryOutcome send(Digest digest) {
      sent.add(digest);
      if (throwOnce) {
        throwOnce = false;
        throw new IllegalStateException("broken");
      }
      return outcomes.isEmpty() ? new DeliveryOutcome.Delivered() : outcomes.poll();
    }
  }
}
