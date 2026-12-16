package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.security.Account;
import io.github.furlanettoeduardo.radar.api.security.AccountService;
import io.github.furlanettoeduardo.radar.api.security.ApiKeyFilter;
import io.github.furlanettoeduardo.radar.api.security.OperatorToken;
import io.github.furlanettoeduardo.radar.domain.company.Cnae;
import io.github.furlanettoeduardo.radar.domain.company.Cnpj;
import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signing up, in and out, for companies and operators alike. An account says which it is, so there
 * is one place to sign in. The session is a cookie the page's scripts cannot read. See ADR 0024.
 */
@RestController
public class AuthController {

  /** The same answer whatever was wrong, so it does not say which emails have an account. */
  static final class BadCredentialsException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    BadCredentialsException(String message) {
      super(message);
    }
  }

  /** Understood, and refused whoever asks this way. */
  static final class NotAllowedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String code;

    NotAllowedException(String code, String message) {
      super(message);
      this.code = code;
    }

    String code() {
      return code;
    }
  }

  // Redacted, so no log line or exception message can carry a password.
  record Login(String email, String password) {
    @Override
    public String toString() {
      return "Login[redacted]";
    }
  }

  record SignUp(String cnpj, String primaryCnae, String state, String email, String password) {
    @Override
    public String toString() {
      return "SignUp[redacted]";
    }
  }

  record NewOperator(String token, String email, String password) {
    @Override
    public String toString() {
      return "NewOperator[redacted]";
    }
  }

  record SessionBody(String kind, String email) {
    static SessionBody of(Account account) {
      return new SessionBody(account.role().name().toLowerCase(Locale.ROOT), account.email());
    }
  }

  record Status(SessionBody session, boolean signUp, boolean operatorSetup) {}

  private final AccountService accounts;
  private final OperatorToken operator;
  private final boolean signUpEnabled;
  private final boolean secureCookie;

  public AuthController(
      AccountService accounts,
      OperatorToken operator,
      @Value("${radar.accounts.sign-up-enabled:false}") boolean signUpEnabled,
      @Value("${radar.accounts.secure-cookie:true}") boolean secureCookie) {
    this.accounts = accounts;
    this.operator = operator;
    this.signUpEnabled = signUpEnabled;
    this.secureCookie = secureCookie;
  }

  /** Who is signed in, or nobody, and what the sign in page can offer. Never a 401. */
  @GetMapping("/api/v1/auth/session")
  public Status status(HttpServletRequest request) {
    SessionBody session =
        ApiKeyFilter.sessionToken(request)
            .flatMap(accounts::session)
            .map(SessionBody::of)
            .orElse(null);
    return new Status(session, signUpEnabled, operator.isConfigured());
  }

  @PostMapping("/api/v1/auth/login")
  public ResponseEntity<SessionBody> login(HttpServletRequest request, @RequestBody Login body) {
    Account account =
        accounts
            .authenticate(body.email(), body.password(), addressOf(request))
            .orElseThrow(() -> new BadCredentialsException("wrong email or password"));
    return signedIn(HttpStatus.OK, account);
  }

  @PostMapping("/api/v1/auth/logout")
  public ResponseEntity<Void> logout(HttpServletRequest request) {
    ApiKeyFilter.sessionToken(request).ifPresent(accounts::close);
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO))
        .build();
  }

  /** A company registers itself, and is signed in at once. */
  @PostMapping("/api/v1/auth/sign-up")
  public ResponseEntity<SessionBody> signUp(HttpServletRequest request, @RequestBody SignUp body) {
    if (!signUpEnabled) {
      throw new NotAllowedException("sign_up_closed", "companies cannot register themselves here");
    }
    Company company =
        new Company(
            new CompanyId(UUID.randomUUID()),
            Cnpj.of(body.cnpj()),
            Cnae.of(body.primaryCnae()),
            CompanyController.state(body.state()));
    return signedIn(
        HttpStatus.CREATED,
        accounts.signUp(
            company, new EmailAddress(body.email()), body.password(), addressOf(request)));
  }

  /** Creates an operator, or replaces a forgotten password: whoever holds the token may do both. */
  @PostMapping("/api/v1/auth/operator")
  public ResponseEntity<SessionBody> operator(@RequestBody NewOperator body) {
    if (!operator.matches(body.token())) {
      throw new BadCredentialsException("wrong operator token");
    }
    return signedIn(
        HttpStatus.CREATED, accounts.setOperator(new EmailAddress(body.email()), body.password()));
  }

  /**
   * Gives the company that holds this key its login, replacing the one it had. By key only: a
   * borrowed browser must not be able to change who can sign in.
   */
  @PutMapping("/api/v1/company/login")
  public SessionBody companyLogin(HttpServletRequest request, @RequestBody Login body) {
    if (request.getAttribute(ApiKeyFilter.BY_KEY) == null) {
      throw new NotAllowedException("key_required", "only the company's key can set its login");
    }
    return SessionBody.of(
        accounts.setCompanyLogin(
            Caller.of(request), new EmailAddress(body.email()), body.password()));
  }

  /**
   * Where the caller is, as the proxy in front saw it: the last entry of {@code X-Forwarded-For},
   * because the ones before it are whatever the caller wrote. radar-api listens behind that proxy
   * only; reached directly, a caller could invent an address, and the limits per email still hold.
   */
  private static String addressOf(HttpServletRequest request) {
    String forwarded = request.getHeader("X-Forwarded-For");
    String last =
        forwarded == null ? "" : forwarded.substring(forwarded.lastIndexOf(',') + 1).strip();
    return last.isEmpty() || last.length() > 64 ? request.getRemoteAddr() : last;
  }

  private ResponseEntity<SessionBody> signedIn(HttpStatus status, Account account) {
    return ResponseEntity.status(status)
        .header(
            HttpHeaders.SET_COOKIE, cookie(accounts.open(account), AccountService.SESSION_LENGTH))
        .body(SessionBody.of(account));
  }

  private String cookie(String value, Duration maxAge) {
    return ResponseCookie.from(ApiKeyFilter.SESSION_COOKIE, value)
        .httpOnly(true)
        .secure(secureCookie)
        .sameSite("Strict")
        .path("/api")
        .maxAge(maxAge)
        .build()
        .toString();
  }
}
