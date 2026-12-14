package io.github.furlanettoeduardo.radar.ingestion.pncp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Fetches exactly one page from PNCP, with every timeout explicit and every failure classified.
 *
 * <p>Three outcomes are told apart because they deserve different treatment. A 5xx, a timeout or an
 * unreachable host is transient and is retried with exponential backoff and jitter. A 4xx is a
 * refusal and is never retried: asking again identically will be refused identically. A body this
 * client cannot read is not retried either, because a contract change will be just as unreadable
 * the second time and retrying would turn a loud failure into a slow one.
 *
 * <p>A 204 is an empty page, not a failure. PNCP answers that way for a query matching nothing, as
 * the recorded {@code caso-vazio} sample shows, and treating it as an error would make an ordinary
 * quiet day look like an outage.
 *
 * <p>An open circuit is reported as {@link PncpUnavailableException} like any other form of "PNCP
 * is not answering". Resilience4j's own exception is deliberately not allowed to escape: callers
 * branch on this adapter's three failure types, and a fourth one appearing only when a breaker
 * opens would surface for the first time in production.
 *
 * <p>Resilience4j is applied programmatically rather than through its annotations. The annotations
 * work through Spring AOP proxies, and these calls are made from inside virtual thread subtasks
 * that never pass through one: the annotations would have silently done nothing. The circuit
 * breaker sits inside the retry, so each attempt is a call it can measure.
 *
 * <p>Every attempt waits for its turn on a {@link RequestPacer} shared by the whole service, and a
 * 429 holds that pacer for {@code Retry-After}, or for the configured cooldown when PNCP sends
 * none, as it does. A 429 is retried like any unavailability but is not counted by the circuit
 * breaker: see {@link PncpThrottledException}.
 */
@Component
public final class PncpPageClient {

