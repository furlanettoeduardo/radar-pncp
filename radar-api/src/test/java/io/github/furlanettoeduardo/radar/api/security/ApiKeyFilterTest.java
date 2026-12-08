package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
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
  private final ApiKeyFilter filter = new ApiKeyFilter(keys, ADMIN);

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
    ApiKeyFilter closed = new ApiKeyFilter(keys, "");
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/admin/companies");
    request.addHeader("Authorization", "Bearer ");
    MockHttpServletResponse response = new MockHttpServletResponse();

    closed.doFilter(request, response, new MockFilterChain());

    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("an operator token too short to be a secret refuses to start")
  void aWeakOperatorTokenIsRefused() {
    assertThatThrownBy(() -> new ApiKeyFilter(keys, "admin"))
        .isInstanceOf(IllegalStateException.class);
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
}
