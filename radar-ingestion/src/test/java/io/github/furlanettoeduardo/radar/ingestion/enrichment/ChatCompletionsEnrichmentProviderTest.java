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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * The model provider, against a stubbed OpenAI-compatible chat completions API: Groq's in
 * production, Ollama's on a developer's machine. Same wire format, same piles.
 *
 * <p>A decline is about the text and is remembered. A failure may be the text or this service's own
 * configuration, so it is counted. An outage is about the provider and is not held against the text
 * at all.
 */
class ChatCompletionsEnrichmentProviderTest {

  private static final String COMPLETIONS = "/chat/completions";
  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final String TEXT = "Contratacao de empresa para desenvolvimento de sistema web";
  private static final String MODEL = "openai/gpt-oss-20b";

  @RegisterExtension
  static final WireMockExtension API =
      WireMockExtension.newInstance().options(options().dynamicPort()).build();

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private static EnrichmentProperties properties(
      String responseFormat, String reasoningEffort, int retries, String apiKey) {
    return new EnrichmentProperties(
        true,
        MODEL,
        2048,
        200,
        20,
        Duration.ofSeconds(5),
        retries,
        API.baseUrl(),
        apiKey,
        responseFormat,
        reasoningEffort);
  }

  private ChatCompletionsEnrichmentProvider provider(EnrichmentProperties properties) {
    return new ChatCompletionsEnrichmentProvider(
        properties, Clock.fixed(NOW, ZoneOffset.UTC), meters, Duration.ofMillis(1));
  }

  private ChatCompletionsEnrichmentProvider provider() {
    return provider(properties("json_schema", "low", 0, "gsk-test"));
  }

  private static String completion(String content, String finishReason) {
    return """
    {
      "id": "chatcmpl-01",
      "object": "chat.completion",
      "model": "%s",
      "choices": [{
        "index": 0,
        "message": {"role": "assistant", "content": %s},
        "finish_reason": "%s"
      }],
      "usage": {"prompt_tokens": 612, "completion_tokens": 41, "total_tokens": 653}
    }
    """
        .formatted(MODEL, quoted(content), finishReason);
  }

  private static String quoted(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }

  private static void answers(String body) {
    API.stubFor(
        post(urlPathEqualTo(COMPLETIONS))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  private static void fails(int status) {
    API.stubFor(
        post(urlPathEqualTo(COMPLETIONS))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\": {\"message\": \"stubbed\", \"type\": \"x\"}}")));
  }

  // ------------------------------------------------------------------ answers

