package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Who is calling, for every request under {@code /api/}.
 *
 * <p>Two kinds of caller. The operator, with the token from {@code RADAR_ADMIN_TOKEN}, may use the
 * endpoints under {@code /api/v1/admin/} and nothing else. A company, with its own key, may use
 * everything else, to its own data only; the controllers check ownership. Anything without a valid
 * token is a 401 problem, the same for a missing key, a wrong one and a revoked one, so a response
 * says nothing about which keys exist.
 *
 * <p><b>The decision is made on the path the router will use, never on the raw one.</b> The raw
 * request URI is not percent-decoded and keeps {@code ;parameters}, while Spring MVC routes on the
 * decoded path without them. Deciding on the raw URI let {@code /api/v1/admin/%63ompanies} past an
 * admin check with a company key, and then routed it to the admin endpoint. The path is decoded,
 * stripped of path parameters and of repeated slashes exactly as {@link UrlPathHelper} does for the
 * router, and the operator's endpoints are an allow-list by prefix.
 *
 * <p>A filter rather than Spring Security: two kinds of bearer token, an ownership check and a body
 * size limit need about a hundred lines, and the security framework would be paid for in a heap
 * with 40 MiB of headroom. See ADR 0018.
 */
public class ApiKeyFilter extends OncePerRequestFilter {

  /** The request attribute holding the calling company, for the controllers. */
  public static final String CALLER = "radar.caller";

  /** No real request is close to this; a profile at every limit is a few kilobytes. */
  public static final int MAX_BODY_BYTES = 64 * 1024;

  /** Shorter than this is not a secret worth the name. 32 characters of base64 is 192 bits. */
  static final int MIN_ADMIN_TOKEN_LENGTH = 32;

  private static final String ADMIN_PREFIX = "/api/v1/admin/";

  private static final UrlPathHelper PATHS = new UrlPathHelper();

  private static final byte[] UNAUTHORIZED =
      problem(401, "Unauthorized", "A valid bearer token is required.", "unauthorized");
  private static final byte[] TOO_LARGE =
      problem(413, "Content Too Large", "The request body is too large.", "too_large");

  private final JdbcApiKeys keys;
  private final byte[] adminToken;

  public ApiKeyFilter(JdbcApiKeys keys, String adminToken) {
    this.keys = Objects.requireNonNull(keys, "the filter needs the keys");
    String token = adminToken == null ? "" : adminToken.strip();
    if (!token.isEmpty() && token.length() < MIN_ADMIN_TOKEN_LENGTH) {
      throw new IllegalStateException(
          "RADAR_ADMIN_TOKEN must be at least "
              + MIN_ADMIN_TOKEN_LENGTH
              + " characters, or blank to disable the operator endpoints");
    }
    this.adminToken = token.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Optional<String> bearer = bearer(request);
    if (isAdminPath(routedPath(request))) {
      if (bearer.isEmpty() || !isAdmin(bearer.get())) {
        refuse(response, HttpServletResponse.SC_UNAUTHORIZED, UNAUTHORIZED);
        return;
      }
    } else {
      Optional<CompanyId> caller = bearer.flatMap(keys::companyFor);
      if (caller.isEmpty()) {
        refuse(response, HttpServletResponse.SC_UNAUTHORIZED, UNAUTHORIZED);
        return;
      }
      request.setAttribute(CALLER, caller.get());
    }
    if (request.getContentLengthLong() > MAX_BODY_BYTES) {
      refuse(response, 413, TOO_LARGE);
      return;
    }
    chain.doFilter(request, response);
  }

  /** The path as the router sees it: decoded, without path parameters or repeated slashes. */
  static String routedPath(HttpServletRequest request) {
    return PATHS.getPathWithinApplication(request).replaceAll("/{2,}", "/");
  }

  private static boolean isAdminPath(String path) {
    return path.startsWith(ADMIN_PREFIX) || path.equals("/api/v1/admin");
  }

  /** Constant time, and never true when no operator token is configured. */
  private boolean isAdmin(String presented) {
    return adminToken.length > 0
        && MessageDigest.isEqual(adminToken, presented.getBytes(StandardCharsets.UTF_8));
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
