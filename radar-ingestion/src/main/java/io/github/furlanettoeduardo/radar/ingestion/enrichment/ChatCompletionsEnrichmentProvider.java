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
 * Classifies a notice text with an open model, over an OpenAI-compatible chat completions API:
 * Groq's in production, Ollama's on a developer's machine. The wire format is the same; only the
 * address, the key and the answer format differ. See ADR 0020.
 *
 * <p><b>Plain HTTP, no client library.</b> Spring's {@link RestClient}, already on the classpath
 * for PNCP, and Resilience4j, already there for the same reason, do what this one call needs. A
 * provider SDK was measured into the heap once and rejected (ADR 0016).
 *
 * <p><b>The answer is constrained where the model allows it, then checked anyway.</b> With {@code
 * json_schema} the provider holds the model to a strict schema whose segment is the closed
 * vocabulary (ADR 0004); with {@code json_object}, for models that only promise valid JSON, the
 * prompt spells the shape out. Either way the segment, the range of the confidence and a truncated
 * answer are checked here.
 *
 * <p><b>Three piles.</b> An answer the provider filtered for content is {@link
 * EnrichmentOutcome.Declined}: it will be filtered again. A truncated answer, an answer outside the
 * schema or the range, and a request rejected for its content (400, 413, 422) are {@link
 * EnrichmentOutcome.Failed}: that may be the text, or it may be this service's configuration, so it
 * is counted against the text and becomes a decline only when it keeps happening. Everything else
 * is {@link EnrichmentOutcome.Unavailable}: a wrong key or model id, a rate limit, a server error,
 * a network failure, a reply that is not a completion. None of those is about the text.
 *
 * <p><b>Retries.</b> A rate limit, a server error or a broken connection is retried {@code
 * max-retries} times with exponential backoff and jitter, from two seconds. Groq's free tier
 * answers 429 when its per-minute limits are reached, so this is the common case, not a rare one.
 */
public final class ChatCompletionsEnrichmentProvider implements EnrichmentProvider {

  private static final Logger LOG =
      LoggerFactory.getLogger(ChatCompletionsEnrichmentProvider.class);

  private static final Duration RETRY_BASE = Duration.ofSeconds(2);
  private static final Set<Integer> REJECTED_FOR_CONTENT = Set.of(400, 413, 422);
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Set<String> SEGMENTS =
      Arrays.stream(ProcurementSegment.values()).map(Enum::name).collect(Collectors.toSet());

  /**
   * Raised whenever {@link #SYSTEM_PROMPT} or the answer schema changes. Every classification kept
   * under an older version stops being a cache hit, because it answered a different question.
   * Version 2 is the move to open models and the answer shape spelled out in the prompt.
   */
  static final int PROMPT_VERSION = 2;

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

      Respond with only a JSON object, and nothing before or after it:
      {"segment": "<one of the segment names above>", "confidence": <a number from 0 to 1>}
      """;

  private static final JsonNode ANSWER_SCHEMA = answerSchema();

  private final EnrichmentProperties properties;
  private final Clock clock;
  private final RestClient http;
  private final Retry retry;
  private final Counter inputTokens;
  private final Counter outputTokens;

  public ChatCompletionsEnrichmentProvider(
      EnrichmentProperties properties, Clock clock, MeterRegistry meters) {
    this(properties, clock, meters, RETRY_BASE);
  }

  ChatCompletionsEnrichmentProvider(
      EnrichmentProperties properties, Clock clock, MeterRegistry meters, Duration retryBase) {
    this.properties = Objects.requireNonNull(properties, "a provider needs its properties");
    this.clock = Objects.requireNonNull(clock, "a provider needs a clock");
    Objects.requireNonNull(meters, "a provider needs somewhere to count tokens");
    if (properties.needsApiKey() && !properties.hasApiKey()) {
      throw new IllegalStateException(
          "radar.enrichment.enabled is true and "
              + properties.baseUrl()
              + " is a remote provider, but no API key is configured; set RADAR_ENRICHMENT_API_KEY"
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
    RestClient.Builder builder =
        RestClient.builder().requestFactory(requests).baseUrl(properties.baseUrl());
    if (properties.hasApiKey()) {
      builder.defaultHeader("Authorization", "Bearer " + properties.apiKey());
    }
    this.http = builder.build();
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
              .uri("/chat/completions")
              .contentType(MediaType.APPLICATION_JSON)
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
    // A classification should not depend on the draw.
    request.put("temperature", 0);
    ArrayNode messages = request.putArray("messages");
    ObjectNode system = messages.addObject();
    system.put("role", "system");
    system.put("content", SYSTEM_PROMPT);
    ObjectNode user = messages.addObject();
    user.put("role", "user");
    user.put("content", "Object description:\n" + objectDescription);
    ObjectNode format = request.putObject("response_format");
    format.put("type", properties.responseFormat());
    if (properties.responseFormat().equals("json_schema")) {
      ObjectNode schema = format.putObject("json_schema");
      schema.put("name", "procurement_segment");
      schema.put("strict", true);
      schema.set("schema", ANSWER_SCHEMA);
    }
    if (!properties.reasoningEffort().isEmpty()) {
      request.put("reasoning_effort", properties.reasoningEffort());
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

  private EnrichmentOutcome read(String reply) {
    JsonNode completion;
    try {
      completion = JSON.readTree(reply);
    } catch (JsonProcessingException notJson) {
      return new EnrichmentOutcome.Unavailable("the reply was not a completion");
    }
    if (completion == null || !completion.path("choices").isArray()) {
      // The envelope itself is wrong: that is the provider's reply, not the model's answer.
      return new EnrichmentOutcome.Unavailable("the reply was not a completion");
    }
    count(completion.path("usage"));

    JsonNode choice = completion.path("choices").path(0);
    if (choice.isMissingNode()) {
      return new EnrichmentOutcome.Failed("the reply had no answer in it");
    }
    String finish = choice.path("finish_reason").asText("");
    if (finish.equals("content_filter")) {
      return new EnrichmentOutcome.Declined("the provider filtered the answer");
    }
    if (!finish.isEmpty() && !finish.equals("stop")) {
      return new EnrichmentOutcome.Failed("the answer ended early: " + finish);
    }
    JsonNode content = choice.path("message").path("content");
    if (!content.isTextual() || content.asText().isBlank()) {
      return new EnrichmentOutcome.Failed("the answer had no text");
    }
    return answered(content.asText(), completion.path("model").asText(properties.model()));
  }

  private EnrichmentOutcome answered(String text, String model) {
    JsonNode answer;
    try {
      answer = JSON.readTree(text);
    } catch (JsonProcessingException unreadable) {
      return new EnrichmentOutcome.Failed("the answer was not JSON");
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
    inputTokens.increment(usage.path("prompt_tokens").asLong(0));
    outputTokens.increment(usage.path("completion_tokens").asLong(0));
  }

  /** A failure worth asking again: rate limited, a server error, or unreachable. */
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
