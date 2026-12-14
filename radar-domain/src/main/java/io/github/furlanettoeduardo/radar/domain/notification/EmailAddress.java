package io.github.furlanettoeduardo.radar.domain.notification;

import java.util.Objects;

/**
 * Where a company wants its notices sent.
 *
 * <p>Checked for shape only: one {@code @}, something on each side, a dot in the domain, no blanks
 * or control characters, none of the characters that delimit addresses in a mail header ({@code ,;
 * <>"()[]\}), and no longer than SMTP allows (RFC 5321: 64 for the local part, 254 in all). Whether
 * the mailbox exists is the mail server's to say, and a stricter rule here would only refuse
 * addresses that work. Refusing control characters and delimiters also means an address can never
 * add a header, or a second recipient, to the message it goes into. V9's CHECK says the same.
 */
public record EmailAddress(String value) {

  private static final int MAX_LENGTH = 254;
  private static final int MAX_LOCAL_LENGTH = 64;
  private static final String DELIMITERS = ",;<>\"()[]\\";

  public EmailAddress {
    Objects.requireNonNull(value, "an email address must have a value");
    value = value.strip();
    if (value.length() > MAX_LENGTH) {
      throw invalid("is longer than " + MAX_LENGTH + " characters");
    }
    if (value
        .chars()
        .anyMatch(
            c ->
                Character.isWhitespace(c)
                    || Character.isSpaceChar(c)
                    || Character.isISOControl(c)
                    || DELIMITERS.indexOf(c) >= 0)) {
      throw invalid("contains a blank, a control character or one of " + DELIMITERS);
    }
    int at = value.indexOf('@');
    if (at <= 0 || at != value.lastIndexOf('@') || at == value.length() - 1) {
      throw invalid("needs exactly one @ with something on each side");
    }
    if (at > MAX_LOCAL_LENGTH) {
      throw invalid("has a local part longer than " + MAX_LOCAL_LENGTH + " characters");
    }
    String domain = value.substring(at + 1);
    if (!domain.contains(".")
        || domain.startsWith(".")
        || domain.endsWith(".")
        || domain.contains("..")) {
      throw invalid("needs a domain such as empresa.com.br");
    }
  }

  private static IllegalArgumentException invalid(String why) {
    return new IllegalArgumentException("an email address " + why);
  }
}
