package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** What every response tells the browser, so the console holds keys in a page that runs only us. */
class SecurityHeadersFilterTest {

  private final SecurityHeadersFilter filter = new SecurityHeadersFilter();

  private MockHttpServletResponse get(String uri) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
    request.setRequestURI(uri);
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, new MockFilterChain());
    return response;
  }

  @Test
  @DisplayName("the page may run only its own scripts and styles, and talk only to its own origin")
  void theContentSecurityPolicyAllowsOnlyTheOrigin() throws Exception {
    String policy = get("/").getHeader("Content-Security-Policy");

    assertThat(policy)
        .contains("default-src 'none'")
        .contains("script-src 'self'")
        .contains("style-src 'self'")
        .contains("connect-src 'self'")
        .contains("frame-ancestors 'none'")
        .contains("base-uri 'none'")
        .doesNotContain("unsafe-inline")
        .doesNotContain("unsafe-eval");
  }

  @Test
  @DisplayName("the browser is told not to sniff, frame, or leak the page's address")
  void theBrowserHardeningHeadersAreSet() throws Exception {
    MockHttpServletResponse response = get("/index.html");

    assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
    assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
  }

  @Test
  @DisplayName("the policy allows no data: URLs, and the page shares no window or device feature")
  void noDataUrlsAndNoSharedWindow() throws Exception {
    MockHttpServletResponse response = get("/");

    assertThat(response.getHeader("Content-Security-Policy"))
        .contains("img-src 'self'")
        .doesNotContain("data:");
    assertThat(response.getHeader("Cross-Origin-Opener-Policy")).isEqualTo("same-origin");
    assertThat(response.getHeader("Permissions-Policy"))
        .contains("camera=()")
        .contains("geolocation=()");
  }

  @Test
  @DisplayName("HTTPS is made sticky only when the request came over it, directly or through Caddy")
  void strictTransportOnlyOverHttps() throws Exception {
    assertThat(get("/").getHeader("Strict-Transport-Security")).isNull();

    MockHttpServletRequest proxied = new MockHttpServletRequest("GET", "/");
    proxied.addHeader("X-Forwarded-Proto", "https");
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(proxied, response, new MockFilterChain());
    assertThat(response.getHeader("Strict-Transport-Security")).isEqualTo("max-age=31536000");

    MockHttpServletRequest direct = new MockHttpServletRequest("GET", "/");
    direct.setSecure(true);
    response = new MockHttpServletResponse();
    filter.doFilter(direct, response, new MockFilterChain());
    assertThat(response.getHeader("Strict-Transport-Security")).isEqualTo("max-age=31536000");
  }

  @Test
  @DisplayName("an API answer is never stored: one of them carries a new key")
  void apiAnswersAreNotStored() throws Exception {
    assertThat(get("/api/v1/admin/companies").getHeader("Cache-Control")).isEqualTo("no-store");
    assertThat(get("/api//v1/profiles").getHeader("Cache-Control")).isEqualTo("no-store");
  }

  @Test
  @DisplayName("the console's own files are left to the resource handler's caching")
  void staticFilesKeepTheirCaching() throws Exception {
    assertThat(get("/js/app.js").getHeader("Cache-Control")).isNull();
  }
}
