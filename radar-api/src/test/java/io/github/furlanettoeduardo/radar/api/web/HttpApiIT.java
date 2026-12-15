package io.github.furlanettoeduardo.radar.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.furlanettoeduardo.radar.api.matching.MatchingJob;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The HTTP API end to end, against the real schema: an operator registers a company and hands it a
 * key, the company describes what it sells, matching runs, and the company reads its matches and
 * says what it thought of one.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "radar.admin-token=admin-secret-of-at-least-thirty-two-chars",
      "radar.matching.cron=-"
    })
@Testcontainers
@DisplayName("the HTTP API")
class HttpApiIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ADMIN = "admin-secret-of-at-least-thirty-two-chars";

  @org.springframework.boot.test.web.server.LocalServerPort private int port;

  /** Sends the path exactly as written: no client-side encoding or normalising. */
  private int raw(String method, String path, String token, String body) throws Exception {
    java.net.http.HttpRequest.Builder request =
        java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(
                method,
                body == null
                    ? java.net.http.HttpRequest.BodyPublishers.noBody()
                    : java.net.http.HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return java.net.http.HttpClient.newHttpClient()
        .send(request.build(), java.net.http.HttpResponse.BodyHandlers.discarding())
        .statusCode();
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  @Autowired private MatchingJob matching;

  private ResponseEntity<String> call(HttpMethod method, String path, String token, String body) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
  }

  private static JsonNode json(ResponseEntity<String> response) throws Exception {
    return JSON.readTree(response.getBody());
  }

  private String registerCompany(String cnpj) throws Exception {
    ResponseEntity<String> created =
        call(
            HttpMethod.POST,
            "/api/v1/admin/companies",
            ADMIN,
            """
            {"cnpj": "%s", "primaryCnae": "6201-5/01", "state": "SP"}
            """
                .formatted(cnpj));
    assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    return json(created).path("apiKey").asText();
  }

  private void openNotice(String controlNumber, String text) {
    Instant now = Instant.now();
    jdbc.sql(
            """
            INSERT INTO procurement (
              control_number, object_description, state, estimated_value, modality_code,
              modality_name, published_at, proposal_opens_at, proposal_closes_at,
              source_payload_hash)
            VALUES (:control, :text, 'SP', 50000, 6, 'Pregao - Eletronico', :opens, :opens,
                    :closes, 'hash')
            """)
        .param("control", controlNumber)
        .param("text", text)
        .param("opens", now.minus(1, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC))
        .param("closes", now.plus(20, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC))
        .update();
  }

  @Test
  @DisplayName("a company registers, describes what it sells, and reads and judges its matches")
  void theWholeJourney() throws Exception {
    String key = registerCompany("11.222.333/0001-81");

    ResponseEntity<String> profile =
        call(
            HttpMethod.POST,
            "/api/v1/profiles",
            key,
            """
            {"keywords": ["notebooks"], "cnaes": ["6201-5/01"], "states": ["SP"],
             "valueRange": {"minimum": "1000", "maximum": "100000"}, "minimumScore": 50}
            """);
    assertThat(profile.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    String profileId = json(profile).path("id").asText();
    assertThat(profile.getHeaders().getLocation()).hasToString("/api/v1/profiles/" + profileId);

    openNotice("44935278000126-1-000101/2026", "Aquisição de notebooks para escolas");
    openNotice("44935278000126-1-000102/2026", "Contratação de limpeza predial");
    matching.run();

    ResponseEntity<String> matches =
        call(HttpMethod.GET, "/api/v1/profiles/" + profileId + "/matches", key, null);
    assertThat(matches.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode page = json(matches);
    assertThat(page.path("meta").path("total").asInt()).isEqualTo(1);
    JsonNode match = page.path("data").get(0);
    assertThat(match.path("procurement").path("controlNumber").asText())
        .isEqualTo("44935278000126-1-000101/2026");
    assertThat(match.path("provisional").asBoolean())
        .as("not enriched yet, so the score may still rise")
        .isTrue();
    assertThat(match.path("reasons")).hasSize(5);

    ResponseEntity<String> feedback =
        call(
            HttpMethod.POST,
            "/api/v1/matches/" + match.path("id").asText() + "/feedback",
            key,
            """
            {"verdict": "RELEVANT"}
            """);
    assertThat(feedback.getStatusCode()).isEqualTo(HttpStatus.CREATED);

    JsonNode judged =
        json(call(HttpMethod.GET, "/api/v1/profiles/" + profileId + "/matches", key, null))
            .path("data")
            .get(0);
    assertThat(judged.path("feedback").asText()).isEqualTo("RELEVANT");
  }

  @Test
  @DisplayName("without a key, or with a wrong one, nothing is answered but 401")
  void aMissingOrWrongKeyIsRefused() {
    assertThat(call(HttpMethod.GET, "/api/v1/profiles", null, null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    ResponseEntity<String> wrong = call(HttpMethod.GET, "/api/v1/profiles", "rk_nope", null);
    assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(wrong.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
  }

  @Test
  @DisplayName("a company key cannot register companies; only the operator's token can")
  void aCompanyKeyIsNotTheAdminToken() throws Exception {
    String key = registerCompany("22.333.444/0001-91");

    ResponseEntity<String> refused =
        call(
            HttpMethod.POST,
            "/api/v1/admin/companies",
            key,
            """
            {"cnpj": "33.444.555/0001-71", "primaryCnae": "62", "state": "SP"}
            """);

    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  @DisplayName("one company cannot see another's profile: it does not exist, as far as it knows")
  void anotherCompanysProfileIsNotFound() throws Exception {
    String mine = registerCompany("44.555.666/0001-01");
    String theirs = registerCompany("55.666.777/0001-02");
    String theirProfile =
        json(call(
                HttpMethod.POST,
                "/api/v1/profiles",
                theirs,
                """
                {"keywords": ["cadeiras"], "cnaes": [], "states": ["RJ"],
                 "minimumScore": 40}
                """))
            .path("id")
            .asText();

    assertThat(call(HttpMethod.GET, "/api/v1/profiles/" + theirProfile, mine, null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(
            call(HttpMethod.DELETE, "/api/v1/profiles/" + theirProfile, mine, null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  @DisplayName("a profile the domain refuses is a 400 problem that says why")
  void anInvalidProfileIsABadRequest() throws Exception {
    String key = registerCompany("66.777.888/0001-03");

    ResponseEntity<String> refused =
        call(
            HttpMethod.POST,
            "/api/v1/profiles",
            key,
            """
            {"keywords": [" "], "cnaes": [], "states": ["SP"], "minimumScore": 50}
            """);

    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(refused.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(json(refused).path("detail").asText()).contains("keyword");
  }

  @Test
  @DisplayName("a CNPJ registered twice is a 409 conflict")
  void aDuplicateCnpjIsAConflict() throws Exception {
    registerCompany("77.888.999/0001-04");

    ResponseEntity<String> again =
        call(
            HttpMethod.POST,
            "/api/v1/admin/companies",
            ADMIN,
            """
            {"cnpj": "77888999000104", "primaryCnae": "62", "state": "SP"}
            """);

    assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
  }

  @Test
  @DisplayName("a new key replaces the old one, which stops working at once")
  void aRotatedKeyReplacesTheOld() throws Exception {
    ResponseEntity<String> created =
        call(
            HttpMethod.POST,
            "/api/v1/admin/companies",
            ADMIN,
            """
            {"cnpj": "88.999.000/0001-05", "primaryCnae": "62", "state": "SP"}
            """);
    String oldKey = json(created).path("apiKey").asText();
    String companyId = json(created).path("id").asText();

    ResponseEntity<String> rotated =
        call(HttpMethod.POST, "/api/v1/admin/companies/" + companyId + "/api-keys", ADMIN, null);
    String newKey = json(rotated).path("apiKey").asText();

    assertThat(rotated.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(call(HttpMethod.GET, "/api/v1/company", oldKey, null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(call(HttpMethod.GET, "/api/v1/company", newKey, null).getStatusCode())
        .isEqualTo(HttpStatus.OK);
  }

  @Test
  @DisplayName("the actuator stays open for health checks, and only for those")
  void healthNeedsNoKey() {
    assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode())
        .isEqualTo(HttpStatus.OK);
  }

  @Test
  @DisplayName(
      "a company key cannot reach the operator's endpoints by encoding or decorating the path")
  void theAdminGateCannotBeWalkedAround() throws Exception {
    String key = registerCompany("12.345.678/0001-01");
    String companyId = json(call(HttpMethod.GET, "/api/v1/company", key, null)).path("id").asText();
    String body =
        """
        {"cnpj": "98.765.432/0001-10", "primaryCnae": "62", "state": "SP"}
        """;

    assertThat(raw("POST", "/api/v1/admin/%63ompanies", key, body)).isEqualTo(401);
    assertThat(raw("POST", "/api/v1/%61dmin/companies", key, body)).isEqualTo(401);
    assertThat(raw("POST", "/api/v1;x=1/admin/companies", key, body)).isEqualTo(401);
    assertThat(raw("POST", "/api/v1/admin;x=1/companies", key, body)).isEqualTo(401);
    assertThat(raw("POST", "//api/v1/admin/companies", key, body)).isIn(400, 401, 404);
    assertThat(raw("POST", "/api/v1/admin/companies/" + companyId + "/api-keys", key, null))
        .isEqualTo(401);
    assertThat(raw("POST", "//api/v1/admin/companies", null, body)).isIn(400, 401, 404);
  }

  @Test
  @DisplayName("a profile has bounded size, so one company cannot slow scoring for everyone")
  void aProfileHasBoundedSize() throws Exception {
    String key = registerCompany("13.579.246/0001-80");
    StringBuilder keywords = new StringBuilder();
    for (int i = 0; i < 51; i++) {
      keywords.append(i == 0 ? "" : ",").append("\"k").append(i).append("\"");
    }

    ResponseEntity<String> tooMany =
        call(
            HttpMethod.POST,
            "/api/v1/profiles",
            key,
            "{\"keywords\": [" + keywords + "], \"states\": [], \"minimumScore\": 50}");

    assertThat(tooMany.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(json(tooMany).path("detail").asText()).contains("50 keywords");
  }

  @Test
  @DisplayName("a company has a bounded number of profiles")
  void aCompanyHasBoundedProfiles() throws Exception {
    String key = registerCompany("24.680.135/0001-79");
    String profile =
        """
        {"keywords": ["x"], "states": ["SP"], "minimumScore": 50}
        """;
    for (int i = 0; i < 20; i++) {
      assertThat(call(HttpMethod.POST, "/api/v1/profiles", key, profile).getStatusCode())
          .isEqualTo(HttpStatus.CREATED);
    }

    ResponseEntity<String> oneTooMany = call(HttpMethod.POST, "/api/v1/profiles", key, profile);

    assertThat(oneTooMany.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(json(oneTooMany).path("code").asText()).isEqualTo("limit_reached");
  }

  @Test
  @DisplayName("a body larger than any real request is refused before it is read")
  void anOversizedBodyIsRefused() throws Exception {
    String key = registerCompany("35.791.468/0001-02");
    String huge = "{\"keywords\": [\"" + "a".repeat(70_000) + "\"], \"minimumScore\": 50}";

    assertThat(raw("POST", "/api/v1/profiles", key, huge)).isEqualTo(413);
  }

  @Test
  @DisplayName("a missing element is a 400 that names no internal detail")
  void aNullElementIsAPlainBadRequest() throws Exception {
    String key = registerCompany("46.802.579/0001-13");

    ResponseEntity<String> refused =
        call(
            HttpMethod.POST,
            "/api/v1/profiles",
            key,
            """
            {"keywords": [], "states": [null], "minimumScore": 50}
            """);

    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(json(refused).path("detail").asText())
        .doesNotContain("because")
        .doesNotContain("\"");
  }

  @Test
  @DisplayName("the web console is served at the root, under the same headers, and opens nothing")
  void theConsoleIsServedAtTheRoot() throws Exception {
    ResponseEntity<String> page = http.getForEntity("/", String.class);
    assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(page.getHeaders().getContentType()).isNotNull();
    assertThat(page.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_HTML)).isTrue();
    assertThat(page.getBody()).contains("<script type=\"module\" src=\"js/app.js\">");
    assertThat(page.getHeaders().getFirst("Content-Security-Policy")).contains("script-src 'self'");

    ResponseEntity<String> script = http.getForEntity("/js/app.js", String.class);
    assertThat(script.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(script.getHeaders().getContentType().toString()).contains("javascript");

    ResponseEntity<String> api = call(HttpMethod.GET, "/api/v1/profiles", null, null);
    assertThat(api.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(api.getHeaders().getCacheControl()).isEqualTo("no-store");
  }

  @Test
  @DisplayName("a company sets where its digests go, reads it back, and clears it to stop them")
  void notificationAddress() throws Exception {
    String key = registerCompany("57.913.468/0001-94");

    assertThat(
            json(call(HttpMethod.GET, "/api/v1/company/notifications", key, null))
                .get("email")
                .isNull())
        .isTrue();

    ResponseEntity<String> set =
        call(
            HttpMethod.PUT,
            "/api/v1/company/notifications",
            key,
            "{\"email\": \"compras@empresa.com.br\"}");
    assertThat(set.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(
            json(call(HttpMethod.GET, "/api/v1/company/notifications", key, null))
                .path("email")
                .asText())
        .isEqualTo("compras@empresa.com.br");

    ResponseEntity<String> refused =
        call(HttpMethod.PUT, "/api/v1/company/notifications", key, "{\"email\": \"x\"}");
    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

    call(HttpMethod.PUT, "/api/v1/company/notifications", key, "{\"email\": null}");
    assertThat(
            json(call(HttpMethod.GET, "/api/v1/company/notifications", key, null))
                .get("email")
                .isNull())
        .isTrue();

    assertThat(call(HttpMethod.GET, "/api/v1/company/notifications", null, null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  @DisplayName("left alone, sign up is closed and the session cookie travels over HTTPS only")
  void accountsAreSafeByDefault() throws Exception {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.set("X-Radar-Console", "1");

    ResponseEntity<String> signUp =
        http.exchange(
            "/api/v1/auth/sign-up", HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);
    ResponseEntity<String> operator =
        http.exchange(
            "/api/v1/auth/operator",
            HttpMethod.POST,
            new HttpEntity<>(
                "{\"token\": \""
                    + ADMIN
                    + "\", \"email\": \"op@radar.com.br\", \"password\": \"uma senha boa\"}",
                headers),
            String.class);

    assertThat(signUp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(json(signUp).path("code").asText()).isEqualTo("sign_up_closed");
    assertThat(operator.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("; Secure;");
  }
}
