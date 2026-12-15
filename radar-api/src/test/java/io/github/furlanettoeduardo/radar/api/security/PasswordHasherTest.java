package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Passwords are guessable, unlike keys, so they get a salt and a slow hash. */
class PasswordHasherTest {

  // The real cost is for real passwords; these tests are about the shape.
  private final PasswordHasher hasher = new PasswordHasher(1_000);

  @Test
  @DisplayName("the right password matches and any other does not")
  void matchesOnlyTheRightPassword() {
    String hash = hasher.hash("uma senha boa");

    assertThat(hasher.matches("uma senha boa", hash)).isTrue();
    assertThat(hasher.matches("uma senha bob", hash)).isFalse();
    assertThat(hasher.matches("", hash)).isFalse();
  }

  @Test
  @DisplayName("the same password hashes differently each time, and never contains itself")
  void isSalted() {
    String first = hasher.hash("uma senha boa");

    assertThat(hasher.hash("uma senha boa")).isNotEqualTo(first);
    assertThat(first).startsWith("pbkdf2-sha512$1000$").doesNotContain("senha");
  }

  @Test
  @DisplayName("a hash made at another cost still matches, so the cost can be raised later")
  void readsTheCostFromTheHash() {
    String old = new PasswordHasher(500).hash("uma senha boa");

    assertThat(hasher.matches("uma senha boa", old)).isTrue();
  }

  @Test
  @DisplayName("the standard cost is OWASP's for PBKDF2 with SHA-512")
  void standardCost() {
    assertThat(PasswordHasher.standard().hash("uma senha boa")).startsWith("pbkdf2-sha512$210000$");
  }

  @Test
  @DisplayName("a password too short to resist guessing, or absurdly long, is refused")
  void boundsTheLength() {
    assertThatThrownBy(() -> hasher.hash("1234567"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("8");
    assertThatThrownBy(() -> hasher.hash("x".repeat(129)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> hasher.hash(null)).isInstanceOf(IllegalArgumentException.class);
    assertThat(hasher.matches("x".repeat(5000), hasher.hash("uma senha boa"))).isFalse();
  }
}
