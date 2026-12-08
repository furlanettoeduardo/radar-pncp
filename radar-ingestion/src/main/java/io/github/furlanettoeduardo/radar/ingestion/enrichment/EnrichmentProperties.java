package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How enrichment talks to the model, and how much it may spend. Every number is explained where it
 * is set, in application.yml, and labelled in docs/configuration.md.
 *
 * <p>The provider is any OpenAI-compatible chat completions API: Groq in production, Ollama on a
 * developer's machine. See ADR 0020.
 *
 * @param enabled off unless asked for, so that a clone without a provider runs everything else
 * @param model the model id, as the provider names it
 * @param maxTokens the ceiling on one answer, reasoning included
 * @param callsPerDay the most calls in any 24 hours, whatever they cost or return
 * @param batchSize the most procurements one run looks at
 * @param timeout how long one call may take before it is an outage
 * @param maxRetries how many times a rate limit or a server error is asked again
 * @param baseUrl the API's address, up to and including {@code /v1}; Groq's by default
 * @param apiKey the provider key; never printed, see {@link #toString()}
 * @param responseFormat {@code json_schema} where the model supports a strict schema, {@code
 *     json_object} where it only promises valid JSON
 * @param reasoningEffort sent as {@code reasoning_effort} when set; blank for models without it
 */
@ConfigurationProperties("radar.enrichment")
public record EnrichmentProperties(
    boolean enabled,
    String model,
    long maxTokens,
    int callsPerDay,
    int batchSize,
    Duration timeout,
    int maxRetries,
    String baseUrl,
    String apiKey,
    String responseFormat,
    String reasoningEffort) {

  static final String GROQ = "https://api.groq.com/openai/v1";

  private static final Set<String> RESPONSE_FORMATS = Set.of("json_schema", "json_object");

  /** Hosts a model runs on without leaving this machine or its containers. */
  private static final Set<String> LOCAL_HOSTS =
      Set.of("localhost", "127.0.0.1", "::1", "[::1]", "host.docker.internal", "ollama");

  public EnrichmentProperties {
    Objects.requireNonNull(model, "enrichment needs a model");
    Objects.requireNonNull(timeout, "enrichment needs a timeout");
    if (model.isBlank()) {
      throw new IllegalArgumentException("enrichment needs a model");
    }
    if (maxTokens < 1) {
      throw new IllegalArgumentException("max-tokens must be positive but was " + maxTokens);
    }
    if (callsPerDay < 0) {
      throw new IllegalArgumentException("calls-per-day cannot be negative but was " + callsPerDay);
    }
    if (batchSize < 1) {
      throw new IllegalArgumentException("batch-size must be positive but was " + batchSize);
    }
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("timeout must be positive but was " + timeout);
    }
    if (maxRetries < 0) {
      throw new IllegalArgumentException("max-retries cannot be negative but was " + maxRetries);
    }
    baseUrl = blankIfNull(baseUrl).isEmpty() ? GROQ : stripSlash(baseUrl.strip());
    apiKey = blankIfNull(apiKey);
    responseFormat =
        blankIfNull(responseFormat).isEmpty()
            ? "json_schema"
            : responseFormat.strip().toLowerCase(Locale.ROOT);
    if (!RESPONSE_FORMATS.contains(responseFormat)) {
      throw new IllegalArgumentException(
          "response-format must be json_schema or json_object but was " + responseFormat);
    }
    reasoningEffort = blankIfNull(reasoningEffort);
  }

  private static String blankIfNull(String value) {
    return value == null ? "" : value.strip();
  }

  private static String stripSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  /** Whether a key was configured at all. */
  public boolean hasApiKey() {
    return !apiKey.isEmpty();
  }

  /**
   * Whether the provider is remote, and so needs a key. A model on this machine or in a sibling
   * container, Ollama's case, needs none; anything else does, and starting without one would only
   * answer every hourly run with a 401.
   */
  public boolean needsApiKey() {
    String host = URI.create(baseUrl).getHost();
    return host == null || !LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT));
  }

  /** Every field but the key, which must never reach a log line. */
  @Override
  public String toString() {
    return ("EnrichmentProperties[enabled=%s, model=%s, maxTokens=%d, callsPerDay=%d, batchSize=%d,"
            + " timeout=%s, maxRetries=%d, baseUrl=%s, responseFormat=%s, reasoningEffort=%s,"
            + " apiKey=%s]")
        .formatted(
            enabled,
            model,
            maxTokens,
            callsPerDay,
            batchSize,
            timeout,
            maxRetries,
            baseUrl,
            responseFormat,
            reasoningEffort,
            hasApiKey() ? "(set)" : "(not set)");
  }
}
