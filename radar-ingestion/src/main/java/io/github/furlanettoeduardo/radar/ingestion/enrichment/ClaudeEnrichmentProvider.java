package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentOutcome;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentProvider;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Classifies a notice text with Claude, over the Messages API.
 *
 * <p><b>Plain HTTP, not the provider's SDK, and measured into that choice.</b> The official Java
 * SDK was the first implementation. Measured in the compose stack, it took radar-ingestion from 193
 * MiB to about 216 MiB with enrichment switched off, because its Kotlin runtime and Jackson Kotlin
 * module load with Spring's own mapper, and to about 241 MiB with enrichment running: both JVMs at
 * 396 MiB against a 400 MiB ceiling. CLAUDE.md says to reject a dependency that needs more and say
 * so. This class does with Spring's {@link RestClient}, already on the classpath for PNCP, and
 * Resilience4j, already there for the same reason, what the SDK did for this one call. See ADR 0016
 * and docs/configuration.md.
 *
 * <p><b>The answer is constrained, then checked anyway.</b> Structured output makes the model
 * answer in a JSON schema whose segment is the closed vocabulary (ADR 0004). The confidence range
 * is not something the schema can promise, and an answer cut off by the token limit parses into
 * nothing, so each is checked here.
 *
 * <p><b>Three piles.</b> A refusal is {@link EnrichmentOutcome.Declined}: the model looked at this
 * text and will refuse it again. A truncated answer, an answer outside the schema or the range, and
 * a request rejected for its content (400, 413, 422) are {@link EnrichmentOutcome.Failed}: that may
 * be the text, or it may be this service's own configuration, so it is counted against the text and
 * becomes a decline only when it keeps happening. Everything else is {@link
 * EnrichmentOutcome.Unavailable}: a wrong key, permission or model id, a rate limit, an overload, a
 * network failure, a reply that is not a message. None of those is about the text.
 *
 * <p><b>Retries.</b> A rate limit, an overload, a server error or a broken connection is retried
 * {@code max-retries} times with exponential backoff and jitter, from two seconds. Nothing else is:
 * asking again with the same request gets the same rejection.
 *
 * <p><b>Refusal fallback.</b> Opus and Sonnet requests carry the provider's server side fallback,
 * so a refusal by their safety classifiers is retried on another model by the API itself rather
 * than becoming a decline. Haiku has no fallback, and a request asking for one would be rejected.
 */
public final class ClaudeEnrichmentProvider implements EnrichmentProvider {

  private static final Logger LOG = LoggerFactory.getLogger(ClaudeEnrichmentProvider.class);

  static final String DEFAULT_BASE_URL = "https://api.anthropic.com";
  static final String API_VERSION = "2026-10-21";
  static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
  private static final Duration RETRY_BASE = Duration.ofSeconds(2);
  private static final Set<Integer> REJECTED_FOR_CONTENT = Set.of(400, 413, 422);
  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Raised whenever {@link #SYSTEM_PROMPT} or the answer schema changes. Every classification kept
   * under an older version stops being a cache hit, because it answered a different question.
   */
  static final int PROMPT_VERSION = 1;

  static final String SYSTEM_PROMPT =
      """
      You classify Brazilian public procurement notices (licitacoes published on PNCP) by what is
      being bought. You receive the notice's object description, in Portuguese, and nothing else.

      Answer with the single segment that best describes what the buyer is purchasing, and your
      confidence that it is the right one, from 0 to 1.

      Segments:
      - CIVIL_WORKS: construction and engineering works, renovations, paving, sanitation works.
      - CONSTRUCTION_MATERIALS: building inputs such as hydraulic, electrical or structural
        material, when the materials are bought rather than the works.
      - IT_SERVICES: software development, licences, support, hosting, IT outsourcing.
      - IT_HARDWARE: computers, servers, printers, network and telecom equipment.
      - OFFICE_SUPPLIES: stationery, paper, toner, office consumables.
      - FOOD_AND_CATERING: food products, meals, school lunches, catering.
      - HEALTHCARE_SUPPLIES: medicines, hospital material and equipment, health services supplies.
      - VEHICLES_AND_FLEET: vehicles, parts, fuel, fleet maintenance and rental.
      - CLEANING_AND_MAINTENANCE: cleaning, conservation, building maintenance, gardening.
      - FURNITURE: furniture of any kind.
      - EDUCATION_AND_TEACHING_MATERIALS: teaching materials, educational toys, training services.
      - SECURITY_SERVICES: security guards, surveillance, monitoring.
      - ENERGY_AND_UTILITIES: electricity, water, gas, public lighting.
      - PROFESSIONAL_SERVICES: legal, accounting, engineering design and management consultancy.
      - OTHER: anything the segments above do not cover. A valid answer, not a failure.

      When a notice buys several things, choose the segment of the main object. When the text is
      too vague to tell, answer OTHER with a low confidence rather than guessing.
      """;

  private static final JsonNode ANSWER_SCHEMA = answerSchema();

  private final EnrichmentProperties properties;
  private final Clock clock;
  private final RestClient http;
  private final Retry retry;
  private final Counter inputTokens;
  private final Counter outputTokens;
  private final Counter cacheReadTokens;
  private final Counter cacheWriteTokens;

  public ClaudeEnrichmentProvider(
      EnrichmentProperties properties, Clock clock, MeterRegistry meters) {
    this(properties, clock, meters, RETRY_BASE);
  }

  ClaudeEnrichmentProvider(
      EnrichmentProperties properties, Clock clock, MeterRegistry meters, Duration retryBase) {
    this.properties = Objects.requireNonNull(properties, "a provider needs its properties");
    this.clock = Objects.requireNonNull(clock, "a provider needs a clock");
    Objects.requireNonNull(meters, "a provider needs somewhere to count tokens");
    if (!properties.hasApiKey()) {
      throw new IllegalStateException(
          "radar.enrichment.enabled is true but no API key is configured; set ANTHROPIC_API_KEY"
              + " or turn enrichment off with RADAR_ENRICHMENT_ENABLED=false");
    }

    // HTTP/1.1 for the same reason PncpPageClient pins it: one request at a time gains nothing
    // from HTTP/2, and the JDK client was seen repeating a refused request over it.
    HttpClient client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(client);
    requests.setReadTimeout(properties.timeout());
    this.http =
        RestClient.builder()
            .requestFactory(requests)
            .baseUrl(properties.baseUrl().isEmpty() ? DEFAULT_BASE_URL : properties.baseUrl())
            .defaultHeader("x-api-key", properties.apiKey())
            .defaultHeader("anthropic-version", API_VERSION)
            .build();
    this.retry =
        Retry.of(
            "model-provider",
            RetryConfig.custom()
                .maxAttempts(properties.maxRetries() + 1)
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(retryBase, 2.0, 0.5))
                .retryExceptions(TransientCall.class)
                .build());

    this.inputTokens = tokens(meters, "input");
    this.outputTokens = tokens(meters, "output");
    this.cacheReadTokens = tokens(meters, "cache_read");
    this.cacheWriteTokens = tokens(meters, "cache_write");
  }

