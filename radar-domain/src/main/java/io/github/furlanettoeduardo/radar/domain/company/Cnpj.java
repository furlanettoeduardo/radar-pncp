package io.github.furlanettoeduardo.radar.domain.company;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A Brazilian company registration number, held as its fourteen characters.
 *
 * <p>Since July 2026 (IN RFB 2.229/2024) a new CNPJ may be alphanumeric: twelve letters or digits
 * followed by two numeric check digits. Numbers issued before keep their all-digit form, which is a
 * special case of the same shape. The component keeps its historical name, {@code digits}, because
 * renaming it would ripple through every caller for no change in meaning.
 *
 * <p>Formatting is stripped on construction — dots, the slash, the hyphen and whitespace, nothing
 * else — and letters are upper-cased, so a CNPJ typed with punctuation equals the same CNPJ typed
 * bare. Anything else is refused rather than stripped: quietly discarding characters is how {@code
 * "abc 44935278000126 xyz"} used to construct.
 *
 * <p>Only the shape is checked. Verifying the check digits is a separate concern, and rejecting a
 * registration the government actually issued would be a worse failure than accepting a malformed
 * one.
 */
public record Cnpj(String digits) {

  private static final Pattern FORMATTING = Pattern.compile("[.\\-/\\s]");
  private static final Pattern SHAPE = Pattern.compile("[0-9A-Z]{12}[0-9]{2}");

  public Cnpj {
    Objects.requireNonNull(digits, "a CNPJ must have a value");
    digits = FORMATTING.matcher(digits).replaceAll("").toUpperCase(Locale.ROOT);
    if (!SHAPE.matcher(digits).matches()) {
      throw new IllegalArgumentException(
          "a CNPJ is twelve letters or digits followed by two check digits, but was '%s'"
              .formatted(digits));
    }
  }

  public static Cnpj of(String raw) {
    return new Cnpj(raw);
  }
}
