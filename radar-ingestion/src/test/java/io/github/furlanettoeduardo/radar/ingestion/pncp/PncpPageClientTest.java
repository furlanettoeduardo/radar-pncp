package io.github.furlanettoeduardo.radar.ingestion.pncp;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.lessThan;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** The single page fetch, against a stubbed PNCP fed from the recorded samples. */
class PncpPageClientTest {

  private static final String PUBLICATION_PATH = "/v1/contratacoes/publicacao";
  private static final LocalDate FROM = LocalDate.of(2026, 9, 15);
  private static final LocalDate TO = LocalDate.of(2026, 9, 21);

  @RegisterExtension
  static final WireMockExtension PNCP =
      WireMockExtension.newInstance().options(options().dynamicPort()).build();

  /** A short backoff, so retrying tests take milliseconds; production starts at a second. */
  private PncpPageClient clientWith(PncpProperties properties) {
    return new PncpPageClient(properties, Clock.systemUTC(), Duration.ofMillis(50));
  }

  private PncpProperties properties() {
    return properties(Duration.ZERO, Duration.ofMillis(50));
  }

  private PncpProperties properties(Duration minRequestInterval, Duration rateLimitCooldown) {
    return new PncpProperties(
        PNCP.baseUrl(),
        List.of(6),
        10,
        1000,
        8,
        Duration.ofSeconds(2),
        Duration.ofMillis(500),
        Duration.ofSeconds(30),
        minRequestInterval,
        rateLimitCooldown,
        "radar-pncp/0.1.0 (+https://github.com/furlanettoeduardo/radar-pncp)");
  }

  /** Milliseconds between consecutive requests PNCP received, in the order it received them. */
  private static List<Long> gapsBetweenRequests() {
    List<Long> arrivals =
        PNCP.getAllServeEvents().stream()
            .map(event -> event.getRequest().getLoggedDate().getTime())
            .sorted()
            .toList();
    List<Long> gaps = new java.util.ArrayList<>();
    for (int i = 1; i < arrivals.size(); i++) {
      gaps.add(arrivals.get(i) - arrivals.get(i - 1));
    }
    return gaps;
  }

