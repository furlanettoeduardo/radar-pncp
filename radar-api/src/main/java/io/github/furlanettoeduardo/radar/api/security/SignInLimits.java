package io.github.furlanettoeduardo.radar.api.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * How often strangers may try to sign in or sign up. Checked before a password is hashed, because
 * the hash is the expensive part.
 *
 * <p>Guesses at an email are counted per address they come from, so a stranger who runs out of them
 * has locked out himself and not the email's owner. A second, higher count per email covers guesses
 * spread over many addresses, and there the owner does wait with everybody else.
 */
final class SignInLimits {

  private static final Duration GUESS_WINDOW = Duration.ofMinutes(15);
  private static final Duration SIGN_UP_WINDOW = Duration.ofHours(1);
  private static final int REMEMBERED = 10_000;
  private static final String EVERYONE = "everyone";

  private final AttemptLimiter perAddress;
  private final AttemptLimiter perEmailAndAddress;
  private final AttemptLimiter perEmail;
  private final AttemptLimiter signUpsPerAddress;
  private final AttemptLimiter signUps;

  SignInLimits(Clock clock) {
    this.perAddress = new AttemptLimiter(20, Duration.ofMinutes(1), REMEMBERED, clock);
    this.perEmailAndAddress = new AttemptLimiter(5, GUESS_WINDOW, REMEMBERED, clock);
    this.perEmail = new AttemptLimiter(50, GUESS_WINDOW, REMEMBERED, clock);
    this.signUpsPerAddress = new AttemptLimiter(5, SIGN_UP_WINDOW, REMEMBERED, clock);
    this.signUps = new AttemptLimiter(30, SIGN_UP_WINDOW, 1, clock);
  }

  /** Counts a sign in, or throws {@link TooManyAttemptsException}. Narrowest limit first. */
  void signIn(String email, String address) {
    check(perAddress.tryAttempt(address));
    check(perEmailAndAddress.tryAttempt(pair(email, address)));
    check(perEmail.tryAttempt(email));
  }

  /** The password was right, so the guesses before it were typos. */
  void signedIn(String email, String address) {
    perEmailAndAddress.clear(pair(email, address));
    perEmail.clear(email);
  }

  /** Counts a sign up, or throws {@link TooManyAttemptsException}. */
  void signUp(String address) {
    check(signUpsPerAddress.tryAttempt(address));
    check(signUps.tryAttempt(EVERYONE));
  }

  private static String pair(String email, String address) {
    return email + " " + address;
  }

  private static void check(Optional<Duration> wait) {
    if (wait.isPresent()) {
      throw new TooManyAttemptsException(wait.get());
    }
  }
}