  @Test
  @DisplayName("an answer inside the vocabulary is a classification, stamped with model and time")
  void anAnswerInsideTheVocabularyIsAClassification() {
    answers(completion("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "stop"));

    assertThat(provider().classify(TEXT))
        .isEqualTo(
            new EnrichmentOutcome.Classified(
                new Classification(
                    ProcurementSegment.IT_SERVICES, Confidence.of(0.92), MODEL, NOW)));
  }

  @Test
  @DisplayName("OTHER is a real answer, not a failure")
  void otherIsARealAnswer() {
    answers(completion("{\"segment\": \"OTHER\", \"confidence\": 0.7}", "stop"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Classified.class);
  }

  @Test
  @DisplayName("asks for the text alone, in the closed vocabulary, as a strict JSON schema")
  void asksForTheTextInTheClosedVocabulary() {
    answers(completion("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "stop"));

    provider().classify(TEXT);

    API.verify(
        postRequestedFor(urlPathEqualTo(COMPLETIONS))
            .withHeader("Authorization", equalTo("Bearer gsk-test"))
            .withRequestBody(matchingJsonPath("$.model", equalTo(MODEL)))
            .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("system")))
            .withRequestBody(matchingJsonPath("$.messages[1].content", containing(TEXT)))
            .withRequestBody(matchingJsonPath("$.response_format.type", equalTo("json_schema")))
            .withRequestBody(
                matchingJsonPath("$.response_format.json_schema.strict", equalTo("true")))
            .withRequestBody(matchingJsonPath("$.reasoning_effort", equalTo("low")))
            .withRequestBody(matchingJsonPath("$.temperature", equalTo("0"))));
    String body = API.getAllServeEvents().getFirst().getRequest().getBodyAsString();
    assertThat(Arrays.stream(ProcurementSegment.values()).map(Enum::name)).allMatch(body::contains);
  }

  @Test
  @DisplayName("for a local model, JSON mode instead of a schema, no reasoning effort, no key")
  void aLocalModelGetsJsonModeAndNoKey() {
    answers(completion("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "stop"));

    provider(properties("json_object", "", 0, "")).classify(TEXT);

    var request = API.getAllServeEvents().getFirst().getRequest();
    assertThat(request.getBodyAsString())
        .contains("\"json_object\"")
        .doesNotContain("reasoning_effort")
        .doesNotContain("json_schema");
    assertThat(request.containsHeader("Authorization")).isFalse();
  }

  @Test
  @DisplayName("the tokens each call spent are counted, so the bill can be read off the metrics")
  void tokensAreCounted() {
    answers(completion("{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "stop"));

    provider().classify(TEXT);

    assertThat(meters.get("radar.enrichment.tokens").tag("kind", "input").counter().count())
        .isEqualTo(612.0);
    assertThat(meters.get("radar.enrichment.tokens").tag("kind", "output").counter().count())
        .isEqualTo(41.0);
  }

  // ------------------------------------------------------------------ declines and failures

  @Test
  @DisplayName(
      "an answer the provider filtered for content is a decline: it will be filtered again")
  void aFilteredAnswerIsADecline() {
    answers(completion("", "content_filter"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Declined.class);
  }

  @Test
  @DisplayName(
      "an answer cut off by the token limit is a failure, since our limit may be the cause")
  void aTruncatedAnswerIsAFailure() {
    answers(completion("{\"segment\": \"IT_SERV", "length"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "not json at all",
        "{\"segment\": \"GARDENING\", \"confidence\": 0.9}",
        "{\"segment\": \"IT_SERVICES\", \"confidence\": 1.5}",
        "{\"segment\": \"IT_SERVICES\"}",
        ""
      })
  @DisplayName("an answer outside the vocabulary or the range is a failure, never a guess")
  void anUnusableAnswerIsAFailure(String content) {
    answers(completion(content, "stop"));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  @Test
  @DisplayName("a reply with no choice in it is a failure")
  void aReplyWithNoChoiceIsAFailure() {
    answers(
        """
        {"id": "x", "model": "m", "choices": [], "usage": {"prompt_tokens": 1}}
        """);

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  // ------------------------------------------------------------------ outages

  @ParameterizedTest
  @ValueSource(ints = {429, 500, 503})
  @DisplayName("a rate limit or a server error is an outage, not a verdict on the text")
  void aProviderFailureIsAnOutage(int status) {
    fails(status);

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403, 404})
  @DisplayName("a wrong key, permission or model id is our fault, never the text's: an outage")
  void aConfigurationFaultIsAnOutage(int status) {
    fails(status);

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 413, 422})
  @DisplayName("a request rejected for its content may be the text: a failure, counted")
  void aRejectedRequestIsAFailure(int status) {
    fails(status);

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Failed.class);
  }

  @Test
  @DisplayName("a reply that is not a completion at all is the provider's fault: an outage")
  void aReplyThatIsNotACompletionIsAnOutage() {
    answers("{\"unexpected\": true}");

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @Test
  @DisplayName("a rate limit is asked again, and an answer on the retry is an answer")
  void aRateLimitIsRetried() {
    API.stubFor(
        post(urlPathEqualTo(COMPLETIONS))
            .inScenario("limited once")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(429).withHeader("retry-after", "1"))
            .willSetStateTo("recovered"));
    API.stubFor(
        post(urlPathEqualTo(COMPLETIONS))
            .inScenario("limited once")
            .whenScenarioStateIs("recovered")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        completion(
                            "{\"segment\": \"IT_SERVICES\", \"confidence\": 0.92}", "stop"))));

    assertThat(provider(properties("json_schema", "low", 1, "gsk-test")).classify(TEXT))
        .isInstanceOf(EnrichmentOutcome.Classified.class);
    API.verify(2, postRequestedFor(urlPathEqualTo(COMPLETIONS)));
  }

  @Test
  @DisplayName("a request rejected for its content is not asked again")
  void aRejectedRequestIsNotRetried() {
    fails(400);

    provider(properties("json_schema", "low", 2, "gsk-test")).classify(TEXT);

    API.verify(1, postRequestedFor(urlPathEqualTo(COMPLETIONS)));
  }

  @Test
  @DisplayName("a connection that breaks is an outage")
  void aBrokenConnectionIsAnOutage() {
    API.stubFor(
        post(urlPathEqualTo(COMPLETIONS))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

    assertThat(provider().classify(TEXT)).isInstanceOf(EnrichmentOutcome.Unavailable.class);
  }

  @Test
  @DisplayName("a remote provider without a key refuses to exist; a local one needs none")
  void aRemoteProviderNeedsAKey() {
    EnrichmentProperties remote =
        new EnrichmentProperties(
            true,
            MODEL,
            2048,
            200,
            20,
            Duration.ofSeconds(5),
            0,
            "https://api.groq.com/openai/v1",
            "",
            "json_schema",
            "low");

    assertThatThrownBy(
            () -> new ChatCompletionsEnrichmentProvider(remote, Clock.systemUTC(), meters))
        .isInstanceOf(IllegalStateException.class);
    assertThat(provider(properties("json_object", "", 0, ""))).isNotNull();
  }
}
