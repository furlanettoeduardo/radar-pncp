package io.github.furlanettoeduardo.radar.api.notification;

import static io.github.furlanettoeduardo.radar.api.notification.Digests.digest;
import static io.github.furlanettoeduardo.radar.api.notification.Digests.entry;
import static io.github.furlanettoeduardo.radar.api.notification.Digests.number;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.DeliveryOutcome;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * A digest through a real SMTP server: Mailpit, the same one the local compose file runs, read back
 * through its API.
 */
@Testcontainers
@DisplayName("SMTP digest sender")
class SmtpDigestSenderIT {

  @Container
  static final GenericContainer<?> MAILPIT =
      new GenericContainer<>("axllent/mailpit:v1.21").withExposedPorts(1025, 8025);

  @Test
  @DisplayName("the digest arrives, from our address, to the company's, in UTF-8")
  void arrives() throws Exception {
    NotificationProperties.Smtp smtp =
        new NotificationProperties.Smtp(
            MAILPIT.getHost(), MAILPIT.getMappedPort(1025), "", "", false, false);
    SmtpDigestSender sender =
        new SmtpDigestSender(
            NotificationConfiguration.mailSender(smtp),
            new EmailAddress("radar@empresa.com.br"),
            URI.create("https://radar.example.com.br/"));

    DeliveryOutcome outcome =
        sender.send(
            digest(
                new CompanyId(UUID.randomUUID()),
                new EmailAddress("compras@cliente.com.br"),
                List.of(
                    entry(number(343), Optional.empty(), Instant.parse("2026-12-18T13:00:00Z"))),
                0));

    assertThat(outcome).isInstanceOf(DeliveryOutcome.Delivered.class);
    String api = "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
    JsonNode messages = get(api + "/api/v1/messages").path("messages");
    assertThat(messages).hasSize(1);
    JsonNode message = messages.get(0);
    assertThat(message.path("From").path("Address").asText()).isEqualTo("radar@empresa.com.br");
    assertThat(message.path("To").get(0).path("Address").asText())
        .isEqualTo("compras@cliente.com.br");
    assertThat(message.path("Subject").asText()).isEqualTo("Radar PNCP: 1 nova oportunidade");
    String text = get(api + "/api/v1/message/" + message.path("ID").asText()).path("Text").asText();
    assertThat(text)
        .contains("Aquisição de notebooks para a Secretaria de Educação")
        .contains("https://pncp.gov.br/app/editais/12345678000195/2026/343");
  }

  private static JsonNode get(String url) throws Exception {
    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create(url)).build(),
                HttpResponse.BodyHandlers.ofString());
    return new ObjectMapper().readTree(response.body());
  }
}
