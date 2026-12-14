package io.github.furlanettoeduardo.radar.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.furlanettoeduardo.radar.api.matching.MatchingJob;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Notifications switched on, end to end: a company sets an address, matching finds it something,
 * and one digest arrives at a real SMTP server. Then a second run finds nothing new to say.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "radar.admin-token=admin-secret-of-at-least-thirty-two-chars",
      "radar.matching.cron=-",
      "radar.notifications.enabled=true",
      "radar.notifications.cron=-",
      "radar.notifications.from=radar@radar.example.com.br",
      "radar.notifications.console-url=https://radar.example.com.br/",
      "radar.notifications.smtp.start-tls=false"
    })
@Testcontainers
@DisplayName("notification journey")
class NotificationJourneyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @Container
  static final GenericContainer<?> MAILPIT =
      new GenericContainer<>("axllent/mailpit:v1.21").withExposedPorts(1025, 8025);

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ADMIN = "admin-secret-of-at-least-thirty-two-chars";

  @DynamicPropertySource
  static void smtp(DynamicPropertyRegistry registry) {
    registry.add("radar.notifications.smtp.host", MAILPIT::getHost);
    registry.add("radar.notifications.smtp.port", () -> MAILPIT.getMappedPort(1025));
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  @Autowired private MatchingJob matching;
  @Autowired private NotificationJob notifications;

  private JsonNode call(HttpMethod method, String path, String token, String body)
      throws Exception {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(token);
    String response =
        http.exchange(path, method, new HttpEntity<>(body, headers), String.class).getBody();
    return JSON.readTree(response == null ? "null" : response);
  }

  @Test
  @DisplayName("one digest for what matched, and nothing the second time")
  void oneDigestThenSilence() throws Exception {
    String key =
        call(
                HttpMethod.POST,
                "/api/v1/admin/companies",
                ADMIN,
                "{\"cnpj\": \"11.222.333/0001-81\", \"primaryCnae\": \"6201-5/01\", \"state\":"
                    + " \"SP\"}")
            .path("apiKey")
            .asText();
    call(
        HttpMethod.POST,
        "/api/v1/profiles",
        key,
        "{\"keywords\": [\"notebooks\"], \"states\": [\"SP\"], \"minimumScore\": 30}");
    call(
        HttpMethod.PUT,
        "/api/v1/company/notifications",
        key,
        "{\"email\": \"compras@cliente.com.br\"}");
    Instant now = Instant.now();
    jdbc.sql(
            """
            INSERT INTO procurement (
              control_number, object_description, state, estimated_value, modality_code,
              modality_name, published_at, proposal_opens_at, proposal_closes_at,
              source_payload_hash)
            VALUES ('44935278000126-1-000101/2026', 'Aquisição de notebooks para escolas', 'SP',
                    50000, 6, 'Pregão - Eletrônico', :opens, :opens, :closes, 'hash')
            """)
        .param("opens", now.minus(1, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC))
        .param("closes", now.plus(10, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC))
        .update();

    matching.run();
    NotificationReport first = notifications.run();
    NotificationReport second = notifications.run();

    assertThat(first.sent()).isEqualTo(1);
    assertThat(second.sent()).isZero();
    JsonNode messages = mailpit("/api/v1/messages").path("messages");
    assertThat(messages).hasSize(1);
    JsonNode message = messages.get(0);
    assertThat(message.path("To").get(0).path("Address").asText())
        .isEqualTo("compras@cliente.com.br");
    String text = mailpit("/api/v1/message/" + message.path("ID").asText()).path("Text").asText();
    assertThat(text)
        .contains("Aquisição de notebooks para escolas")
        .contains("https://pncp.gov.br/app/editais/44935278000126/2026/101")
        .contains("https://radar.example.com.br/");
  }

  private static JsonNode mailpit(String path) throws Exception {
    String base = "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create(base + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    return JSON.readTree(response.body());
  }
}
