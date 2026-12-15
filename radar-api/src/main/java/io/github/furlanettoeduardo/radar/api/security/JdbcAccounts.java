package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Accounts and their sessions in PostgreSQL. Holds hashes only, of passwords and tokens alike. */
final class JdbcAccounts {

  record Credentials(Account account, String passwordHash) {}

  private final JdbcClient jdbc;

  JdbcAccounts(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "accounts need a client");
  }

  /** Creates the account. A duplicate email is a {@code DuplicateKeyException}. */
  void insert(Account account, String passwordHash, Instant now) {
    jdbc.sql(
            """
            INSERT INTO account (id, email, password_hash, role, company_id, created_at)
            VALUES (:id, :email, :hash, :role, :company, :now)
            """)
        .param("id", account.id())
        .param("email", account.email())
        .param("hash", passwordHash)
        .param("role", account.role().name())
        .param("company", account.company().map(CompanyId::value).orElse(null))
        .param("now", now.atOffset(ZoneOffset.UTC))
        .update();
  }

  /**
   * Creates the account, or replaces its password when it already exists with the same role and
   * company. Empty when the email belongs to somebody else, and then nothing changed.
   */
  Optional<Account> upsert(Account account, String passwordHash, Instant now) {
    return jdbc.sql(
            """
            INSERT INTO account (id, email, password_hash, role, company_id, created_at)
            VALUES (:id, :email, :hash, :role, :company, :now)
            ON CONFLICT (email) DO UPDATE SET password_hash = EXCLUDED.password_hash
              WHERE account.role = EXCLUDED.role
                AND account.company_id IS NOT DISTINCT FROM EXCLUDED.company_id
            RETURNING id, email, role, company_id
            """)
        .param("id", account.id())
        .param("email", account.email())
        .param("hash", passwordHash)
        .param("role", account.role().name())
        .param("company", account.company().map(CompanyId::value).orElse(null))
        .param("now", now.atOffset(ZoneOffset.UTC))
        .query(JdbcAccounts::toAccount)
        .optional();
  }

  /** Deletes the company's accounts but the one with this email, and their sessions with them. */
  void deleteOthersOf(CompanyId company, String email) {
    jdbc.sql("DELETE FROM account WHERE company_id = :company AND email <> :email")
        .param("company", company.value())
        .param("email", email)
        .update();
  }

  Optional<Credentials> findByEmail(String email) {
    return jdbc.sql(
            "SELECT id, email, role, company_id, password_hash FROM account WHERE email = :email")
        .param("email", email)
        .query((row, n) -> new Credentials(toAccount(row, n), row.getString("password_hash")))
        .optional();
  }

  void openSession(UUID account, String tokenHash, Instant now, Instant expiresAt) {
    jdbc.sql(
            """
            INSERT INTO account_session (token_hash, account_id, created_at, expires_at)
            VALUES (:hash, :account, :now, :expires)
            """)
        .param("hash", tokenHash)
        .param("account", account)
        .param("now", now.atOffset(ZoneOffset.UTC))
        .param("expires", expiresAt.atOffset(ZoneOffset.UTC))
        .update();
  }

  Optional<Account> findBySession(String tokenHash, Instant now) {
    return jdbc.sql(
            """
            SELECT a.id, a.email, a.role, a.company_id
            FROM account_session s JOIN account a ON a.id = s.account_id
            WHERE s.token_hash = :hash AND s.expires_at > :now
            """)
        .param("hash", tokenHash)
        .param("now", now.atOffset(ZoneOffset.UTC))
        .query(JdbcAccounts::toAccount)
        .optional();
  }

  void closeSession(String tokenHash) {
    jdbc.sql("DELETE FROM account_session WHERE token_hash = :hash")
        .param("hash", tokenHash)
        .update();
  }

  void closeSessionsOf(UUID account) {
    jdbc.sql("DELETE FROM account_session WHERE account_id = :account")
        .param("account", account)
        .update();
  }

  void forgetExpiredSessions(Instant now) {
    jdbc.sql("DELETE FROM account_session WHERE expires_at <= :now")
        .param("now", now.atOffset(ZoneOffset.UTC))
        .update();
  }

  private static Account toAccount(ResultSet row, int rowNumber) throws SQLException {
    return new Account(
        row.getObject("id", UUID.class),
        row.getString("email"),
        Account.Role.valueOf(row.getString("role")),
        Optional.ofNullable(row.getObject("company_id", UUID.class)).map(CompanyId::new));
  }
}
