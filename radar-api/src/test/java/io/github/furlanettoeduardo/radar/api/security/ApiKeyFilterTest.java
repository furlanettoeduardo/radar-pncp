package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import jakarta.servlet.http.Cookie;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Who is let through, decided on the path the router will use, never on the raw one. */
class ApiKeyFilterTest {

  private static final String ADMIN = "an-operator-token-of-thirty-two-chars!";
  private static final CompanyId COMPANY = new CompanyId(UUID.randomUUID());

  private final JdbcApiKeys keys = mock(JdbcApiKeys.class);
  private final AccountService accounts = mock(AccountService.class);
  private final ApiKeyFilter filter = new ApiKeyFilter(keys, accounts, new OperatorToken(ADMIN));

  private MockHttpServletResponse send(String uri, String token) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
    request.setRequestURI(uri);
    if (token != null) {
      request.addHeader("Authorization", "Bearer " + token);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, new MockFilterChain());
    return response;
  }

  @Test
  @DisplayName("the operator reaches the admin endpoints")
  void theOperatorIsLetIntoAdmin() throws Exception {
    assertThat(send("/api/v1/admin/companies", ADMIN).getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("a company key never reaches the admin endpoints, however the path is spelled")
  void aCompanyKeyNeverReachesAdmin() throws Exception {
    when(keys.companyFor("rk_company")).thenReturn(Optional.of(COMPANY));

    assertThat(send("/api/v1/admin/companies", "rk_company").getStatus()).isEqualTo(401);
    assertThat(send("/api/v1/%61dmin/companies", "rk_company").getStatus()).isEqualTo(401);
    assertThat(send("/api/v1;x=1/admin/companies", "rk_company").getStatus()).isEqualTo(401);
    assertThat(send("/api/v1//admin/companies", "rk_company").getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("the operator token is not a company key")
  void theOperatorIsNotACompany() throws Exception {
    assertThat(send("/api/v1/profiles", ADMIN).getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("a company key reaches the company endpoints")
  void aCompanyReachesItsEndpoints() throws Exception {
    when(keys.companyFor("rk_company")).thenReturn(Optional.of(COMPANY));

    assertThat(send("/api/v1/profiles", "rk_company").getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("no token, an empty one, or another scheme is a 401")
  void anythingButABearerTokenIsRefused() throws Exception {
    assertThat(send("/api/v1/profiles", null).getStatus()).isEqualTo(401);
    MockHttpServletRequest basic = new MockHttpServletRequest("GET", "/api/v1/profiles");
    basic.addHeader("Authorization", "Basic dXNlcjpwYXNz");
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(basic, response, new MockFilterChain());
    assertThat(response.getStatus()).isEqualTo(401);
    MockHttpServletRequest empty = new MockHttpServletRequest("GET", "/api/v1/profiles");
    empty.addHeader("Authorization", "Bearer   ");
    response = new MockHttpServletResponse();
    filter.doFilter(empty, response, new MockFilterChain());
    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("with no operator token configured, nobody is an operator")
  void noTokenMeansNoOperator() throws Exception {
    ApiKeyFilter closed = new ApiKeyFilter(keys, accounts, new OperatorToken(""));
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/admin/companies");
    request.addHeader("Authorization", "Bearer ");
    MockHttpServletResponse response = new MockHttpServletResponse();

    closed.doFilter(request, response, new MockFilterChain());

    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("an operator token too short to be a secret refuses to start")
  void aWeakOperatorTokenIsRefused() {
    assertThatThrownBy(() -> new OperatorToken("admin")).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("a declared body larger than any real request is refused before it is read")
  void anOversizedBodyIsRefused() throws Exception {
    when(keys.companyFor("rk_company")).thenReturn(Optional.of(COMPANY));
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/profiles");
    request.addHeader("Authorization", "Bearer rk_company");
    request.setContent(new byte[ApiKeyFilter.MAX_BODY_BYTES + 1]);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertThat(response.getStatus()).isEqualTo(413);
  }

  // ------------------------------------------------------------------ sessions

  private static Account account(Account.Role role) {
    return new Account(
        UUID.randomUUID(),
        "pessoa@empresa.com.br",
        role,
        role == Account.Role.COMPANY ? Optional.of(COMPANY) : Optional.empty());
  }

  private MockHttpServletRequest withSession(String method, String uri, Account.Role role) {
    when(accounts.session("cookie-token")).thenReturn(Optional.of(account(role)));
    MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
    request.setCookies(new Cookie(ApiKeyFilter.SESSION_COOKIE, "cookie-token"));
    return request;
  }

  private int status(MockHttpServletRequest request) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, new MockFilterChain());
    return response.getStatus();
  }

  @Test
  @DisplayName(
      "a company's session reaches its endpoints as that company, and never the operator's")
  void aCompanySession() throws Exception {
    MockHttpServletRequest own = withSession("GET", "/api/v1/profiles", Account.Role.COMPANY);

    assertThat(status(own)).isEqualTo(200);
    assertThat(own.getAttribute(ApiKeyFilter.CALLER)).isEqualTo(COMPANY);
    assertThat(own.getAttribute(ApiKeyFilter.BY_KEY)).isNull();
    assertThat(status(withSession("GET", "/api/v1/admin/companies", Account.Role.COMPANY)))
        .isEqualTo(401);
    assertThat(status(withSession("GET", "/api/v1/%61dmin/companies", Account.Role.COMPANY)))
        .isEqualTo(401);
  }

  @Test
  @DisplayName("an operator's session reaches the operator's endpoints, and no company's")
  void anOperatorSession() throws Exception {
    assertThat(status(withSession("GET", "/api/v1/admin/companies", Account.Role.OPERATOR)))
        .isEqualTo(200);
    assertThat(status(withSession("GET", "/api/v1/profiles", Account.Role.OPERATOR)))
        .isEqualTo(401);
  }

  @Test
  @DisplayName(
      "a session changes nothing without the console's header, which no other site can send")
  void aSessionNeedsTheConsoleHeaderToWrite() throws Exception {
    assertThat(status(withSession("POST", "/api/v1/profiles", Account.Role.COMPANY)))
        .isEqualTo(403);

    MockHttpServletRequest fromConsole =
        withSession("POST", "/api/v1/profiles", Account.Role.COMPANY);
    fromConsole.addHeader(ApiKeyFilter.CONSOLE_HEADER, "1");
    assertThat(status(fromConsole)).isEqualTo(200);
  }

  @Test
  @DisplayName("a request that presents a key is judged by the key, never by the cookie beside it")
  void aBadKeyIsNotRescuedByACookie() throws Exception {
    MockHttpServletRequest request = withSession("GET", "/api/v1/profiles", Account.Role.COMPANY);
    request.addHeader("Authorization", "Bearer rk_wrong");

    assertThat(status(request)).isEqualTo(401);
  }

  @Test
  @DisplayName("signing in needs no credentials, but does need the console's header and a length")
  void signingInIsOpenButGuarded() throws Exception {
    assertThat(status(new MockHttpServletRequest("GET", "/api/v1/auth/session"))).isEqualTo(200);
    assertThat(status(new MockHttpServletRequest("POST", "/api/v1/auth/login"))).isEqualTo(403);

    MockHttpServletRequest endless = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    endless.addHeader(ApiKeyFilter.CONSOLE_HEADER, "1");
    assertThat(status(endless)).as("no declared length").isEqualTo(411);

    MockHttpServletRequest login = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    login.addHeader(ApiKeyFilter.CONSOLE_HEADER, "1");
    login.setContent("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    assertThat(status(login)).isEqualTo(200);
  }
}
