package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Guessing a password is stopped by how often one may guess. */
class AttemptLimiterTest {

  private static final Duration WINDOW = Duration.ofMinutes(15);

  private final MovingClock clock = new MovingClock();
  private final AttemptLimiter limiter = new AttemptLimiter(3, WINDOW, 2, clock);

  private void spend(String key, int attempts) {
    for (int i = 0; i < attempts; i++) {
      assertThat(limiter.tryAttempt(key)).isEmpty();
    }
  }

  @Test
  @DisplayName("past the limit the answer is how long to wait, until the window ends")
  void blocksUntilTheWindowEnds() {
    spend("a", 3);
    clock.advance(Duration.ofMinutes(5));

    assertThat(limiter.tryAttempt("a")).contains(Duration.ofMinutes(10));
    clock.advance(Duration.ofMinutes(10));
    assertThat(limiter.tryAttempt("a")).isEmpty();
  }

  @Test
  @DisplayName("one key's attempts are not another's")
  void keysAreIndependent() {
    spend("a", 3);

    assertThat(limiter.tryAttempt("b")).isEmpty();
  }

  @Test
  @DisplayName("a success forgets the attempts before it")
  void successClears() {
    spend("a", 2);
    limiter.clear("a");
    spend("a", 3);

    assertThat(limiter.tryAttempt("a")).isPresent();
  }

  @Test
  @DisplayName("the memory is bounded: the oldest key makes room")
  void isBounded() {
    spend("a", 3);
    spend("b", 1);
    spend("c", 1);

    assertThat(limiter.size()).isEqualTo(2);
  }

  private static final class MovingClock extends Clock {
    private Instant now = Instant.parse("2026-12-15T12:00:00Z");

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
