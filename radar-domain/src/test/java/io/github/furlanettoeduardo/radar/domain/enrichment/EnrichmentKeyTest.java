package io.github.furlanettoeduardo.radar.domain.enrichment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cache key for a classification.
 *
 * <p>Taken over the text the model reads and nothing else, so that PNCP touching a metadata field
 * does not spend a model call on a text that has not changed. See ADR 0007. The prompt version is
 * part of the key because a changed prompt is a changed question, and an answer to the old one is
 * not an answer to the new one.
 */
class EnrichmentKeyTest {

  @Test
  @DisplayName("the hash is SHA-256 over the UTF-8 text, in lower case hex")
  void theHashIsSha256OverTheUtf8Text() {
    // The FIPS 180-2 test vector, so the hash is pinned to a standard rather than to itself.
    assertThat(EnrichmentKey.of("abc", 1).textHash())
        .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  }

  @Test
  @DisplayName("accented text is hashed as UTF-8, which is what PostgreSQL hashes too")
  void accentedTextIsHashedAsUtf8() {
    // Computed with sha256sum over the UTF-8 bytes. Latin-1 would give a20394af...
    assertThat(EnrichmentKey.of("Aquisição", 1).textHash())
        .isEqualTo("351abf77140d403c0dd0482952e269cb18d5d7423629b8f86790ac49a315ec40");
  }

  @Test
  @DisplayName("the same text under the same prompt is the same key")
  void theSameTextIsTheSameKey() {
    assertThat(EnrichmentKey.of("Aquisicao de brinquedos", 1))
        .isEqualTo(EnrichmentKey.of("Aquisicao de brinquedos", 1));
  }

  @Test
  @DisplayName("a changed prompt is a different key, so an old answer is not reused")
  void aChangedPromptIsADifferentKey() {
    assertThat(EnrichmentKey.of("Aquisicao de brinquedos", 2))
        .isNotEqualTo(EnrichmentKey.of("Aquisicao de brinquedos", 1));
  }

  @Test
  @DisplayName("there is no key for a blank text, because there is nothing to classify")
  void aBlankTextHasNoKey() {
    assertThatThrownBy(() -> EnrichmentKey.of("  ", 1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("a prompt version starts at one")
  void aPromptVersionStartsAtOne() {
    assertThatThrownBy(() -> EnrichmentKey.of("text", 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("a key read back from storage must still look like a SHA-256")
  void aStoredHashMustLookLikeASha256() {
    assertThatThrownBy(() -> new EnrichmentKey("not-a-hash", 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new EnrichmentKey(
                    "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD", 1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
