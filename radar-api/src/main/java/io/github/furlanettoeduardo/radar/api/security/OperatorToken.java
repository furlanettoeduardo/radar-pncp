package io.github.furlanettoeduardo.radar.api.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * The operator's token, from {@code RADAR_ADMIN_TOKEN}. It calls the operator's endpoints directly,
 * and it creates operator accounts, so nobody has to paste it twice. Blank means there is none.
 */
public final class OperatorToken {

  /** Shorter than this is not a secret worth the name. 32 characters of base64 is 192 bits. */
  static final int MIN_LENGTH = 32;

  private final byte[] token;

  public OperatorToken(String configured) {
    String stripped = configured == null ? "" : configured.strip();
    if (!stripped.isEmpty() && stripped.length() < MIN_LENGTH) {
      throw new IllegalStateException(
          "RADAR_ADMIN_TOKEN must be at least "
              + MIN_LENGTH
              + " characters, or blank to disable the operator token");
    }
    this.token = stripped.getBytes(StandardCharsets.UTF_8);
  }

  public boolean isConfigured() {
    return token.length > 0;
  }

  /** Constant time, and never true when no token is configured. */
  public boolean matches(String presented) {
    return presented != null
        && isConfigured()
        && MessageDigest.isEqual(token, presented.strip().getBytes(StandardCharsets.UTF_8));
  }
}
