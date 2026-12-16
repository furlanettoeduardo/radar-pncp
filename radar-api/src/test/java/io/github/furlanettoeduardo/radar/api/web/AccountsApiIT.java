package io.github.furlanettoeduardo.radar.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Accounts end to end: a company signs itself up, an operator is created with the operator token,
 * both sign in with an email and a password, and each reaches only what is theirs.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "radar.admin-token=admin-secret-of-at-least-thirty-two-chars",
      "radar.matching.cron=-",
      "radar.accounts.sign-up-enabled=true",
      "radar.accounts.secure-cookie=false"
    })
@Testcontainers
@DisplayName("accounts over HTTP")
class AccountsApiIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ADMIN = "admin-secret-of-at-least-thirty-two-chars";
  private static final String PASSWORD = "uma senha boa";

  /** Where this test calls from, as the proxy says: its own, so the limits are its own too. */
  private String address = "test-" + java.util.UUID.randomUUID();

  @LocalServerPort private int port;
  @Autowired private JdbcClient jdbc;

  private record Answer(int status, JsonNode body, String setCookie) {
    String cookie() {
      return setCookie.substring(0, setCookie.indexOf(';'));
    }

    String code() {
      return body.path("code").asText();
    }
  }

  @BeforeEach
  void startEmpty() {
    jdbc.sql("TRUNCATE TABLE company, account CASCADE").update();
  }

  private Answer send(String method, String path, String cookie, String bearer, String body)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
            .header("Content-Type", "application/json")
            .header("X-Radar-Console", "1")
            .header("X-Forwarded-For", "spoofed, " + address)
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (cookie != null) {
      request.header("Cookie", cookie);
    }
    if (bearer != null) {
      request.header("Authorization", "Bearer " + bearer);
    }
    HttpResponse<String> response =
        HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    return new Answer(
        response.statusCode(),
        JSON.readTree(response.body().isEmpty() ? "{}" : response.body()),
        response.headers().firstValue("Set-Cookie").orElse(""));
  }

  private Answer signUp(String cnpj, String email) throws Exception {
    return send(
        "POST",
        "/auth/sign-up",
        null,
        null,
        """
        {"cnpj": "%s", "primaryCnae": "6201-5/01", "state": "SP", "email": "%s", "password": "%s"}
        """
            .formatted(cnpj, email, PASSWORD));
  }

  private Answer login(String email, String password) throws Exception {
    return send(
        "POST",
        "/auth/login",
        null,
        null,
        "{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password));
  }

  private Answer operator(String token, String email, String password) throws Exception {
    return send(
        "POST",
        "/auth/operator",
        null,
        null,
        "{\"token\": \"%s\", \"email\": \"%s\", \"password\": \"%s\"}"
            .formatted(token, email, password));
  }

  @Test
  @DisplayName("a company signs up, is signed in at once, and signs in again later")
  void aCompanySignsUp() throws Exception {
    Answer created = signUp("11.222.333/0001-81", "Dona@Empresa.com.br");

    assertThat(created.status()).isEqualTo(201);
    assertThat(created.body().path("kind").asText()).isEqualTo("company");
    assertThat(created.setCookie())
        .contains("HttpOnly")
        .contains("SameSite=Strict")
        .contains("Max-Age=2592000");
    assertThat(send("GET", "/company", created.cookie(), null, null).body().path("cnpj").asText())
        .isEqualTo("11222333000181");
    Answer again = login("dona@empresa.com.br", PASSWORD);
    assertThat(again.status()).isEqualTo(200);
    Answer profile =
        send(
            "POST",
            "/profiles",
            again.cookie(),
            null,
            "{\"keywords\": [\"notebook\"], \"minimumScore\": 50}");
    assertThat(profile.status()).isEqualTo(201);
  }

  @Test
  @DisplayName("a CNPJ or an email already taken is refused by name, and leaves nothing behind")
  void duplicatesAreRefused() throws Exception {
    signUp("11.222.333/0001-81", "a@empresa.com.br");

    assertThat(signUp("11.222.333/0001-81", "b@empresa.com.br").code()).isEqualTo("cnpj_taken");
    Answer sameEmail = signUp("22.333.444/0001-91", "A@empresa.com.br");
    assertThat(sameEmail.status()).isEqualTo(409);
    assertThat(sameEmail.code()).isEqualTo("email_taken");
    assertThat(jdbc.sql("SELECT count(*) FROM company").query(Integer.class).single()).isEqualTo(1);
  }

  @Test
  @DisplayName("a wrong password and an unknown email get the same answer")
  void badCredentialsSayNothing() throws Exception {
    signUp("11.222.333/0001-81", "a@empresa.com.br");

    Answer wrong = login("a@empresa.com.br", "outra senha");
    Answer unknown = login("ninguem@empresa.com.br", PASSWORD);

    assertThat(wrong.status()).isEqualTo(401);
    assertThat(wrong.code()).isEqualTo("bad_credentials");
    assertThat(unknown.body()).isEqualTo(wrong.body());
  }

  @Test
  @DisplayName("guessing is cut off after five tries, the right password included")
  void guessingIsLimited() throws Exception {
    signUp("11.222.333/0001-81", "alvo@empresa.com.br");
    for (int i = 0; i < 5; i++) {
      assertThat(login("alvo@empresa.com.br", "palpite " + i).status()).isEqualTo(401);
    }

    Answer blocked = login("alvo@empresa.com.br", PASSWORD);

    assertThat(blocked.status()).isEqualTo(429);
    assertThat(blocked.code()).isEqualTo("too_many_attempts");
    address = "its-owner-elsewhere";
    assertThat(login("alvo@empresa.com.br", PASSWORD).status()).isEqualTo(200);
  }

  @Test
  @DisplayName("signing out ends the session on the server, not only in the browser")
  void signingOutEndsTheSession() throws Exception {
    String cookie = signUp("11.222.333/0001-81", "a@empresa.com.br").cookie();

    Answer out = send("POST", "/auth/logout", cookie, null, null);

    assertThat(out.status()).isEqualTo(204);
    assertThat(out.setCookie()).contains("Max-Age=0");
    assertThat(send("GET", "/company", cookie, null, null).status()).isEqualTo(401);
  }

  @Test
  @DisplayName("only the operator token creates an operator, who then needs the token no more")
  void theOperatorTokenCreatesOperators() throws Exception {
    assertThat(operator("wrong", "op@radar.com.br", PASSWORD).status()).isEqualTo(401);
    Answer created = operator(ADMIN, "op@radar.com.br", PASSWORD);
    signUp("11.222.333/0001-81", "a@empresa.com.br");

    assertThat(created.status()).isEqualTo(201);
    Answer session = login("op@radar.com.br", PASSWORD);
    assertThat(session.body().path("kind").asText()).isEqualTo("operator");
    JsonNode companies = send("GET", "/admin/companies", session.cookie(), null, null).body();
    assertThat(companies.path("data")).hasSize(1);
    assertThat(companies.path("data").get(0).path("cnpj").asText()).isEqualTo("11222333000181");
    assertThat(companies.path("data").get(0).path("logins").get(0).asText())
        .isEqualTo("a@empresa.com.br");
  }

  @Test
  @DisplayName(
      "an operator who forgot the password sets another with the token, ending old sessions")
  void theOperatorTokenResetsThePassword() throws Exception {
    String old = operator(ADMIN, "op@radar.com.br", PASSWORD).cookie();

    assertThat(operator(ADMIN, "op@radar.com.br", "outra senha boa").status()).isEqualTo(201);

    assertThat(send("GET", "/admin/companies", old, null, null).status()).isEqualTo(401);
    assertThat(login("op@radar.com.br", PASSWORD).status()).isEqualTo(401);
    assertThat(login("op@radar.com.br", "outra senha boa").status()).isEqualTo(200);
  }

  @Test
  @DisplayName("a company with a key gives itself a login, and only the key can do that")
  void aKeyCreatesALogin() throws Exception {
    Answer registered =
        send(
            "POST",
            "/admin/companies",
            null,
            ADMIN,
            "{\"cnpj\": \"11.222.333/0001-81\", \"primaryCnae\": \"6201-5/01\", \"state\":"
                + " \"SP\"}");
    String key = registered.body().path("apiKey").asText();
    String login = "{\"email\": \"a@empresa.com.br\", \"password\": \"" + PASSWORD + "\"}";

    Answer created = send("PUT", "/company/login", null, key, login);

    assertThat(created.status()).isEqualTo(200);
    String cookie = login("a@empresa.com.br", PASSWORD).cookie();
    assertThat(send("GET", "/company", cookie, null, null).status()).isEqualTo(200);
    assertThat(send("PUT", "/company/login", cookie, null, login).status()).isEqualTo(403);
    signUp("22.333.444/0001-91", "outra@empresa.com.br");
    assertThat(
            send(
                    "PUT",
                    "/company/login",
                    null,
                    key,
                    "{\"email\": \"outra@empresa.com.br\", \"password\": \"" + PASSWORD + "\"}")
                .code())
        .isEqualTo("email_taken");
  }

  @Test
  @DisplayName(
      "a login set with the key replaces the one before, so a leaked key leaves nothing behind")
  void aKeyReplacesTheLogin() throws Exception {
    String key =
        send(
                "POST",
                "/admin/companies",
                null,
                ADMIN,
                "{\"cnpj\": \"11.222.333/0001-81\", \"primaryCnae\": \"62\", \"state\": \"SP\"}")
            .body()
            .path("apiKey")
            .asText();
    String body = "{\"email\": \"%s\", \"password\": \"" + PASSWORD + "\"}";
    send("PUT", "/company/login", null, key, body.formatted("intruso@x.com.br"));
    String intruder = login("intruso@x.com.br", PASSWORD).cookie();

    send("PUT", "/company/login", null, key, body.formatted("dona@empresa.com.br"));

    assertThat(send("GET", "/company", intruder, null, null).status()).isEqualTo(401);
    assertThat(login("intruso@x.com.br", PASSWORD).status()).isEqualTo(401);
    assertThat(login("dona@empresa.com.br", PASSWORD).status()).isEqualTo(200);
  }

  @Test
  @DisplayName("the session endpoint says who is signed in, or nobody, and what is on offer")
  void theSessionEndpoint() throws Exception {
    Answer nobody = send("GET", "/auth/session", null, null, null);
    assertThat(nobody.status()).isEqualTo(200);
    assertThat(nobody.body().path("session").isNull()).isTrue();
    assertThat(nobody.body().path("signUp").asBoolean()).isTrue();
    assertThat(nobody.body().path("operatorSetup").asBoolean()).isTrue();

    String cookie = signUp("11.222.333/0001-81", "a@empresa.com.br").cookie();
    assertThat(
            send("GET", "/auth/session", cookie, null, null)
                .body()
                .path("session")
                .path("email")
                .asText())
        .isEqualTo("a@empresa.com.br");
  }

  @Test
  @DisplayName("an expired session is no session")
  void sessionsExpire() throws Exception {
    String cookie = signUp("11.222.333/0001-81", "a@empresa.com.br").cookie();
    jdbc.sql(
            "UPDATE account_session SET created_at = now() - interval '31 days',"
                + " expires_at = now() - interval '1 day'")
        .update();

    assertThat(send("GET", "/company", cookie, null, null).status()).isEqualTo(401);
  }

  @Test
  @DisplayName("neither the password nor the session token is stored")
  void secretsAreNotStored() throws Exception {
    String cookie = signUp("11.222.333/0001-81", "a@empresa.com.br").cookie();
    String token = cookie.substring(cookie.indexOf('=') + 1);

    assertThat(jdbc.sql("SELECT password_hash FROM account").query(String.class).single())
        .startsWith("pbkdf2-sha512$")
        .doesNotContain(PASSWORD);
    assertThat(jdbc.sql("SELECT token_hash FROM account_session").query(String.class).single())
        .isNotEqualTo(token);
  }

  @Test
  @DisplayName("a missing field or a short password is a 400, not a 500")
  void invalidInput() throws Exception {
    assertThat(send("POST", "/auth/sign-up", null, null, "{}").status()).isEqualTo(400);
    assertThat(send("POST", "/auth/login", null, null, "{}").status()).isEqualTo(401);
    assertThat(operator(ADMIN, "op@radar.com.br", "curta").status()).isEqualTo(400);
  }
}
