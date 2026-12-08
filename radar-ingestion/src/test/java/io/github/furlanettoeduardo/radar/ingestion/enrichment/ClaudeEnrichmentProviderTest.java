package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentOutcome;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The model provider, against a stubbed Messages API.
 *
 * <p>Every way of not getting an answer is sorted into one of two piles here, and the piles are the
 * point: a decline is about the text and is remembered, so it is never paid for twice; an outage is
 * about the provider and is not, so the text is tried again once the provider is back.
 */
class ClaudeEnrichmentProviderTest {

  private static final String MESSAGES = "/v1/messages";
  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final String TEXT = "Contratacao de empresa para desenvolvimento de sistema web";

  @RegisterExtension
  static final WireMockExtension API =
      WireMockExtension.newInstance().options(options().dynamicPort()).build();

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private static EnrichmentProperties properties(String model) {
    return new EnrichmentProperties(
        true, model, "low", 2048, 200, 20, Duration.ofSeconds(5), 0, API.baseUrl(), "test-key");
  }

  private ClaudeEnrichmentProvider provider(String model) {
    return new ClaudeEnrichmentProvider(
        properties(model), Clock.fixed(NOW, ZoneOffset.UTC), meters, Duration.ofMillis(1));
  }

  private ClaudeEnrichmentProvider provider() {
    return provider("claude-opus-5-5");
  }

  private static String message(String text, String stopReason) {
    return """
    {
      "id": "msg_01",
      "type": "message",
      "role": "assistant",
      "model": "claude-opus-5-5",
      "content": [
        {"type": "thinking", "thinking": "", "signature": "sig"},
        {"type": "text", "text": %s}
      ],
      "stop_reason": "%s",
      "stop_sequence": null,
      "usage": {
        "input_tokens": 612,
        "output_tokens": 41,
        "cache_creation_input_tokens": 0,
        "cache_read_input_tokens": 0
      }
    }
    """
        .formatted(quoted(text), stopReason);
  }

  private static String quoted(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }

