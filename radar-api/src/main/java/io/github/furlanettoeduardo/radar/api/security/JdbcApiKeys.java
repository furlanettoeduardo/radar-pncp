package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues company API keys and recognises them.
 *
 * <p>A key is 32 random bytes from {@link SecureRandom}, base64url, prefixed {@code rk_} so a
 * leaked one is recognisable in a log or a repository scan. It is returned once and only its
 * SHA-256 is stored: a key with 256 bits of entropy needs no salt or slow hash, because there is
 * nothing to guess. Lookup is by hash, so the comparison is the database's index lookup, not a
 * string comparison an attacker could time.
 */
public class JdbcApiKeys {

  private static final String PREFIX = "rk_";
  private static final SecureRandom RANDOM = new SecureRandom();

  private final JdbcClient jdbc;
  private final Clock clock;

  public JdbcApiKeys(JdbcClient jdbc, Clock clock) {
    this.jdbc = Objects.requireNonNull(jdbc, "API keys need a client");
    this.clock = Objects.requireNonNull(clock, "API keys need a clock");
  }

  /**
   * Issues a new key for the company and revokes every key it had. Returns the key in the clear.
   */
  @Transactional
  public String issue(CompanyId company) {
    byte[] secret = new byte[32];
    RANDOM.nextBytes(secret);
    String key = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    var now = clock.instant().atOffset(ZoneOffset.UTC);
    jdbc.sql(
            "UPDATE api_key SET revoked_at = :now WHERE company_id = :company AND revoked_at IS"
                + " NULL")
        .param("now", now)
        .param("company", company.value())
        .update();
    jdbc.sql(
            """
            INSERT INTO api_key (id, company_id, key_hash, created_at)
            VALUES (:id, :company, :hash, :now)
            """)
        .param("id", UUID.randomUUID())
        .param("company", company.value())
        .param("hash", sha256(key))
        .param("now", now)
        .update();
    return key;
  }

  /** The company a key belongs to, if it is a live key. */
  public Optional<CompanyId> companyFor(String key) {
    if (key == null || !key.startsWith(PREFIX)) {
      return Optional.empty();
    }
    return jdbc.sql("SELECT company_id FROM api_key WHERE key_hash = :hash AND revoked_at IS NULL")
        .param("hash", sha256(key))
        .query((row, rowNumber) -> new CompanyId(row.getObject("company_id", UUID.class)))
        .optional();
  }

  static String sha256(String key) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
