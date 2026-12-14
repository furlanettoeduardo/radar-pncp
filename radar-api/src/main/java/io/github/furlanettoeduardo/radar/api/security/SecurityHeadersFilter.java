package io.github.furlanettoeduardo.radar.api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Browser hardening for every response, the web console's files and the API alike.
 *
 * <p>The console keeps an API key, or the operator's token, in the tab's session storage. Whatever
 * script runs in that page can read it, so the page runs only the scripts and styles served from
 * this origin, and talks only to this origin: no inline script, no third party, no framing. The
 * console is written for that policy, with no inline handlers and every value set as text.
 *
 * <p>API answers are never stored by a browser or a proxy: one of them carries a new key, and the
 * others carry a company's data. The decision uses the same normalised path as {@link
 * ApiKeyFilter}, so a spelling the router accepts cannot dodge it.
 *
 * <p>HTTPS is made sticky only when the request came over it. In production TLS ends at Caddy,
 * which says so in {@code X-Forwarded-Proto}; radar-api listens on localhost only, so nothing else
 * can set that header, and setting it could only turn HSTS on in the sender's own browser. Without
 * a domain, the API is reached through an SSM port forward on plain HTTP to localhost, where HSTS
 * would be wrong. See infra/README.md.
 */
public class SecurityHeadersFilter extends OncePerRequestFilter {

  static final String STRICT_TRANSPORT_SECURITY = "max-age=31536000";

  static final String PERMISSIONS_POLICY =
      "camera=(), microphone=(), geolocation=(), payment=(), usb=()";

  static final String CONTENT_SECURITY_POLICY =
      String.join(
          "; ",
          "default-src 'none'",
          "script-src 'self'",
          "style-src 'self'",
          "img-src 'self'",
          "connect-src 'self'",
          "base-uri 'none'",
          "form-action 'none'",
          "frame-ancestors 'none'");

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    response.setHeader("Content-Security-Policy", CONTENT_SECURITY_POLICY);
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("X-Frame-Options", "DENY");
    response.setHeader("Referrer-Policy", "no-referrer");
    response.setHeader("Cross-Origin-Opener-Policy", "same-origin");
    response.setHeader("Permissions-Policy", PERMISSIONS_POLICY);
    if (request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) {
      response.setHeader("Strict-Transport-Security", STRICT_TRANSPORT_SECURITY);
    }
    String path = ApiKeyFilter.routedPath(request);
    if (path.startsWith("/api/") || path.equals("/api")) {
      response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }
    chain.doFilter(request, response);
  }
}