  private static void answers(String body) {
    API.stubFor(
        post(urlPathEqualTo(MESSAGES))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  private static void fails(int status, String type) {
    API.stubFor(
        post(urlPathEqualTo(MESSAGES))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"type": "error", "error": {"type": "%s", "message": "stubbed"}}
                        """
                            .formatted(type))));
  }

  // ------------------------------------------------------------------ answers

  @Test
  @DisplayName("an answer inside the vocabulary is a classification, stamped with model and time")
  void anAnswerInsideTheVocabularyIsAClassification() {
    answers(message("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn"));

    EnrichmentOutcome outcome = provider().classify(TEXT);

    assertThat(outcome)
        .isEqualTo(
            new EnrichmentOutcome.Classified(
                new Classification(
                    ProcurementSegment.IT_SERVICES, Confidence.of(0.92), "claude-opus-5-5", NOW)));
  }

  @Test
  @DisplayName("OTHER is a real answer, not a failure")
  void otherIsARealAnswer() {
    answers(message("{\"segment\": \"OTHER\", \"confidence\": 0.7}", "end_turn"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Classified.class);
  }

  @Test
  @DisplayName(
      "asks for the text alone, in the closed vocabulary, as structured output at low effort")
  void asksForTheTextInTheClosedVocabulary() {
    answers(message("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn"));

    provider().classify(TEXT);

    API.verify(
        postRequestedFor(urlPathEqualTo(MESSAGES))
            .withRequestBody(matchingJsonPath("$.model", equalTo("claude-opus-5-5")))
            .withRequestBody(matchingJsonPath("$.messages[0].content", containing(TEXT)))
            .withRequestBody(matchingJsonPath("$.output_config.effort", equalTo("low")))
            .withRequestBody(
                matchingJsonPath("$.output_config.format.type", equalTo("json_schema"))));
    var request = API.getAllServeEvents().getFirst().getRequest();
    assertThat(Arrays.stream(ProcurementSegment.values()).map(Enum::name))
        .allMatch(request.getBodyAsString()::contains);
    // The client chooses the header form; what matters is that the configured key is sent.
    assertThat(request.getHeaders().all().toString()).contains("test-key");
  }

  @Test
  @DisplayName("an Opus or Sonnet request carries the server side refusal fallback")
  void anOpusRequestCarriesTheRefusalFallback() {
    answers(message("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn"));

    provider().classify(TEXT);

    API.verify(
        postRequestedFor(urlPathEqualTo(MESSAGES))
            .withHeader("anthropic-beta", containing("server-side-fallback-2026-07-01"))
            .withRequestBody(matchingJsonPath("$.fallbacks", equalTo("default"))));
  }

  @Test
  @DisplayName("a Haiku request carries no fallback, because Haiku has none to fall back to")
  void aHaikuRequestCarriesNoFallback() {
    answers(message("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn"));

    provider("claude-haiku-5-5").classify(TEXT);

    String body = API.getAllServeEvents().getFirst().getRequest().getBodyAsString();
    assertThat(body).doesNotContain("fallbacks");
  }

  @Test
  @DisplayName("the tokens each call spent are counted, so the bill can be read off the metrics")
  void tokensAreCounted() {
    answers(message("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn"));

    provider().classify(TEXT);

    assertThat(meters.get("radar.enrichment.tokens").tag("kind", "input").counter().count())
        .isEqualTo(612.0);
    assertThat(meters.get("radar.enrichment.tokens").tag("kind", "output").counter().count())
        .isEqualTo(41.0);
  }

  @Test
  @DisplayName("cached prompt tokens are counted apart, since they are billed apart")
  void cachedTokensAreCountedApart() {
    answers(
        message("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn")
            .replace("\"cache_creation_input_tokens\": 0", "\"cache_creation_input_tokens\": 7")
            .replace("\"cache_read_input_tokens\": 0", "\"cache_read_input_tokens\": 500"));

    provider().classify(TEXT);

    assertThat(meters.get("radar.enrichment.tokens").tag("kind", "cache_read").counter().count())
        .isEqualTo(500.0);
    assertThat(meters.get("radar.enrichment.tokens").tag("kind", "cache_write").counter().count())
        .isEqualTo(7.0);
  }

  // ------------------------------------------------------------------ declines

  @Test
  @DisplayName("an answer that is all thinking and no text is a failure")
  void anAnswerWithNoTextIsAFailure() {
    answers(
        """
        {
          "id": "msg_01", "type": "message", "role": "assistant", "model": "claude-opus-5-5",
          "content": [{"type": "thinking", "thinking": "", "signature": "sig"}],
          "stop_reason": "end_turn", "stop_sequence": null,
          "usage": {"input_tokens": 600, "output_tokens": 30}
        }
        """);

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  @Test
  @DisplayName("a refusal is a decline: asking again would pay for the same refusal")
  void aRefusalIsADecline() {
    answers(message("", "refusal"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Declined.class);
  }

  @Test
  @DisplayName(
      "an answer cut off by the token limit is a failure, since our limit may be the cause")
  void aTruncatedAnswerIsAFailure() {
    answers(message("{\"segment\": \"IT_SERV", "max_tokens"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "not json at all",
        "{\"segment\": \"GARDENING\", \"confidence\": 0.9}",
        "{\"segment\": \"IT_SERVICES\", \"confidence\": 1.5}",
        "{\"segment\": \"IT_SERVICES\"}"
      })
  @DisplayName("an answer outside the vocabulary or the range is a failure, never a guess")
  void anUnusableAnswerIsAFailure(String text) {
    answers(message(text, "end_turn"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  // ------------------------------------------------------------------ outages

  @ParameterizedTest
  @ValueSource(ints = {429, 500, 529})
  @DisplayName(
      "a rate limit, an overload or a server error is an outage, not a verdict on the text")
  void aProviderFailureIsAnOutage(int status) {
    fails(status, status == 429 ? "rate_limit_error" : "overloaded_error");

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403, 404})
  @DisplayName("a wrong key, permission or model id is our fault, never the text's: an outage")
  void aConfigurationFaultIsAnOutage(int status) {
    fails(status, "authentication_error");

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 413, 422})
  @DisplayName(
      "a request rejected for its content may be the text: a failure, counted, not an outage")
  void aRejectedRequestIsAFailure(int status) {
    fails(status, "invalid_request_error");

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  @Test
  @DisplayName("a reply that is not a message at all is the provider's fault: an outage")
  void aReplyThatIsNotAMessageIsAnOutage() {
    answers("{\"unexpected\": true}");

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @Test
  @DisplayName("an overload is asked again, and an answer on the retry is an answer")
  void anOverloadIsRetried() {
    API.stubFor(
        post(urlPathEqualTo(MESSAGES))
            .inScenario("overloaded once")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(529))
            .willSetStateTo("recovered"));
    API.stubFor(
        post(urlPathEqualTo(MESSAGES))
            .inScenario("overloaded once")
            .whenScenarioStateIs("recovered")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        message(
                            "{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "end_turn"))));
    ClaudeEnrichmentProvider retrying =
        new ClaudeEnrichmentProvider(
            new EnrichmentProperties(
                true,
                "claude-opus-5-5",
                "low",
                2048,
                200,
                20,
                Duration.ofSeconds(5),
                1,
                API.baseUrl(),
                "test-key"),
            Clock.fixed(NOW, ZoneOffset.UTC),
            meters,
            Duration.ofMillis(1));

    assertThat(retrying.classify(TEXT)).isInstanceOf(EnrichmentOutcome.Classified.class);
    API.verify(2, postRequestedFor(urlPathEqualTo(MESSAGES)));
  }

  @Test
  @DisplayName("a request rejected for its content is not asked again")
  void aRejectedRequestIsNotRetried() {
    fails(400, "invalid_request_error");
    ClaudeEnrichmentProvider retrying =
        new ClaudeEnrichmentProvider(
            new EnrichmentProperties(
                true,
                "claude-opus-5-5",
                "low",
                2048,
                200,
                20,
                Duration.ofSeconds(5),
                2,
                API.baseUrl(),
                "test-key"),
            Clock.fixed(NOW, ZoneOffset.UTC),
            meters,
            Duration.ofMillis(1));

    retrying.classify(TEXT);

    API.verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)));
  }

  @Test
  @DisplayName("without a key the provider refuses to exist")
  void withoutAKeyThereIsNoProvider() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                new ClaudeEnrichmentProvider(
                    new EnrichmentProperties(
                        true,
                        "claude-opus-5-5",
                        "low",
                        2048,
                        200,
                        20,
                        Duration.ofSeconds(5),
                        0,
                        API.baseUrl(),
                        ""),
                    Clock.systemUTC(),
                    meters))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("a connection that breaks is an outage")
  void aBrokenConnectionIsAnOutage() {
    API.stubFor(
        post(urlPathEqualTo(MESSAGES))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }
}
