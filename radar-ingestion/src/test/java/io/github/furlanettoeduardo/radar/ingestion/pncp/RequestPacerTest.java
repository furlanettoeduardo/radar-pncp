package io.github.furlanettoeduardo.radar.ingestion.pncp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spacing requests to PNCP, on a fake clock whose sleeps advance it. */
class RequestPacerTest {

  private static final Duration INTERVAL = Duration.ofSeconds(3);

  /** A clock in nanoseconds that only moves when someone sleeps or a test moves it. */
  private static final class FakeTime {
    long nanos;
    final List<Duration> sleeps = new ArrayList<>();
    Runnable duringNextSleep = () -> {};

    void sleep(Duration duration) {
      sleeps.add(duration);
      Runnable during = duringNextSleep;
      duringNextSleep = () -> {};
      during.run();
      nanos += duration.toNanos();
    }

    void advance(Duration duration) {
      nanos += duration.toNanos();
    }
  }

  private final FakeTime time = new FakeTime();

  private RequestPacer pacer(Duration interval) {
    return new RequestPacer(interval, () -> time.nanos, time::sleep);
  }

  @Test
  @DisplayName("the first request goes at once")
  void theFirstRequestDoesNotWait() throws InterruptedException {
    pacer(INTERVAL).awaitTurn();

    assertThat(time.sleeps).isEmpty();
  }

  @Test
  @DisplayName("back to back requests are spaced by the interval")
  void backToBackRequestsAreSpaced() throws InterruptedException {
    RequestPacer pacer = pacer(INTERVAL);

    pacer.awaitTurn();
    pacer.awaitTurn();
    pacer.awaitTurn();

    assertThat(time.sleeps).containsExactly(INTERVAL, INTERVAL);
  }

  @Test
  @DisplayName("a request arriving after the interval has passed does not wait")
  void aLateRequestDoesNotWait() throws InterruptedException {
    RequestPacer pacer = pacer(INTERVAL);

    pacer.awaitTurn();
    time.advance(Duration.ofSeconds(5));
    pacer.awaitTurn();

    assertThat(time.sleeps).isEmpty();
  }

  @Test
  @DisplayName("a request arriving part way through the interval waits only for the rest of it")
  void waitsOnlyForTheRemainder() throws InterruptedException {
    RequestPacer pacer = pacer(INTERVAL);

    pacer.awaitTurn();
    time.advance(Duration.ofSeconds(1));
    pacer.awaitTurn();

    assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2));
  }

  @Test
  @DisplayName("a hold makes the next request wait it out, then pacing resumes")
  void aHoldDelaysTheNextRequest() throws InterruptedException {
    RequestPacer pacer = pacer(INTERVAL);

    pacer.awaitTurn();
    pacer.holdFor(Duration.ofSeconds(60));
    pacer.awaitTurn();
    pacer.awaitTurn();

    assertThat(time.sleeps).containsExactly(Duration.ofSeconds(60), INTERVAL);
  }

  @Test
  @DisplayName("a hold announced while a caller is already waiting holds that caller too")
  void aHoldDuringAWaitIsHonoured() throws InterruptedException {
    RequestPacer pacer = pacer(INTERVAL);

    pacer.awaitTurn();
    // The second caller has booked the slot three seconds out and is asleep when the first
    // caller's request comes back 429.
    time.duringNextSleep = () -> pacer.holdFor(Duration.ofSeconds(60));
    pacer.awaitTurn();

    assertThat(time.sleeps).containsExactly(INTERVAL, Duration.ofSeconds(57));
  }

  @Test
  @DisplayName("a hold shorter than the next slot never brings that slot forward")
  void aShortHoldDoesNotShortenTheWait() throws InterruptedException {
    RequestPacer pacer = pacer(INTERVAL);

    pacer.awaitTurn();
    pacer.holdFor(Duration.ofSeconds(1));
    pacer.awaitTurn();

    assertThat(time.sleeps).containsExactly(INTERVAL);
  }

  @Test
  @DisplayName("with no interval nothing waits, except for a hold")
  void noIntervalMeansNoPacing() throws InterruptedException {
    RequestPacer pacer = pacer(Duration.ZERO);

    pacer.awaitTurn();
    pacer.awaitTurn();
    pacer.holdFor(Duration.ofSeconds(10));
    pacer.awaitTurn();

    assertThat(time.sleeps).containsExactly(Duration.ofSeconds(10));
  }

  @Test
  @DisplayName("a negative interval is refused")
  void refusesANegativeInterval() {
    assertThatThrownBy(() -> pacer(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