  private static Counter tokens(MeterRegistry meters, String kind) {
    return Counter.builder("radar.enrichment.tokens")
        .description("Tokens billed by the model provider for enrichment")
        .tag("kind", kind)
        .register(meters);
  }

  @Override
  public int promptVersion() {
    return PROMPT_VERSION;
  }

  @Override
  public EnrichmentOutcome classify(String objectDescription) {
    Objects.requireNonNull(objectDescription, "there is no text to classify");
    String request = request(objectDescription);
    String reply;
    try {
      reply = Retry.decorateSupplier(retry, () -> send(request)).get();
    } catch (RejectedCall rejected) {
      LOG.warn("the model provider rejected an enrichment call with {}", rejected.status);
      if (REJECTED_FOR_CONTENT.contains(rejected.status)) {
        // Rejected for what was sent. That may be the text, or the request this service built,
        // and one occurrence cannot tell which: counted against the text, not remembered yet.
        return new EnrichmentOutcome.Failed("request rejected with " + rejected.status);
      }
      return new EnrichmentOutcome.Unavailable("provider answered " + rejected.status);
    } catch (TransientCall transientFailure) {
      LOG.warn("the model provider is unavailable: {}", transientFailure.getMessage());
      return new EnrichmentOutcome.Unavailable(transientFailure.getMessage());
    } catch (InterruptedCall interrupted) {
      return new EnrichmentOutcome.Unavailable("interrupted");
    }
    return read(reply);
  }

  private String send(String request) {
    try {
      String reply =
          http.post()
              .uri("/v1/messages")
              .contentType(MediaType.APPLICATION_JSON)
              .headers(
                  headers -> {
                    if (supportsRefusalFallback(properties.model())) {
                      headers.add("anthropic-beta", FALLBACK_BETA);
                    }
                  })
              .body(request)
              .retrieve()
              .body(String.class);
      return reply == null ? "" : reply;
    } catch (RestClientResponseException answered) {
      // The status only: a response body is the provider's text and has no place in our logs.
      int status = answered.getStatusCode().value();
      if (status == 429 || status >= 500) {
        throw new TransientCall("provider answered " + status);
      }
      throw new RejectedCall(status);
    } catch (ResourceAccessException unreachable) {
      if (Thread.currentThread().isInterrupted()) {
        throw new InterruptedCall();
      }
      throw new TransientCall("provider unreachable");
    }
  }

  private String request(String objectDescription) {
    ObjectNode request = JSON.createObjectNode();
    request.put("model", properties.model());
    request.put("max_tokens", properties.maxTokens());
    request.put("system", SYSTEM_PROMPT);
    ArrayNode messages = request.putArray("messages");
    ObjectNode user = messages.addObject();
    user.put("role", "user");
    user.put("content", "Object description:\n" + objectDescription);
    ObjectNode output = request.putObject("output_config");
    output.put("effort", properties.effort());
    ObjectNode format = output.putObject("format");
    format.put("type", "json_schema");
    format.set("schema", ANSWER_SCHEMA);
    if (supportsRefusalFallback(properties.model())) {
      request.put("fallbacks", "default");
    }
    return request.toString();
  }