  private static final String PUBLICATION_PATH = "/v1/contratacoes/publicacao";
  // From 1s: 0.5-1.5s, then 1-3s. See docs/configuration.md.
  private static final Duration INITIAL_BACKOFF = Duration.ofSeconds(1);
  private static final DateTimeFormatter PNCP_DATE =
      DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT);

  private final PncpProperties properties;
  private final RestClient restClient;
  private final Retry retry;
  private final CircuitBreaker circuitBreaker;
  private final RequestPacer pacer;
  private final Clock clock;

  @Autowired
  public PncpPageClient(PncpProperties properties, Clock clock) {
    this(properties, clock, INITIAL_BACKOFF);
  }

  /** For tests that retry: the production backoff would make each of them take seconds. */
  PncpPageClient(PncpProperties properties, Clock clock, Duration initialBackoff) {
    this.properties = Objects.requireNonNull(properties, "the PNCP client needs its properties");
    this.pacer = new RequestPacer(properties.minRequestInterval());
    this.clock = Objects.requireNonNull(clock, "the PNCP client needs a clock to read dates with");

    HttpClient httpClient =
        HttpClient.newBuilder()
            // Pinned to HTTP/1.1. Left on the JDK default of HTTP/2, a 4xx was observed being
            // sent twice against a plain-HTTP server, reproducibly: the class failed 2 of 2 runs
            // without this line and passed with it. Duplicating every refused request against a
            // public API is not a cost worth paying for multiplexing we do not use at 8
            // concurrent requests.
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(properties.connectTimeout())
            .build();
    JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
    requestFactory.setReadTimeout(properties.readTimeout());

    this.restClient =
        RestClient.builder()
            .requestFactory(requestFactory)
            .baseUrl(properties.baseUrl())
            .defaultHeader(HttpHeaders.USER_AGENT, properties.userAgent())
            .build();

    this.retry =
        Retry.of(
            "pncp",
            RetryConfig.custom()
                .maxAttempts(3)
                // From 1s: 0.5-1.5s, then 1-3s. Long enough to ride out a blip, too short to
                // pretend
                // to survive an outage, which is the schedule's job. A 429 waits on the pacer's
                // hold instead, which is far longer than this.
                .intervalFunction(
                    IntervalFunction.ofExponentialRandomBackoff(initialBackoff, 2.0, 0.5))
                .retryExceptions(PncpUnavailableException.class)
                .ignoreExceptions(PncpCancelledException.class)
                .build());

    this.circuitBreaker =
        CircuitBreaker.of(
            "pncp",
            CircuitBreakerConfig.custom()
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50f)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .recordExceptions(PncpUnavailableException.class)
                // Ignoring takes precedence over recording, so a 429, a PncpUnavailableException
                // by inheritance, is neither a failure nor a success to the breaker.
                .ignoreExceptions(
                    PncpThrottledException.class,
                    PncpCancelledException.class,
                    PncpRequestRejectedException.class,
                    PncpMalformedResponseException.class)
                .build());
  }

  public PncpPage fetch(PncpPageRequest request) {
    Supplier<PncpPage> once = () -> fetchOnce(request);
    try {
      return Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(circuitBreaker, once))
          .get();
    } catch (CallNotPermittedException open) {
      // An open circuit is still "PNCP is not answering", and callers already branch on that.
      // Letting a Resilience4j type escape would hand them a class this adapter never mentions
      // anywhere else, the first time it happens, in production.
      throw new PncpUnavailableException(
          "the PNCP circuit breaker is open after repeated failures, so no request was made", open);
    }
  }

  private PncpPage fetchOnce(PncpPageRequest request) {
    try {
      pacer.awaitTurn();
    } catch (InterruptedException cancelled) {
      // The run's deadline, or a shutdown. Restored so the retry stops waiting too.
      Thread.currentThread().interrupt();
      throw new PncpCancelledException(
          "interrupted while waiting for a turn to ask PNCP", cancelled);
    }

    ResponseEntity<String> response;
    try {
      response =
          restClient
              .get()
              .uri(
                  builder -> {
                    builder
                        .path(PUBLICATION_PATH)
                        .queryParam("dataInicial", request.publishedFrom().format(PNCP_DATE))
                        .queryParam("dataFinal", request.publishedTo().format(PNCP_DATE))
                        .queryParam("codigoModalidadeContratacao", request.modalityCode())
                        .queryParam("pagina", request.page())
                        .queryParam("tamanhoPagina", properties.pageSize());
                    request.state().ifPresent(state -> builder.queryParam("uf", state.name()));
                    return builder.build();
                  })
              .retrieve()
              .onStatus(
                  status -> status.value() == 429,
                  (ignored, throttled) -> {
                    // Up, and asking us to slow down. Everyone waits, not just this request.
                    Duration hold = holdAfterRateLimit(throttled.getHeaders());
                    pacer.holdFor(hold);
                    throw new PncpThrottledException(
                        "PNCP answered 429, holding every request for %s: %s"
                            .formatted(hold, quote(throttled.getBody())));
                  })
              .onStatus(
                  status -> status.value() == 408,
                  (ignored, timedOut) -> {
                    // 4xx by number and transient by meaning: the server ran out of patience, and
                    // asking again later is the answer.
                    throw new PncpUnavailableException(
                        "PNCP answered 408: %s".formatted(quote(timedOut.getBody())));
                  })
              .onStatus(
                  HttpStatusCode::is4xxClientError,
                  (ignored, refused) -> {
                    throw new PncpRequestRejectedException(
                        "PNCP refused the request with %d: %s"
                            .formatted(refused.getStatusCode().value(), quote(refused.getBody())));
                  })
              .onStatus(
                  HttpStatusCode::is5xxServerError,
                  (ignored, failed) -> {
                    throw new PncpUnavailableException(
                        "PNCP answered %d: %s"
                            .formatted(failed.getStatusCode().value(), quote(failed.getBody())));
                  })
              .toEntity(String.class);
    } catch (ResourceAccessException unreachable) {
      throw new PncpUnavailableException(
          "could not reach PNCP: " + unreachable.getMessage(), unreachable);
    }

    String body = response.getBody();
    if (body == null || body.isBlank()) {
      return PncpPage.empty(request.page());
    }
    return parse(body, request.page());
  }

  private static PncpPage parse(String body, int requestedPage) {
    JsonNode envelope;
    try {
      envelope = PncpJson.mapper().readTree(body);
    } catch (JsonProcessingException unreadable) {
      throw new PncpMalformedResponseException(
          "PNCP answered with something that is not JSON: " + quote(body), unreadable);
    }

    JsonNode data = envelope.get("data");
    if (data == null || !data.isArray()) {
      throw new PncpMalformedResponseException(
          "PNCP answered without a data array: " + quote(body));
    }

    List<JsonNode> notices = new ArrayList<>(data.size());
    data.forEach(notices::add);
    return new PncpPage(
        notices,
        envelope.path("totalRegistros").asInt(notices.size()),
        totalPages(envelope, notices, body),
        envelope.path("numeroPagina").asInt(requestedPage));
  }

  /**
   * The page count, which decides how many more pages a chunk asks for.
   *
   * <p>Required whenever the page carries notices. A lenient default of one page was the one field
   * in this adapter read without validation, and it fails in the worst direction: page one of a 71
   * page day is fetched, the chunk completes, its gap is resolved, and seventy pages are lost with
   * nothing saying so. Every recorded sample carries it; its absence is a contract change.
   */
  private static int totalPages(JsonNode envelope, List<JsonNode> notices, String body) {
    JsonNode totalPages = envelope.get("totalPaginas");
    if (notices.isEmpty()) {
      return totalPages != null && totalPages.isInt() ? totalPages.intValue() : 1;
    }
    if (totalPages == null || !totalPages.isInt() || totalPages.intValue() < 1) {
      throw new PncpMalformedResponseException(
          "PNCP answered a page of notices without a usable totalPaginas: " + quote(body));
    }
    return totalPages.intValue();
  }

  /**
   * {@code Retry-After} in seconds or as an HTTP date, never less than nothing and never more than
   * the whole run's budget; the configured cooldown when it is absent or unreadable.
   */
  private Duration holdAfterRateLimit(HttpHeaders headers) {
    String retryAfter = headers.getFirst(HttpHeaders.RETRY_AFTER);
    Duration hold = properties.rateLimitCooldown();
    if (retryAfter != null) {
      String value = retryAfter.strip();
      try {
        hold = Duration.ofSeconds(Long.parseLong(value));
      } catch (NumberFormatException notSeconds) {
        try {
          // Measured from the server's own Date when it sends one, so clock skew between PNCP and
          // this host does not stretch or cut the wait.
          long serverDate = headers.getDate();
          Instant reference = serverDate > 0 ? Instant.ofEpochMilli(serverDate) : clock.instant();
          hold =
              Duration.between(
                  reference, ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME));
        } catch (DateTimeParseException | IllegalArgumentException unreadable) {
          // Neither form, or a Date header that cannot be read to measure it from: fall back to
          // the cooldown rather than guessing.
        }
      }
    }
    if (hold.isNegative()) {
      return Duration.ZERO;
    }
    return hold.compareTo(properties.operationDeadline()) > 0
        ? properties.operationDeadline()
        : hold;
  }

  private static String quote(String body) {
    return Payloads.quote(body);
  }

  private static String quote(InputStream body) {
    try {
      return quote(new String(body.readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException unreadable) {
      return "<error body could not be read: " + unreadable.getMessage() + ">";
    }
  }
}
