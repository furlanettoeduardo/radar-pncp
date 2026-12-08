---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# Enrichment is a scheduled job, with a ceiling on calls, over plain HTTP

> **The provider and the model are superseded by
> [ADR 0020](0020-enrichment-runs-on-open-models-groq-or-ollama.md):** enrichment runs on open
> models, Groq in production and Ollama locally, over the OpenAI-compatible chat completions API.
> The job, the outcomes, the ceiling and the measurement that rejected a client library stand.

## Context and Problem Statement

Stage 05 classifies each procurement's object description into the closed segment vocabulary of
ADR 0004, with a confidence, using a language model. The scoring rule that reads it already
treats a missing classification as pending rather than as a failure (ADR 0006), so enrichment is
optional by design: the product works without it, just less well.

Five decisions had to be made: where in the pipeline the call happens, how a failure is told
apart from a refusal, what stops the bill from growing, how the model is called, and which model.

## Decision Outcome

### Where: a scheduled job reading PostgreSQL, not the SQS consumer

The architecture drew the consumer calling the model between receiving a notice and storing it.
That was rejected. The consumer's visibility timeout and its transient backoff are sized for a
database round trip measured in milliseconds (ADR 0012, ADR 0013). A model call is seconds, can be
rate limited for minutes, and an outage at the provider would walk every message in flight to the
dead letter queue: three receives, ten and a half minutes, and the product would have lost
notices because a *classifier* was down.

A job running hourly at 47 past, under its own ShedLock, reads the procurements still worth a call
and works through a batch of 20. An outage costs nothing but time: the procurements stay pending
and the next run picks them up.

### What is worth a call: open notices, one per text, soonest to close first

A notice whose proposal window has closed can be bid on by nobody, so it is never sent. Two
notices with one text are one question. The order is by closing time, so that when the ceiling
binds, what is left unclassified is what has the most time left.

### Failure or refusal: three outcomes instead of an optional

The stage 02 port returned `Optional<Enrichment>`, which cannot tell the kinds of empty apart.
They call for different reactions:

- **Declined**: the model refused. That is about the text, asking again would pay for the same
  refusal, so it is kept in `enrichment_decline` and never asked again under the same prompt. A
  text longer than 8,000 characters is declined before it is sent: the ceiling bounds the number
  of calls, this bounds what one can cost.
- **Failed**: the answer was cut off, fell outside the schema or the range, or the request was
  rejected for its content (400, 413, 422). One occurrence cannot tell a bad text from this
  service's own misconfiguration, such as a token limit set too low, so it is counted in
  `enrichment_failure` and becomes a decline on the third. The run moves on, and stops after three
  in a row, which look systemic.
- **Unavailable**: a wrong key, permission or model id, a rate limit, an overload, a network
  failure, a reply that is not a message. None of that is about the text. Nothing is kept and the
  run stops, because the next text would meet the same wall.

`EnrichmentProvider` now takes the object description rather than the procurement, so that a
provider cannot read a field the cache key does not cover.

### The bill: a rolling ceiling, counted in PostgreSQL

At most `calls-per-day` calls in any 24 hours, 200 by default, counted in `enrichment_call` under a
transaction-scoped advisory lock so the ceiling holds across restarts and instances. A rolling
window rather than a calendar day, because an allowance that resets at midnight can be spent twice
across the hour either side of it, and because a window needs no calendar date and so cannot
disagree with Brasilia about which day it is. A call is spent when it is attempted, whatever comes
back: the provider bills an overloaded answer as readily as a good one. A cache hit and a
remembered refusal never touch it. `0` pauses enrichment without a deploy.

### The client: plain HTTP, because the SDK was measured and did not fit

The first implementation used the provider's official Java SDK, `com.anthropic:anthropic-java`. It
owns retries, typed errors and the structured output schema, and it is the right default where it
fits. Measured in the compose stack it did not:

| radar-ingestion, idle in compose | Resident |
| --- | --- |
| Stage 04, before enrichment | 193.4 MiB |
| SDK on the classpath, enrichment off | about 216 MiB |
| SDK, enrichment running | about 241 MiB |

Its cost is paid **even with enrichment switched off**: the SDK brings the Kotlin runtime and
`jackson-module-kotlin`, and Spring Boot registers that module into its own `ObjectMapper` the
moment it is on the classpath, which loads Kotlin reflection into a service that never calls the
model. With enrichment running, both JVMs came to 396 MiB against the 400 MiB ceiling. CLAUDE.md
says to reject a dependency that needs more and to say so; this is the saying so.

`ClaudeEnrichmentProvider` calls the Messages API with Spring's `RestClient`, already on the
classpath for PNCP, and retries with Resilience4j, already there for the same reason. What the SDK
did for this one call is about a hundred lines: a JSON request with the schema built from the
`ProcurementSegment` enum, the refusal fallback field and beta header, the status codes sorted into
the three piles below, and exponential backoff with jitter on 429, 5xx and unreachable. The wire
format is pinned by `ClaudeEnrichmentProviderTest` against a stub, which is the same suite the SDK
version passed.

### The model: configurable, defaulting to the most capable current one

`claude-opus-5-5` by default, at low effort, which is the documented fit for a short
classification. The model is one environment variable, `RADAR_ENRICHMENT_MODEL`, because the price
across the tiers differs by about forty times and `claude-haiku-5-5` is the obvious cost lever.
Choosing a smaller model is a quality decision, and this service does not make it silently. The
provider drops the refusal fallback on its own for Haiku, which has none.

### Consequences

- Good, because a provider outage delays classification and loses nothing.
- Good, because the worst case bill is a configured number of calls a day, not a function of how
  much PNCP published.
- Good, because every outcome is counted, `radar.enrichment.outcome` by outcome and
  `radar.enrichment.tokens` by kind, so the bill can be read off the metrics.
- Bad, because a notice published right after a run waits up to an hour to be classified. Scoring
  treats it as pending meanwhile, which is the case ADR 0006 designed for.
- Bad, because at the default ceiling and the measured intake, not every open notice is classified
  on its first day. Stage 06 is where enrichment becomes targeted at the notices near a profile's
  threshold, as ADR 0006 anticipated, which is a better use of the same ceiling.
- Bad, because the request and response shapes are written by hand, and an API change is ours to
  notice. The suite against a stub pins what is sent and read; the `anthropic-version` header pins
  what the API is asked to speak.

### Confirmation

`ProcurementEnrichmentTest` pins the order of cache, refusal memory and ceiling.
`ClaudeEnrichmentProviderTest` sorts every failure the API can produce into one of the two piles.
`JdbcEnrichmentBudgetIT` races twenty callers against the ceiling. `EnrichmentRunIT` runs it end to
end against PostgreSQL and a stubbed API.
