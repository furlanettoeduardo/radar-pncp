package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Guessing is stopped without handing strangers a way to lock somebody else out. */
class SignInLimitsTest {

  private final SignInLimits limits =
      new SignInLimits(Clock.fixed(Instant.parse("2026-12-15T12:00:00Z"), ZoneOffset.UTC));

  private void blocked(Runnable attempt) {
    assertThatThrownBy(attempt::run).isInstanceOf(TooManyAttemptsException.class);
  }

  @Test
  @DisplayName("five guesses at one email from one address, and that address is cut off from it")
  void fiveGuessesPerEmailAndAddress() {
    for (int i = 0; i < 5; i++) {
      limits.signIn("a@x.com.br", "10.0.0.1");
    }

    blocked(() -> limits.signIn("a@x.com.br", "10.0.0.1"));
    assertThatCode(() -> limits.signIn("a@x.com.br", "10.0.0.2"))
        .as("its owner, elsewhere, still signs in")
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("an email guessed at from many addresses is cut off for all of them")
  void manyAddressesOneEmail() {
    for (int i = 0; i < 50; i++) {
      limits.signIn("a@x.com.br", "10.0.0." + i);
    }

    blocked(() -> limits.signIn("a@x.com.br", "10.0.1.1"));
  }

  @Test
  @DisplayName("one address trying many emails is cut off, before any password is hashed")
  void oneAddressManyEmails() {
    for (int i = 0; i < 20; i++) {
      limits.signIn(i + "@x.com.br", "10.0.0.1");
    }

    blocked(() -> limits.signIn("another@x.com.br", "10.0.0.1"));
  }

  @Test
  @DisplayName("signing in forgets the guesses before it")
  void successClears() {
    for (int i = 0; i < 4; i++) {
      limits.signIn("a@x.com.br", "10.0.0.1");
    }
    limits.signedIn("a@x.com.br", "10.0.0.1");

    for (int i = 0; i < 5; i++) {
      limits.signIn("a@x.com.br", "10.0.0.1");
    }
    blocked(() -> limits.signIn("a@x.com.br", "10.0.0.1"));
  }

  @Test
  @DisplayName("one address cannot use up everybody's sign ups")
  void signUpsPerAddress() {
    for (int i = 0; i < 5; i++) {
      limits.signUp("10.0.0.1");
    }

    blocked(() -> limits.signUp("10.0.0.1"));
    assertThatCode(() -> limits.signUp("10.0.0.2")).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("and all addresses together have a ceiling")
  void signUpsForEveryone() {
    for (int i = 0; i < 30; i++) {
      limits.signUp("10.0.0." + i);
    }

    blocked(() -> limits.signUp("10.0.1.1"));
  }
}