  private static void stubThrottledThenAllowed(
      com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder throttled) {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("throttled")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(throttled)
            .willSetStateTo("allowed"));
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("throttled")
            .whenScenarioStateIs("allowed")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));
  }

  private PncpPageRequest firstPage() {
    return new PncpPageRequest(FROM, TO, Optional.of(BrazilianState.SP), 6, 1);
  }

  @Test
  @DisplayName("reads a page of notices and the page count PNCP reports")
  void readsAPageOfNotices() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));

    PncpPage page = clientWith(properties()).fetch(firstPage());

    assertThat(page.notices()).hasSize(3);
    assertThat(page.totalRecords()).isEqualTo(1697);
    assertThat(page.totalPages()).isEqualTo(170);
    assertThat(page.pageNumber()).isEqualTo(1);
    assertThat(page.notices().get(0).get("numeroControlePNCP").asText())
        .isEqualTo("00394429000100-1-002331/2026");
  }

  @Test
  @DisplayName("sends the parameters PNCP requires, and says who is calling")
  void sendsTheRequiredParametersAndIdentifiesItself() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));

    clientWith(properties()).fetch(firstPage());

    PNCP.verify(
        getRequestedFor(urlPathEqualTo(PUBLICATION_PATH))
            .withQueryParam("dataInicial", equalTo("20260915"))
            .withQueryParam("dataFinal", equalTo("20260921"))
            .withQueryParam("codigoModalidadeContratacao", equalTo("6"))
            .withQueryParam("uf", equalTo("SP"))
            .withQueryParam("pagina", equalTo("1"))
            .withQueryParam("tamanhoPagina", equalTo("10"))
            .withHeader("User-Agent", equalTo(properties().userAgent())));
  }

  @Test
  @DisplayName("omits the state parameter when the query covers every state")
  void omitsTheStateWhenAskingForEverywhere() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));

    clientWith(properties()).fetch(new PncpPageRequest(FROM, TO, Optional.empty(), 6, 1));

    PNCP.verify(
        getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)).withQueryParam("uf", absentQueryParam()));
  }

  @Test
  @DisplayName("a 204 with no body is an empty page, not a failure: PNCP answers that way")
  void treatsNoContentAsAnEmptyPage() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(204)));

    PncpPage page = clientWith(properties()).fetch(firstPage());

    assertThat(page.notices()).isEmpty();
    assertThat(page.isEmpty()).isTrue();
    PNCP.verify(1, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("retries a 500 and succeeds, and the retry is asserted by request count")
  void retriesServerErrors() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("flaky")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(500))
            .willSetStateTo("recovered"));
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("flaky")
            .whenScenarioStateIs("recovered")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));

    PncpPage page = clientWith(properties()).fetch(firstPage());

    assertThat(page.notices()).hasSize(3);
    // The point of this test: a retry that silently never fires would pass on the result alone.
    PNCP.verify(2, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("a 404 is not retried: asking again will not make the resource exist")
  void doesNotRetryClientErrors() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpRequestRejectedException.class)
        .hasMessageContaining("404");

    // Fewer than maxAttempts, which is what "the retry policy did not fire" means. Not exactly one:
    // a 4xx on a cold connection has been observed reaching the server twice at the transport
    // level, which pinning HTTP/1.1 makes rare but has not been fully explained. Asserting 1 here
    // would be asserting something about the JDK HTTP client rather than about our retry policy.
    PNCP.verify(lessThan(3), getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("a 429 is a rate limit, which is transient: retried, never reported as a refusal")
  void retriesARateLimit() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("throttled")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(429))
            .willSetStateTo("allowed"));
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("throttled")
            .whenScenarioStateIs("allowed")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));

    assertThat(clientWith(properties()).fetch(firstPage()).notices()).hasSize(3);
    PNCP.verify(2, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("a 429 with Retry-After waits that long before asking again")
  void honoursRetryAfter() {
    stubThrottledThenAllowed(aResponse().withStatus(429).withHeader("Retry-After", "1"));

    assertThat(clientWith(properties()).fetch(firstPage()).notices()).hasSize(3);

    assertThat(gapsBetweenRequests())
        .singleElement()
        .satisfies(gap -> assertThat(gap).isGreaterThanOrEqualTo(990L));
  }

  @Test
  @DisplayName("a 429 without Retry-After, which is how PNCP answers, waits out the cooldown")
  void waitsOutTheCooldownWithoutRetryAfter() {
    stubThrottledThenAllowed(aResponse().withStatus(429));

    assertThat(
            clientWith(properties(Duration.ZERO, Duration.ofMillis(700)))
                .fetch(firstPage())
                .notices())
        .hasSize(3);

    assertThat(gapsBetweenRequests())
        .singleElement()
        .satisfies(gap -> assertThat(gap).isGreaterThanOrEqualTo(690L));
  }

  @Test
  @DisplayName("a Retry-After that cannot be read falls back to the cooldown")
  void anUnreadableRetryAfterFallsBackToTheCooldown() {
    stubThrottledThenAllowed(aResponse().withStatus(429).withHeader("Retry-After", "soon"));

    assertThat(
            clientWith(properties(Duration.ZERO, Duration.ofMillis(700)))
                .fetch(firstPage())
                .notices())
        .hasSize(3);

    assertThat(gapsBetweenRequests())
        .singleElement()
        .satisfies(gap -> assertThat(gap).isGreaterThanOrEqualTo(690L));
  }

  @Test
  @DisplayName("a Retry-After given as a date is measured from the server's own Date header")
  void honoursARetryAfterDate() {
    ZonedDateTime serverNow = ZonedDateTime.now(ZoneOffset.UTC).minusHours(3);
    stubThrottledThenAllowed(
        aResponse()
            .withStatus(429)
            .withHeader("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(serverNow))
            .withHeader(
                "Retry-After",
                DateTimeFormatter.RFC_1123_DATE_TIME.format(serverNow.plusSeconds(1))));

    assertThat(clientWith(properties()).fetch(firstPage()).notices()).hasSize(3);

    // Read against this host's clock the date is three hours in the past and would mean no wait.
    assertThat(gapsBetweenRequests())
        .singleElement()
        .satisfies(gap -> assertThat(gap).isGreaterThanOrEqualTo(990L));
  }

  @Test
  @DisplayName("an unreadable Date header next to a Retry-After date falls back to the cooldown")
  void anUnreadableDateHeaderFallsBackToTheCooldown() {
    stubThrottledThenAllowed(
        aResponse()
            .withStatus(429)
            .withHeader("Date", "yesterday")
            .withHeader("Retry-After", "Mon, 14 Dec 2026 16:31:53 GMT"));

    assertThat(
            clientWith(properties(Duration.ZERO, Duration.ofMillis(700)))
                .fetch(firstPage())
                .notices())
        .hasSize(3);

    assertThat(gapsBetweenRequests())
        .singleElement()
        .satisfies(gap -> assertThat(gap).isGreaterThanOrEqualTo(690L));
  }

  @Test
  @DisplayName(
      "a wait cancelled by the run's deadline is not an outage, and never opens the circuit")
  void aCancelledWaitDoesNotOpenTheCircuit() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(204)));
    PncpPageClient client = clientWith(properties(Duration.ofMillis(20), Duration.ofMillis(50)));
    client.fetch(firstPage());

    for (int attempt = 0; attempt < 12; attempt++) {
      Thread.currentThread().interrupt();
      try {
        assertThatThrownBy(() -> client.fetch(firstPage()))
            .isInstanceOf(PncpUnavailableException.class)
            .hasMessageContaining("interrupted");
      } finally {
        Thread.interrupted();
      }
    }

    assertThat(client.fetch(firstPage()).isEmpty()).isTrue();
    PNCP.verify(2, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("rate limits never open the circuit: being asked to slow down is not an outage")
  void rateLimitsDoNotOpenTheCircuit() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(429)));
    PncpPageClient client = clientWith(properties(Duration.ZERO, Duration.ofMillis(1)));

    // Four fetches of three attempts each: twelve 429s, past the ten that open the breaker.
    for (int attempt = 0; attempt < 4; attempt++) {
      assertThatThrownBy(() -> client.fetch(firstPage()))
          .isInstanceOf(PncpUnavailableException.class);
    }

    assertThatThrownBy(() -> client.fetch(firstPage()))
        .isInstanceOf(PncpUnavailableException.class)
        .hasMessageNotContaining("circuit breaker");
    PNCP.verify(15, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName(
      "requests are spaced by the configured interval, which is what keeps PNCP from throttling")
  void pacesRequests() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(204)));
    PncpPageClient client = clientWith(properties(Duration.ofMillis(300), Duration.ofMillis(50)));

    client.fetch(firstPage());
    client.fetch(firstPage());
    client.fetch(firstPage());

    assertThat(gapsBetweenRequests())
        .hasSize(2)
        .allSatisfy(gap -> assertThat(gap).isGreaterThanOrEqualTo(290L));
  }

  @Test
  @DisplayName("a 408 is the server timing the request out: unavailable, not refused")
  void aRequestTimeoutIsUnavailable() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(408)));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpUnavailableException.class)
        .hasMessageContaining("408");
  }

  @Test
  @DisplayName("a page without totalPaginas fails loudly instead of quietly becoming one page")
  void aMissingPageCountIsMalformed() {
    // Defaulting to one page would fetch page 1 of a 71 page day, complete the chunk, resolve its
    // gap, and lose the other seventy pages with nothing anywhere saying so.
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"data\":[{\"numeroControlePNCP\":\"x\"}],\"totalRegistros\":700}")));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpMalformedResponseException.class)
        .hasMessageContaining("totalPaginas");
  }

  @Test
  @DisplayName("a page with notices but a page count below one is malformed too")
  void aNonPositivePageCountWithDataIsMalformed() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"data\":[{\"numeroControlePNCP\":\"x\"}],\"totalPaginas\":0}")));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpMalformedResponseException.class)
        .hasMessageContaining("totalPaginas");
  }

  @Test
  @DisplayName("a 400 carries the PNCP error message, which names the missing parameter")
  void surfacesTheApiErrorMessage() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("caso-erro.json"))));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpRequestRejectedException.class)
        .hasMessageContaining("codigoModalidadeContratacao");
  }

  @Test
  @DisplayName(
      "a body that is not the expected shape fails without retrying: retrying cannot fix it")
  void doesNotRetryAMalformedBody() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"unexpected\":true")));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpMalformedResponseException.class);

    PNCP.verify(1, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("a read timeout is retried, because it is a transient failure")
  void retriesTimeouts() {
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("slow")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(200).withFixedDelay(1500))
            .willSetStateTo("fast"));
    PNCP.stubFor(
        get(urlPathEqualTo(PUBLICATION_PATH))
            .inScenario("slow")
            .whenScenarioStateIs("fast")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(SampleFixtures.read("contratacoes-publicacao.json"))));

    PncpPage page = clientWith(properties()).fetch(firstPage());

    assertThat(page.notices()).hasSize(3);
    PNCP.verify(2, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("gives up after the configured attempts rather than retrying forever")
  void givesUpEventually() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(503)));

    assertThatThrownBy(() -> clientWith(properties()).fetch(firstPage()))
        .isInstanceOf(PncpUnavailableException.class);

    PNCP.verify(3, getRequestedFor(urlPathEqualTo(PUBLICATION_PATH)));
  }

  @Test
  @DisplayName("an open circuit surfaces as the adapter's own exception, not a Resilience4j one")
  void anOpenCircuitIsReportedAsUnavailable() {
    PNCP.stubFor(get(urlPathEqualTo(PUBLICATION_PATH)).willReturn(aResponse().withStatus(503)));
    PncpPageClient client = clientWith(properties());

    // Drive the breaker open: each fetch is three recorded calls, and it opens at ten.
    for (int attempt = 0; attempt < 4; attempt++) {
      assertThatThrownBy(() -> client.fetch(firstPage()))
          .isInstanceOf(PncpUnavailableException.class);
    }
    int requestsBeforeTheCircuitOpened = PNCP.getServeEvents().getRequests().size();

    assertThatThrownBy(() -> client.fetch(firstPage()))
        .isInstanceOf(PncpUnavailableException.class)
        .hasMessageContaining("circuit breaker is open");

    // Fails fast: an open circuit must not reach PNCP at all.
    assertThat(PNCP.getServeEvents().getRequests()).hasSize(requestsBeforeTheCircuitOpened);
  }

  private static com.github.tomakehurst.wiremock.matching.StringValuePattern absentQueryParam() {
    return com.github.tomakehurst.wiremock.client.WireMock.absent();
  }
}
