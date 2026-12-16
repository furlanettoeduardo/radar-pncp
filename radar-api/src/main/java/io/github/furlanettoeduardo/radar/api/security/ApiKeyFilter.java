package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Who is calling, for every request under {@code /api/}.
 *
 * <p>Two kinds of caller, each with two ways to say who they are. The operator may use the
 * endpoints under {@code /api/v1/admin/} and nothing else; a company may use everything else, to
 * its own data only, and the controllers check ownership. A program presents a bearer token: the
 * operator's, or the company's key. A browser presents the session cookie it got by signing in with
 * an email and a password (ADR 0024). Anything without valid credentials is a 401 problem, the same
 * for missing, wrong, revoked and expired ones, so a response says nothing about which exist.
 *
 * <p>A browser sends its cookie whoever asked for the request, so a session may only change
 * something when the request carries {@link #CONSOLE_HEADER}: another site cannot add a header
 * without asking this one first, and this one never agrees. {@code SameSite=Strict} on the cookie
 * says the same a second time. The endpoints under {@code /api/v1/auth/} are open, since that is
 * where one signs in, and are held to the header and to a declared body length, because strangers
 * can reach them.
 *
 * <p><b>The decision is made on the path the router will use, never on the raw one.</b> The raw
 * request URI is not percent-decoded and keeps {@code ;parameters}, while Spring MVC routes on the
 * decoded path without them. Deciding on the raw URI let {@code /api/v1/admin/%63ompanies} past an
 * admin check with a company key, and then routed it to the admin endpoint. The path is decoded,
 * stripped of path parameters and of repeated slashes exactly as {@link UrlPathHelper} does for the
 * router, and the operator's endpoints are an allow-list by prefix.
 *
 * <p>A filter rather than Spring Security: this is the whole of it, and the security framework
 * would be paid for in memory this service does not have. See ADR 0018.
 */
public class ApiKeyFilter extends OncePerRequestFilter {

  /** The request attribute holding the calling company, for the controllers. */
  public static final String CALLER = "radar.caller";

  /** No real request is close to this; a profile at every limit is a few kilobytes. */
  public static final int MAX_BODY_BYTES = 64 * 1024;

  /** Set when the caller presented its key rather than a session. */
  public static final String BY_KEY = "radar.by-key";

  public static final String SESSION_COOKIE = "radar_session";

  public static final String CONSOLE_HEADER = "X-Radar-Console";

  private static final String ADMIN_PREFIX = "/api/v1/admin/";

  private static final String AUTH_PREFIX = "/api/v1/auth/";

  private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

  private static final UrlPathHelper PATHS = new UrlPathHelper();

  private static final byte[] UNAUTHORIZED =
      problem(401, "Unauthorized", "A valid bearer token or session is required.", "unauthorized");
  private static final byte[] NOT_FROM_CONSOLE =
      problem(
          403,
          "Forbidden",
          "A browser session can only change something from the console.",
          "not_from_console");
  private static final byte[] LENGTH_REQUIRED =
      problem(411, "Length Required", "The request must declare its length.", "length_required");
  private static final byte[] TOO_LARGE =
      problem(413, "Content Too Large", "The request body is too large.", "too_large");

  private final JdbcApiKeys keys;
  private final AccountService accounts;
  private final OperatorToken operator;

  public ApiKeyFilter(JdbcApiKeys keys, AccountService accounts, OperatorToken operator) {
    this.keys = Objects.requireNonNull(keys, "the filter needs the keys");
    this.accounts = Objects.requireNonNull(accounts, "the filter needs the accounts");
    this.operator = Objects.requireNonNull(operator, "the filter needs the operator's token");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = routedPath(request);
    boolean open = path.startsWith(AUTH_PREFIX);
    boolean hasBearer = request.getHeader(HttpHeaders.AUTHORIZATION) != null;
    if (!open && !(hasBearer ? admitByToken(request, path) : admitBySession(request, path))) {
      refuse(response, HttpServletResponse.SC_UNAUTHORIZED, UNAUTHORIZED);
      return;
    }
    boolean writes = !SAFE_METHODS.contains(request.getMethod());
    if (writes && (open || !hasBearer) && request.getHeader(CONSOLE_HEADER) == null) {
      refuse(response, HttpServletResponse.SC_FORBIDDEN, NOT_FROM_CONSOLE);
      return;
    }
    if (writes && open && request.getContentLengthLong() < 0) {
      refuse(response, HttpServletResponse.SC_LENGTH_REQUIRED, LENGTH_REQUIRED);
      return;
    }
    if (request.getContentLengthLong() > MAX_BODY_BYTES) {
      refuse(response, 413, TOO_LARGE);
      return;
    }
    chain.doFilter(request, response);
  }

  private boolean admitByToken(HttpServletRequest request, String path) {
    Optional<String> bearer = bearer(request);
    if (isAdminPath(path)) {
      return bearer.filter(operator::matches).isPresent();
    }
    Optional<CompanyId> caller = bearer.flatMap(keys::companyFor);
    caller.ifPresent(
        company -> {
          request.setAttribute(CALLER, company);
          request.setAttribute(BY_KEY, true);
        });
    return caller.isPresent();
  }

  private boolean admitBySession(HttpServletRequest request, String path) {
    Optional<Account> account = sessionToken(request).flatMap(accounts::session);
    if (isAdminPath(path)) {
      return account.filter(found -> found.role() == Account.Role.OPERATOR).isPresent();
    }
    Optional<CompanyId> caller = account.flatMap(Account::company);
    caller.ifPresent(company -> request.setAttribute(CALLER, company));
    return caller.isPresent();
  }

  /** The session token the browser sent, if any. */
  public static Optional<String> sessionToken(HttpServletRequest request) {
    Cookie[] cookies = request.getCookies();
    return cookies == null
        ? Optional.empty()
        : Arrays.stream(cookies)
            .filter(cookie -> cookie.getName().equals(SESSION_COOKIE))
            .map(Cookie::getValue)
            .findFirst();
  }

  /** The path as the router sees it: decoded, without path parameters or repeated slashes. */
  static String routedPath(HttpServletRequest request) {
    return PATHS.getPathWithinApplication(request).replaceAll("/{2,}", "/");
  }

  private static boolean isAdminPath(String path) {
    return path.startsWith(ADMIN_PREFIX) || path.equals("/api/v1/admin");
  }

  private static Optional<String> bearer(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return Optional.empty();
    }
    String token = header.substring(7).strip();
    return token.isEmpty() ? Optional.empty() : Optional.of(token);
  }

  private static void refuse(HttpServletResponse response, int status, byte[] body)
      throws IOException {
    response.setStatus(status);
    if (status == HttpServletResponse.SC_UNAUTHORIZED) {
      response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    }
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    // Bytes, not the servlet's writer, which would declare ISO-8859-1: JSON is UTF-8 (RFC 8259).
    response.getOutputStream().write(body);
  }

  private static byte[] problem(int status, String title, String detail, String code) {
    return ("{\"type\":\"about:blank\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\","
            + "\"code\":\"%s\"}")
        .formatted(title, status, detail, code)
        .getBytes(StandardCharsets.UTF_8);
  }
}