  private static JsonNode answerSchema() {
    ObjectNode schema = JSON.createObjectNode();
    schema.put("type", "object");
    ObjectNode fields = schema.putObject("properties");
    ObjectNode segment = fields.putObject("segment");
    segment.put("type", "string");
    segment.put("description", "The single segment that best describes what is being bought.");
    ArrayNode values = segment.putArray("enum");
    Arrays.stream(ProcurementSegment.values()).map(Enum::name).forEach(values::add);
    ObjectNode confidence = fields.putObject("confidence");
    confidence.put("type", "number");
    confidence.put("description", "Confidence that the segment is right, from 0 to 1.");
    schema.putArray("required").add("segment").add("confidence");
    schema.put("additionalProperties", false);
    return schema;
  }

  /** Haiku has no server side refusal fallback, and a request asking for one is rejected. */
  static boolean supportsRefusalFallback(String model) {
    return !model.startsWith("claude-haiku");
  }

  private EnrichmentOutcome read(String reply) {
    JsonNode message;
    try {
      message = JSON.readTree(reply);
    } catch (JsonProcessingException notJson) {
      return new EnrichmentOutcome.Unavailable("the reply was not a message");
    }
    if (message == null
        || !message.path("content").isArray()
        || !message.path("usage").isObject()) {
      // The envelope itself is wrong: that is the provider's reply, not the model's answer.
      return new EnrichmentOutcome.Unavailable("the reply was not a message");
    }
    count(message.path("usage"));

    String stop = message.path("stop_reason").asText("");
    if (stop.equals("refusal")) {
      return new EnrichmentOutcome.Declined("the model refused to classify the text");
    }
    if (!stop.isEmpty() && !stop.equals("end_turn")) {
      return new EnrichmentOutcome.Failed("the answer ended early: " + stop);
    }
    Optional<String> text = textOf(message.path("content"));
    if (text.isEmpty()) {
      return new EnrichmentOutcome.Failed("the answer had no text");
    }
    return answered(text.get(), message.path("model").asText(properties.model()));
  }

  private static Optional<String> textOf(JsonNode content) {
    for (JsonNode block : content) {
      if (block.path("type").asText().equals("text") && block.path("text").isTextual()) {
        return Optional.of(block.path("text").asText());
      }
    }
    return Optional.empty();
  }

  private static final Set<String> SEGMENTS =
      Arrays.stream(ProcurementSegment.values()).map(Enum::name).collect(Collectors.toSet());

  private EnrichmentOutcome answered(String text, String model) {
    JsonNode answer;
    try {
      answer = JSON.readTree(text);
    } catch (JsonProcessingException unreadable) {
      return new EnrichmentOutcome.Failed("the answer did not match the schema");
    }
    JsonNode segment = answer == null ? null : answer.get("segment");
    JsonNode confidence = answer == null ? null : answer.get("confidence");
    if (segment == null || !segment.isTextual() || confidence == null || !confidence.isNumber()) {
      return new EnrichmentOutcome.Failed("the answer left out a field");
    }
    if (!SEGMENTS.contains(segment.asText())) {
      return new EnrichmentOutcome.Failed("the answer named no known segment");
    }
    double value = confidence.asDouble();
    if (!(value >= 0.0 && value <= 1.0)) {
      return new EnrichmentOutcome.Failed("the confidence was outside [0,1]: " + value);
    }
    return new EnrichmentOutcome.Classified(
        new Classification(
            ProcurementSegment.valueOf(segment.asText()),
            Confidence.of(value),
            model,
            clock.instant()));
  }

  private void count(JsonNode usage) {
    inputTokens.increment(usage.path("input_tokens").asLong(0));
    outputTokens.increment(usage.path("output_tokens").asLong(0));
    cacheReadTokens.increment(usage.path("cache_read_input_tokens").asLong(0));
    cacheWriteTokens.increment(usage.path("cache_creation_input_tokens").asLong(0));
  }

  /** A failure worth asking again: rate limited, overloaded, a server error, or unreachable. */
  private static final class TransientCall extends RuntimeException {
    TransientCall(String reason) {
      super(reason, null, false, false);
    }
  }

  /** A request the provider refused. Asking again with the same request gets the same answer. */
  private static final class RejectedCall extends RuntimeException {
    private final int status;

    RejectedCall(int status) {
      super("rejected with " + status, null, false, false);
      this.status = status;
    }
  }

  /** The thread was asked to stop. Not retried, and the interrupt flag is left set. */
  private static final class InterruptedCall extends RuntimeException {
    InterruptedCall() {
      super("interrupted", null, false, false);
    }
  }
}
