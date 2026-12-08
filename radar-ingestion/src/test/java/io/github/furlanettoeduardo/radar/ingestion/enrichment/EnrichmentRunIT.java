package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.github.furlanettoeduardo.radar.domain.ProcurementBuilder.aProcurement;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import io.github.furlanettoeduardo.radar.ingestion.persistence.JdbcEnrichmentRepository;
import io.github.furlanettoeduardo.radar.ingestion.persistence.JdbcProcurementRepository;
import io.github.furlanettoeduardo.radar.ingestion.persistence.SchemaFixture;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Enrichment end to end: the real context, the real schema, a stubbed model provider.
 *
 * <p>What the unit tests cannot show: that the beans are wired to one another rather than to fakes,
 * that the candidates query and the cache agree about which texts are done, and that the call is
 * counted in the same database the ceiling reads.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
@DisplayName("an enrichment run, end to end")
class EnrichmentRunIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @RegisterExtension
  static final WireMockExtension API =
      WireMockExtension.newInstance().options(options().dynamicPort()).build();

  private static final String TEXT = "Aquisição de notebooks para a rede municipal de ensino";

  @BeforeAll
  static void applyTheRealMigrations() {
    SchemaFixture.migrated(POSTGRES);
  }

  @DynamicPropertySource
  static void wire(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("radar.consumer.enabled", () -> "false");
    registry.add("radar.enrichment.enabled", () -> "true");
    registry.add("radar.enrichment.api-key", () -> "gsk-test");
    registry.add("radar.enrichment.base-url", API::baseUrl);
    registry.add("radar.enrichment.max-retries", () -> "0");
  }

  @Autowired private EnrichmentJob job;
  @Autowired private JdbcClient jdbc;

  @Test
  @DisplayName("a pending procurement is classified, kept by its text, and its call is counted")
  void aPendingProcurementIsClassifiedAndKept() {
    Procurement open =
        aProcurement()
            .describing(TEXT)
            .openingAt(Instant.now().minus(1, ChronoUnit.DAYS))
            .closingAt(Instant.now().plus(10, ChronoUnit.DAYS))
            .build();
    new JdbcProcurementRepository(jdbc).insertIfAbsent(open);
    API.stubFor(
        post(urlPathEqualTo("/chat/completions"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {
                          "id": "chatcmpl-01", "object": "chat.completion",
                          "model": "openai/gpt-oss-20b",
                          "choices": [{"index": 0, "finish_reason": "stop",
                            "message": {"role": "assistant",
                              "content": "{\\"segment\\": \\"IT_HARDWARE\\", \\"confidence\\": 0.95}"}}],
                          "usage": {"prompt_tokens": 600, "completion_tokens": 30}
                        }
                        """)));

    EnrichmentReport report = job.run();

    assertThat(report.classified()).isEqualTo(1);
    assertThat(
            new JdbcEnrichmentRepository(jdbc)
                .find(EnrichmentKey.of(TEXT, ChatCompletionsEnrichmentProvider.PROMPT_VERSION)))
        .hasValueSatisfying(
            kept -> assertThat(kept.segment()).isEqualTo(ProcurementSegment.IT_HARDWARE));
    assertThat(jdbc.sql("SELECT count(*) FROM enrichment_call").query(Integer.class).single())
        .isEqualTo(1);
    assertThat(job.run().considered())
        .as("a text already classified is no longer a candidate")
        .isZero();
  }
}
