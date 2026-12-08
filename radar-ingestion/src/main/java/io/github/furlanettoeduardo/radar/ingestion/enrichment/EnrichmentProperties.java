package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How enrichment talks to the model, and how much it may spend. Every number is explained where it
 * is set, in application.yml, and labelled in docs/configuration.md.
 *
 * @param enabled off unless asked for, so that a clone without an API key runs the rest
 * @param model the model id; a property because the price differs by forty times across the tiers
 * @param effort how hard the model thinks: low, medium or high
 * @param maxTokens the ceiling on one answer, thinking included
 * @param callsPerDay the most calls in any 24 hours, whatever they cost or return
 * @param batchSize the most procurements one run looks at
 * @param timeout how long one call may take before it is an outage
 * @param maxRetries how many times the client retries a rate limit or an overload on its own
 * @param baseUrl the API's address, blank for the provider's own; tests point it at a stub
 * @param apiKey the provider key, from ANTHROPIC_API_KEY; never printed, see {@link #toString()}
 */
@ConfigurationProperties("radar.enrichment")
public record EnrichmentProperties(
    boolean enabled,
    String model,
    String effort,
    long maxTokens,
    int callsPerDay,
    int batchSize,
    Duration timeout,
    int maxRetries,
    String baseUrl,
    String apiKey) {

  public EnrichmentProperties {
    Objects.requireNonNull(model, "enrichment needs a model");
    Objects.requireNonNull(effort, "enrichment needs an effort");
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
    baseUrl = baseUrl == null ? "" : baseUrl.strip();
    apiKey = apiKey == null ? "" : apiKey.strip();
  }

  /** Whether a key was configured at all. Checked at startup when enrichment is on. */
  public boolean hasApiKey() {
    return !apiKey.isEmpty();
  }

  /** Every field but the key, which must never reach a log line. */
  @Override
  public String toString() {
    return ("EnrichmentProperties[enabled=%s, model=%s, effort=%s, maxTokens=%d, callsPerDay=%d,"
            + " batchSize=%d, timeout=%s, maxRetries=%d, baseUrl=%s, apiKey=%s]")
        .formatted(
            enabled,
            model,
            effort,
            maxTokens,
            callsPerDay,
            batchSize,
            timeout,
            maxRetries,
            baseUrl,
            hasApiKey() ? "(set)" : "(not set)");
  }
}
