package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.github.furlanettoeduardo.radar.domain.port.CompanyRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Signing up, signing in and staying signed in. See ADR 0024.
 *
 * <p>Passwords are always hashed outside the transaction: a hash takes more than a second, and
 * there are five database connections.
 */
public class AccountService {

  /** How long a browser stays signed in. Fixed from sign in, not extended by use. */
  public static final Duration SESSION_LENGTH = Duration.ofDays(30);

  private static final SecureRandom RANDOM = new SecureRandom();

  private final JdbcAccounts accounts;
  private final CompanyRepository companies;
  private final PasswordHasher passwords;
  private final TransactionOperations transactions;
  private final Clock clock;
  private final SignInLimits limits;

  AccountService(
      JdbcAccounts accounts,
      CompanyRepository companies,
      PasswordHasher passwords,
      TransactionOperations transactions,
      Clock clock) {
    this.accounts = Objects.requireNonNull(accounts, "the service needs the accounts");
    this.companies = Objects.requireNonNull(companies, "the service needs the companies");
    this.passwords = Objects.requireNonNull(passwords, "the service needs a hasher");
    this.transactions = Objects.requireNonNull(transactions, "the service needs transactions");
    this.clock = Objects.requireNonNull(clock, "the service needs a clock");
    this.limits = new SignInLimits(clock);
  }

  /** Registers the company with its first account, both or neither. */
  public Account signUp(Company company, EmailAddress email, String password, String address) {
    limits.signUp(address);
    Account account =
        new Account(
            UUID.randomUUID(),
            normalised(email.value()),
            Account.Role.COMPANY,
            Optional.of(company.id()));
    String hash = passwords.hash(password);
    transactions.executeWithoutResult(
        status -> {
          try {
            companies.save(company);
          } catch (DuplicateKeyException taken) {
            throw AccountConflictException.cnpjTaken();
          }
          try {
            accounts.insert(account, hash, clock.instant());
          } catch (DuplicateKeyException taken) {
            throw AccountConflictException.emailTaken();
          }
        });
    return account;
  }

  /**
   * The account the credentials belong to. Empty for a wrong password and for an unknown email
   * alike, after the same work.
   *
   * @param address where the attempt comes from, for the limits
   */
  public Optional<Account> authenticate(String email, String password, String address) {
    String key = email == null ? "" : normalised(email);
    if (key.isEmpty() || key.length() > 254 || password == null || password.isEmpty()) {
      return Optional.empty();
    }
    limits.signIn(key, address);
    Optional<JdbcAccounts.Credentials> found = accounts.findByEmail(key);
    String stored =
        found.map(JdbcAccounts.Credentials::passwordHash).orElseGet(passwords::unmatchable);
    if (!passwords.matches(password, stored) || found.isEmpty()) {
      return Optional.empty();
    }
    limits.signedIn(key, address);
    return found.map(JdbcAccounts.Credentials::account);
  }

  /** Creates an operator, or gives an existing one a new password. The caller checked the token. */
  public Account setOperator(EmailAddress email, String password) {
    return set(email, password, Account.Role.OPERATOR, Optional.empty());
  }

  /**
   * Gives a company its login, replacing the one it had: a key that leaked may have been used to
   * create one, and whoever holds the key now decides who signs in. The caller checked the key.
   */
  public Account setCompanyLogin(CompanyId company, EmailAddress email, String password) {
    return set(email, password, Account.Role.COMPANY, Optional.of(company));
  }

  private Account set(
      EmailAddress email, String password, Account.Role role, Optional<CompanyId> company) {
    Account wanted = new Account(UUID.randomUUID(), normalised(email.value()), role, company);
    String hash = passwords.hash(password);
    return transactions.execute(
        status -> {
          company.ifPresent(id -> accounts.deleteOthersOf(id, wanted.email()));
          Account account =
              accounts
                  .upsert(wanted, hash, clock.instant())
                  .orElseThrow(AccountConflictException::emailTaken);
          // A new password ends whatever the old one opened.
          accounts.closeSessionsOf(account.id());
          return account;
        });
  }

  /** Opens a session and returns its token in the clear, for the cookie. Only its hash is kept. */
  public String open(Account account) {
    byte[] secret = new byte[32];
    RANDOM.nextBytes(secret);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    Instant now = clock.instant();
    accounts.forgetExpiredSessions(now);
    accounts.openSession(account.id(), JdbcApiKeys.sha256(token), now, now.plus(SESSION_LENGTH));
    return token;
  }

  /** Who a session token belongs to, while it lasts. */
  public Optional<Account> session(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    return accounts.findBySession(JdbcApiKeys.sha256(token), clock.instant());
  }

  public void close(String token) {
    accounts.closeSession(JdbcApiKeys.sha256(token));
  }

  private static String normalised(String email) {
    return email.strip().toLowerCase(Locale.ROOT);
  }
}
