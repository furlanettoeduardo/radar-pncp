package io.github.furlanettoeduardo.radar.domain.enrichment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What a classification is cached under: the text the model read, and the prompt it was asked with.
 *
 * <p>The hash covers the object description and nothing else, because that is all the model is
 * given. Keying on the payload hash instead would spend a model call every time PNCP touched a
 * metadata field the model never saw. See ADR 0007, which recorded this before the cache existed.
 *
 * <p>SHA-256 over UTF-8, in lower case hex, so that PostgreSQL can compute the same value with
 * {@code encode(sha256(convert_to(text, 'UTF8')), 'hex')} when it selects what still needs work.
 * Two implementations of one hash are a drift risk, and an integration test holds them together.
 *
 * <p>The prompt version is part of the key. A changed prompt asks a different question, and an
 * answer to the old one is not an answer to it.
 */
public record EnrichmentKey(String textHash, int promptVersion) {

  private static final Pattern SHA_256_HEX = Pattern.compile("[0-9a-f]{64}");

  public EnrichmentKey {
    Objects.requireNonNull(textHash, "an enrichment key must have a text hash");
    if (!SHA_256_HEX.matcher(textHash).matches()) {
      throw new IllegalArgumentException(
          "an enrichment key must be a lower case SHA-256 in hex but was " + textHash);
    }
    if (promptVersion < 1) {
      throw new IllegalArgumentException("a prompt version starts at 1 but was " + promptVersion);
    }
  }

  public static EnrichmentKey of(String text, int promptVersion) {
    Objects.requireNonNull(text, "there is no key without a text");
    if (text.isBlank()) {
      throw new IllegalArgumentException("a blank text has nothing to classify");
    }
    return new EnrichmentKey(sha256(text), promptVersion);
  }

  private static String sha256(String text) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      // Every Java platform is required to provide SHA-256.
      throw new IllegalStateException(impossible);
    }
  }
}
