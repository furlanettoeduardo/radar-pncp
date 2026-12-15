package io.github.furlanettoeduardo.radar.api.security;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Hashes passwords with PBKDF2-HMAC-SHA512, which the JDK already has, at OWASP's cost of 210,000
 * iterations with a random salt. bcrypt or Argon2 would be a new dependency; see ADR 0024, also for
 * why not SHA-256, which is as strong at its own cost and twice as slow under this image's flags.
 *
 * <p>The cost is meant to hurt whoever guesses, and it also costs this service more than a second
 * of CPU. At most two hashes run at once, so a flood of sign-ins queues and is turned away instead
 * of starving everything else on two small CPUs.
 */
public final class PasswordHasher {

  static final int MIN_LENGTH = 8;
  static final int MAX_LENGTH = 128;

  private static final int STANDARD_ITERATIONS = 210_000;
  private static final int SALT_BYTES = 16;
  private static final int HASH_BITS = 256;
  private static final String PREFIX = "pbkdf2-sha512";
  private static final Duration PATIENCE = Duration.ofSeconds(5);
  private static final SecureRandom RANDOM = new SecureRandom();

  private final int iterations;
  private final Semaphore turns = new Semaphore(2, true);

  PasswordHasher(int iterations) {
    this.iterations = iterations;
  }

  public static PasswordHasher standard() {
    return new PasswordHasher(STANDARD_ITERATIONS);
  }

  public String hash(String password) {
    if (password == null || password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
      throw new IllegalArgumentException(
          "a password must have between " + MIN_LENGTH + " and " + MAX_LENGTH + " characters");
    }
    byte[] salt = new byte[SALT_BYTES];
    RANDOM.nextBytes(salt);
    return encode(iterations, salt, derive(password, salt, iterations));
  }

  public boolean matches(String password, String stored) {
    if (password == null || password.isEmpty() || password.length() > MAX_LENGTH) {
      return false;
    }
    String[] parts = stored.split("\\$");
    if (parts.length != 4 || !parts[0].equals(PREFIX)) {
      throw new IllegalStateException("a stored password hash has an unknown format");
    }
    byte[] salt = Base64.getDecoder().decode(parts[2]);
    byte[] expected = Base64.getDecoder().decode(parts[3]);
    return MessageDigest.isEqual(expected, derive(password, salt, Integer.parseInt(parts[1])));
  }

  /**
   * A hash no password matches, at this cost: checking it for an unknown email takes as long as
   * checking a real one, so the time an answer takes does not say which emails have an account.
   */
  String unmatchable() {
    return encode(iterations, new byte[SALT_BYTES], new byte[HASH_BITS / 8]);
  }

  private static String encode(int iterations, byte[] salt, byte[] hash) {
    Base64.Encoder base64 = Base64.getEncoder();
    return String.join(
        "$",
        PREFIX,
        Integer.toString(iterations),
        base64.encodeToString(salt),
        base64.encodeToString(hash));
  }

  private byte[] derive(String password, byte[] salt, int cost) {
    takeTurn();
    PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, cost, HASH_BITS);
    try {
      return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).getEncoded();
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException("every JDK has PBKDF2WithHmacSHA512", impossible);
    } finally {
      spec.clearPassword();
      turns.release();
    }
  }

  private void takeTurn() {
    try {
      if (!turns.tryAcquire(PATIENCE.toMillis(), TimeUnit.MILLISECONDS)) {
        throw new TooManyAttemptsException(PATIENCE);
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new TooManyAttemptsException(PATIENCE);
    }
  }
}
