# Configuration, and which of it is evidence

Every tunable number in this system, with an honest label: **evidenced** by something recorded in
`docs/samples`, **estimated** from something evidenced, or **guessed** from convention.

This page exists because a repository that says which of its numbers are guesses is more useful
than one that presents all of them as engineering. Two of the defects in this codebase were numbers
that looked evidenced and were not — see [ADR 0007](adr/0007-canonical-content-hash-for-change-detection.md)
and [ADR 0008](adr/0008-virtual-threads-and-structured-concurrency-for-page-fetching.md).

## PNCP adapter — `radar.pncp.*`

| Setting | Default | Label | Basis |
| --- | --- | --- | --- |
| `page-size` | `10` | **Measured, and deliberately not raised** | PNCP also accepts `tamanhoPagina=50`, verified 2026-09-23: modality 8 over the same week came back as 69 pages instead of 344. Kept at 10 because **latency scales with page size** — time to first byte was 3.7s at 50 against 0.35–1.04s at 10 — so 5x fewer requests is roughly the same total server time in fewer, slower calls, and it cuts read-timeout headroom from ~10x to ~2.7x. Revisit with production latency in stage 8. See [ADR 0010](adr/0010-ingestion-runs-daily.md). |
| `max-pages-per-chunk` | `500` | **Measured against the largest chunk** | Caps *one* chunk: one publication date, one modality, one state. The largest is a peak day of modality 8 at about **71 pages**, so 500 is roughly 7x it. Renamed from `max-total-pages` when the cap stopped bounding a whole run; the value did not change. It no longer moves with the lookback — see [ADR 0010](adr/0010-ingestion-runs-daily.md). |
| `modality-codes` | `[4, 6, 8]` | **Two measured, one estimated** | Measured 2026-09-23 on SP over 2026-09-15..21: modality 6 is 24.4 pages a day, modality 8 is 49.1. **Modality 4 is an estimate** bounded at 4 a day from a single Thursday: its seven-day query failed four times, and a day-by-day retry hit 21 consecutive zero-byte hangs. Chunking makes that safe to configure — an underestimate fails one chunk against its cap instead of truncating a run. `ObservedPageVolume` refuses to price a modality nobody has measured at all. |
| `max-concurrent-requests` | `2` | **Measured, indirectly** | Was 8, a guess. PNCP answered 429 at 8 and at 2 when nothing spaced the requests (2026-12-08..11). The spacing below is what keeps PNCP from throttling now; this only bounds how many requests are in flight while PNCP is slow. |
| `connect-timeout` | `2s` | **Measured (n=5, 2026-09-23)** | Observed connect took 0.05–0.09s. 2s is over 20x the slowest measurement, which is generous on purpose: a connect that is merely slow should not fail, and a connect that never completes is what this bounds. |
| `read-timeout` | `20s` | **Measured twice** | Was 10s, about 10x the 0.35–1.04s time to first byte measured on 2026-09-23. On 2026-12-08..11 normal answers took 8.4–14.3s and 10s cancelled most of them. 20s is about 1.4x the slowest normal answer seen and a third of PNCP's own ~60s gateway give-up, so it still bounds the zero-byte hangs (60s, ~7min) that are the reason to keep it low. |
| `operation-deadline` | `15m` | **Arithmetic** | Was 5m, sized for 8 unpaced requests at a time. At one request every 3s a run now covers up to ~300 pages, about one day of the configured scope (four publication dates × ~77 pages); chunks it does not reach stay pending for the next run, and the three-hourly schedule gives eight runs a day. The lock is twice this, 30 minutes, well inside the three hours between runs. Guarded by `PncpRunIsBoundedTest`. |
| `min-request-interval` | `3s` | **Measured (2026-12-14)** | PNCP throttles bursts, not a documented quota: twelve requests in about two seconds were answered and the thirteenth got a 429; thirty requests three seconds apart were all answered. Shared by every thread in the service, so concurrency cannot add up to a burst. See `RequestPacer`. |
| `rate-limit-cooldown` | `60s` | **Measured, rounded up** | How long every request waits after a 429 with no `Retry-After`, which is how PNCP answers. Measured 2026-12-14: polled every 5s after the 429, PNCP kept refusing for about 30s. A minute leaves room for polling having extended it and costs one minute of a fifteen minute run. A `Retry-After`, if PNCP ever sends one, wins, capped at the run's deadline. |
| `--enable-preview` | on the Dockerfile `ENTRYPOINT` | **Not a tunable** | `StructuredTaskScope` is a preview API in Java 21 and the image cannot run without the flag. Deliberately *not* in `JAVA_TOOL_OPTIONS`: docker compose sets that variable and replaced it wholesale, which stripped the flag and broke startup once. An entrypoint is the one place no orchestrator clobbers by accident. Guarded by `PreviewFlagWiringTest` at build time and `PreviewFeatures.requireEnabled()` at boot. See [ADR 0008](adr/0008-virtual-threads-and-structured-concurrency-for-page-fetching.md). |
| `user-agent` | project + repo URL | n/a | Not a tunable. PNCP is run by a public body and being identifiable costs nothing. |

### Measurement, 2026-09-23: normal latency, two hangs, and a 65% failure rate

Five calls to `contratacoes/publicacao`, at `page-size: 10`:

| | connect | time to first byte |
| --- | --- | --- |
| range across 5 calls | 0.05–0.09s | 0.35–1.04s |

Separately, **two calls accepted the connection and sent zero bytes** — once for over 60 seconds, once
for nearly 7 minutes — and the same query answered in about a second minutes later.

**Of 42 calls made to that endpoint on 2026-09-23, 36 failed**, in two distinct modes: fast 5xx,
and zero-byte hangs. An earlier sample of 17 that afternoon had 11 failures and broke down as:

| Failure | Count |
| --- | --- |
| HTTP 504 | 5 |
| HTTP 502 / 503 | 3 |
| Zero-byte hang (>60s, and ~7min) | 2 |
| HTTP 500 | 1 |
| **Total failed** | **11 of 17** |

One 504 took **70 seconds** to arrive, which puts PNCP's own gateway give-up at about a minute — so
a client read timeout above 60s would be waiting for a gateway that has already stopped waiting.

Modality 4's seven-day query failed four times, and a day-by-day retry hit **21 consecutive
zero-byte hangs at 60s across all seven days** — including 2026-09-17, which had answered in 0.73s
earlier the same day. That rules out a poison day and leaves PNCP degradation.

**This is the measurement that decided the chunk design.** Under all-or-nothing a run needed every
one of 235 to 335 pages to succeed; at this failure rate, and with failures that are not perfectly
clustered, that succeeds exponentially rarely. Under chunks the pages that did succeed are kept.

Recovery was inconsistent: one retry series **recovered after two failures 15 seconds apart**, and
another **had not recovered after about two minutes**. One afternoon is not a baseline. What it is
enough to conclude is that **PNCP instability is routine rather than exceptional**, which is an
argument about the *schedule* — see [ADR 0010](adr/0010-ingestion-runs-daily.md) — and not about
these two numbers.

That pair of facts is what promotes both timeouts from convention to measurement. A normal response
arrives in about a second, so 10s is roughly ten times the slowest observed; and the hangs are
precisely the failure a read timeout exists for. **The hangs argue for keeping the value low, not for
raising it**: a client that waits out a 7-minute silence has turned a fast failure into a stalled
run.

### Observation, 2026-12-08 to 12-11: PNCP got slower, and now rate limits

A local run of the whole stack against the real PNCP, SP, the three configured modalities:

- **Latency.** Three direct requests for one page took **8.4s, 9.8s and 14.3s**, against 0.35 to
  1.04s measured in September. The 10s `read-timeout` cancelled most calls, and the circuit
  breaker opened.
- **Rate limiting.** PNCP answered **429** at 8 concurrent requests, and still did at 2. The
  retry, three attempts from a 200 ms base, is sized for a blip, not for a rate limit, and does not
  read `Retry-After`.
- **Consequence.** In three days only 7 of the first 12 chunks completed, and four publication
  dates left the window uncollected. The system reported each of them as a coverage gap at ERROR,
  which is the line the production alarm watches, so nothing was lost quietly; but it was lost.

**Addressed on 2026-12-14**, by the owner's decision. The limit was measured first: PNCP answers
twelve requests in a burst of about two seconds and refuses the thirteenth with a 429 that carries
no `Retry-After`, for about thirty seconds; thirty requests three seconds apart all succeed. So the
client now spaces every request three seconds apart across the service (`min-request-interval`),
holds every request for a minute after a 429 (`rate-limit-cooldown`, or `Retry-After` when sent),
and no longer lets a 429 open the circuit breaker, which had been skipping every chunk after the
first few refusals. Concurrency went to 2, the read timeout to 20s, the run deadline to 15 minutes
and the retry backoff to start at 1s; each row above says why. See
[ADR 0022](adr/0022-pncp-requests-are-paced-across-the-service.md).

### Observation, 2026-09-22: the 504 that started the investigation

Not evidence for a timeout value. Recorded because it is evidence of something else.

On 2026-09-22 the live smoke test began failing against `contratacoes/publicacao`. Investigation
from outside the JVM found:

- a direct request to the same URL returned **504 Gateway Timeout after about 70 seconds**;
- TCP to `pncp.gov.br:443` connected normally, so the host was reachable and the failure was
  upstream of the origin rather than a network problem;
- the same query had succeeded roughly an hour earlier, returning `totalRegistros: 1891`.

**This is not a basis for tuning `read-timeout`.** A 504 from a gateway is unavailability, not
latency: the origin never answered at all, so the number 70 measures how long PNCP's own
infrastructure waits before giving up, not how long a healthy response takes. Raising a client
timeout to accommodate it would record false evidence and would make a healthy client wait longer
for answers that are not coming.

What it *is* evidence for: **PNCP has bad days.** The adapter behaved correctly — it bounded the
wait, retried, exhausted its budget and failed in about 61 seconds, which is three read timeouts
plus backoff. Worth carrying into stage 4: the scheduler must expect an entire invocation to fail,
and must not treat a failed run as an empty day.

## Discovery — `radar.discovery.*`

| Setting | Default | Label | Basis |
| --- | --- | --- | --- |
| `lookback-days` | `3` | **Judgement, with measured cost and a plan to replace it** | Four calendar days per run, since the bounds are inclusive. A date is covered only by a cycle that ran *after* it closed, so a lookback of N buys N covering cycles: 3 survives **two** consecutive lost days. Sized against this project's single instance being down, not against PNCP. No longer coupled to the cap. The `late_arrival` distribution replaces this judgement with a reading; see [ADR 0010](adr/0010-ingestion-runs-daily.md). |
| `states` | `[SP]` | **Product decision, and load-bearing** | SP is the scope this project serves. It was `[]`, meaning every state, which PNCP accepts as an omitted `uf`. The configured scope is what the budget tests price, and the discovery job now **refuses to start** with an empty set rather than attempting a national run: that needs a different invocation shape, recorded as a design limit in [ADR 0010](adr/0010-ingestion-runs-daily.md). |

### What the lookback overlap actually costs

An earlier note in this repository said re-reading a day "costs nothing, because the consumer
deduplicates on content hash". **That is true for storage and false for requests**, and the
difference matters because PNCP is a public API that has already been observed falling over.

Measured volume, SP at `page-size: 10`, all on the week of 2026-09-15..21 (measured 2026-09-23):

| Modality | Pages | Pages per day | Configured? |
| --- | --- | --- | --- |
| 6, Pregão eletrônico | 171 | **24.4** | yes |
| 8, Dispensa | 344 | **49.1** | no |
| 4, Concorrência eletrônica | — | **≤ 4** (estimate) | no |

**A lookback of 2 days is 3 calendar days of pages, not 2.** `dataInicial` and `dataFinal` are
inclusive and the window is `today-2` through `today`. Counting 2 was an arithmetic error in the
margin test, and at these volumes it was the difference between the check passing and failing.

| | pages per run |
| --- | --- |
| One day, SP, modality 6 | 24 |
| **The configured window (3 calendar days)** | **73** |
| The overlap alone, per run | **49** |

So the overlap is **200 percent overhead on the minimum** — two redundant days on every run, not
one. It is still worth paying: a single missed run without it loses a day of notices permanently,
and a lost notice is the one failure this system exists to prevent. Given how often PNCP was
observed failing, that redundancy is the cheapest insurance here. But it is a real recurring cost
against somebody else's infrastructure and it should be stated as one.

### Why the schedule is daily, and what sub-daily would cost

Decided in [ADR 0010](adr/0010-ingestion-runs-daily.md), which also records what would change the
answer and the lookback/cap coupling below.

**PNCP's query granularity is a calendar date.** `dataInicial` and `dataFinal` are `yyyyMMdd`, so the
narrowest window obtainable is one whole day. A run at any interval therefore fetches at least a
full day of pages, and running more often than daily re-fetches the same pages:

| Schedule | Runs per day | Pages per day |
| --- | --- | --- |
| **Daily** | 1 | **73** |
| Every 6 hours | 4 | 293 |
| Hourly | 24 | 1,757 |

Sub-daily *scheduling* multiplies request cost linearly and buys at most one day of freshness,
against a median proposal window of 14 days. Daily is the interval the API's own granularity argues
for.

**Attempting more often is a different question from fetching more often**, and one attempt a day is
fragile against an API that failed 11 of 17 calls in an afternoon. ADR 0010 proposes attempting
every three hours while still fetching at most once a day, guarded on whether today's window has
already succeeded. That leaves this table unchanged when PNCP is healthy.

### The window and the fan-out cap are checked against each other

A lookback wide enough to need more pages than `max-total-pages` would throw on **every** run and
never once succeed — a configuration deadlock. Two things close it:

- At runtime, `PncpFanOutTooLargeException` already says to narrow the date range rather than raise
  the cap, so the failure is at least legible.
- At build time, `DiscoveryWindowFitsTheFanOutCapTest` binds the real configuration and prices the
  **configured** scope through `ObservedPageVolume`, failing if the window exceeds the cap or comes
  within a 1.5x margin of it.

`ObservedPageVolume` **refuses to estimate.** A state or a modality nobody has ever measured makes
it throw — *"no page volume has ever been observed for RJ, and SP's figures are not a stand in for
it. Measure it before configuring it."* — so widening the scope fails the build rather than being
discovered from the traffic. That refusal replaced a national extrapolation which had been gating a
configuration that was not national.

**The current margin is comfortable, and it is comfortable because the scope is one state.** The
defaults need 73 pages of a 500 cap, clearing the 1.5x assertion at 110. The same window nationally
needs about 440, which passes the cap and fails the margin — which is why national scope is recorded
in ADR 0010 as a limit requiring a different invocation shape, rather than as a bigger cap.

## Consumer — `radar.consumer.*`

| Setting | Default | Label | Basis |
| --- | --- | --- | --- |
| `enabled` | **`true`** | **Load-bearing default** | On unless explicitly switched off. It exists because the two halves of this service can be deployed apart — a producer-only instance needs no queue, a consumer-only one drains a backlog without discovering more work. **Off in production is a silent outage:** everything starts, every health check passes, and the queue fills until retention discards the oldest messages. Guarded twice: `ConsumerIsOnByDefaultTest` asserts the default cannot be flipped unnoticed, and the application logs a WARN at startup when it is off. |
| `visibility-timeout` | `30s` | **Reasoned** | One database round trip is milliseconds, so this is about 100x the expected handling time. It is also the **base of the transient-failure backoff**, which is why it is not simply as small as possible. |
| `max-receive-count` | `3` | **Guess, deliberately low** | A poisoned message should stop being retried quickly and become visible. Safe only because a database outage no longer consumes these. |

### What the three receives actually cover

The backoff multiplies the visibility timeout by twenty on each failed receive, and the last receive
is not extended at all ([ADR 0013](adr/0013-backoff-is-sized-by-attempts-not-waits.md)):

| Receive | Then hidden for | Next attempt |
| --- | --- | --- |
| 1 | 30s | at 30s |
| 2 | 10 min | at **10 min 30s** |
| 3 | not extended: the last receive | none; the redrive policy takes it |

**Span between the first attempt and the last: 10 minutes 30 seconds**, against **an RDS single-AZ
maintenance reboot, which is typically one to three minutes** and occasionally longer when the OS is
patched. That leaves roughly 3x margin over a typical reboot.

The span counts only waits that are followed by another attempt. A wait set on the third receive
would only postpone the dead letter queue: SQS moves a message there when a receive beyond
`max-receive-count` is attempted. Until ADR 0013 the multiplier was four and that third wait was
counted, which made 30s + 2 min + 8 min look like ten and a half minutes while the attempts actually
spanned two and a half.

Without the backoff the same three receives finish in **90 seconds**, which is shorter than the
thing they are supposed to survive — a message in flight during any ordinary maintenance window
would be dead-lettered. Extending the visibility does not consume a receive; it only delays the
next one.

Two consequences worth keeping in mind before changing anything here:

- **`max-receive-count: 3` is not the 90-second budget it looks like.** It is about ten minutes for
  a transient failure and about ninety seconds for poison, which is the whole point.
- **`visibility-timeout` scales the entire backoff**, since it is the base. Moving it from 30s to
  60s makes the span 21 minutes, not 11.

An outage longer than ten and a half minutes still dead-letters, and that is intended: at that point
an operator should know, and redrive is safe because the consumer is idempotent. See
[the runbook](runbook.md).

## Resilience — hardcoded in `PncpPageClient`

| Setting | Value | Label |
| --- | --- | --- |
| retry attempts | `3` | **Guess** — convention |
| retry backoff | `1s`, ×2, jitter `0.5` | **Reasoned** — was 200ms; raised to the "defensible change" recommended below once PNCP was seen rate limiting. A 429 waits on the pacer's hold, not on this. |
| breaker sliding window | `20` calls | **Guess** |
| breaker minimum calls | `10` | **Guess** |
| breaker failure threshold | `50%` | **Guess** |
| breaker open duration | `30s` | **Guess** |

These four breaker values are smaller than Resilience4j's defaults (100 / 100 / 50% / 60s) because
per-invocation call volume here is low. That reasoning is sound and the numbers are still taste.

### How long the retries actually cover

*Written when the backoff started at 200ms; it now starts at 1s, so every wait below is five times
longer (1.5–4.5s in total), which is the change this section recommended.*

`maxAttempts(3)` with `ofExponentialRandomBackoff(200ms, 2.0, 0.5)` gives two waits, each
randomised ±50%:

| | base | actual range |
| --- | --- | --- |
| wait after attempt 1 | 200ms | 100–300ms |
| wait after attempt 2 | 400ms | 200–600ms |
| **total backoff** | 600ms | **300–900ms** |

Wall clock for the whole series depends entirely on how PNCP fails:

| Failure mode | Time per attempt | Whole retry series |
| --- | --- | --- |
| Fast 5xx (500/502/503) | ~0.3s | **~1.5s** |
| Zero-byte hang, or a 504 slower than the read timeout | 10s | **~30.6s** |

**So against the failures that actually dominate, the retry series is over in about a second and a
half** — well inside any outage. The 30s figure only appears when the read timeout is doing the
work, which is an accident of that timeout rather than a retry budget.

Measured against what PNCP did on 2026-09-23: one series **recovered after two failures 15 seconds
apart**, which this configuration would have missed by an order of magnitude; another **had not
recovered after two minutes**, which no per-page retry should be trying to cover.

**Recommendation: do not stretch this to 30 seconds.** Reasons, in order of weight:

1. It would cover one of the two observed recoveries and neither is a baseline.
2. The fan out holds a concurrency permit for the whole series. Eight pages each waiting out 30s
   turns a fast, honest failure into a slow one, and the first-failure latch means the run is
   already doomed by then anyway.
3. The circuit breaker opens after 10 recorded calls, so during a real outage only the first handful
   of pages get their full retry budget regardless of how generous it is.
4. **Riding out an outage is the schedule's job, not the retry's.** A three-hourly re-attempt covers
   both the 15-second case and the two-minute case, and costs nothing when PNCP is healthy. See
   [ADR 0010](adr/0010-ingestion-runs-daily.md).

If the per-page budget is to move at all, the defensible change is small: initial backoff `200ms` →
`1s`, keeping 3 attempts and ×2, giving 1.5–4.5s. That covers a genuine blip without pretending to
survive an outage. **Applied on 2026-12-14**, with the rate limit fix above.

### What an open circuit does to a run in progress

The breaker records each *attempt*, not each fetch, because it sits inside the retry. At a 65%
failure rate it reaches its 10-call minimum within roughly the first two attempt-rounds of the eight
concurrent first-page fetches, and opens.

**Nothing published, nothing half-done.** `StructuredFanOut` throws rather than returning what it
managed, so `PncpProcurementSource.fetchChunk` throws, so `ProcurementDiscoveryJob` never reaches
the publish loop for that chunk. A failed chunk publishes **zero** messages and stays pending;
since stage 04 the chunks after it are still attempted. There is no partial state to reconcile —
only a run that did not happen.

**The lookback recovers it.** A notice published on day D is inside the window of the runs on D,
D+1 and D+2, because the window is three calendar days:

| Run day | Window | Covers D? |
| --- | --- | --- |
| D | D-2 … D | yes |
| D+1 | D-1 … D+1 | yes |
| D+2 | D … D+2 | yes |
| D+3 | D+1 … D+3 | **no** |

So **two consecutive failed days lose nothing**: the run on D+2 still covers D. The cost is
freshness — a notice found two days late has lost about 14% of a 14-day proposal window, and the
deadline rule scores it slightly lower rather than missing it.

**The third consecutive failed run is the one that loses data**, and it loses day D permanently and
silently. That is the real argument for re-attempting within the day rather than for a wider
lookback: three failed days in a row is unlikely, and a lost notice is the one failure this system
exists to prevent.

### Considered and deferred: lowering `minimumNumberOfCalls`

Raised on 2026-09-22 and deliberately not done.

At 10, the breaker cannot open until ten calls have been recorded. The breaker sits inside the
retry, so each attempt counts, and eight concurrent page fetches reach ten around their second
attempt — by which point the fan out has usually already cancelled itself, because the first job to
exhaust its retries kills the run. **Within a single invocation the breaker opens at roughly the
moment it has stopped mattering.** Lowering it to about 4 would make it bite during a fan out
rather than after one.

It was deferred because of what it trades. A genuinely isolated blip — one page, one bad moment —
would trip the breaker, and with a 30 second open window that turns one failed page into one
skipped invocation. **It converts a partial failure into a total one**, and there is no evidence
yet about how PNCP actually fails: whether its bad moments are isolated or wholesale. The
observation above is a single data point of the wholesale kind.

Across invocations the breaker already works well, which is the case that matters most once a
scheduler is driving this: the client is a singleton, so a run a minute after a failure finds the
circuit open and fails immediately instead of repeating the discovery.

Revisit when there is production evidence about the shape of PNCP's failures. Until then this is a
decision on record rather than an untouched default.

## Enrichment — `radar.enrichment.*`

What a model call costs, and what stops the bill from growing. The design is in
[ADR 0016](adr/0016-enrichment-is-a-scheduled-job-with-a-call-ceiling.md) and the cache in
[ADR 0015](adr/0015-enrichment-cache-in-postgresql.md).

| Property | Value | Status | Why |
| --- | --- | --- | --- |
| `enabled` | **`false`** | **Load-bearing default** | Off unless asked for: a clone without a provider runs everything else, and starting the compose stack spends nothing. On against a remote provider without `RADAR_ENRICHMENT_API_KEY` **refuses to start** rather than answering every hourly run with a 401; a local Ollama needs no key. `EnrichmentConfigurationTest` pins all three. |
| `base-url` | Groq's, `https://api.groq.com/openai/v1` | **Product decision** | Any OpenAI-compatible chat completions API. Groq in production; Ollama locally at `http://localhost:11434/v1`. No Anthropic model is used; see [ADR 0020](adr/0020-enrichment-runs-on-open-models-groq-or-ollama.md). |
| `model` | `openai/gpt-oss-20b` | **Read from Groq's docs, 2026-12-08** | Groq's cheapest listed production model that holds a strict JSON schema: $0.17 per million input tokens, $0.36 per million output. Locally, a small model such as `llama3.2:3b`. |
| `response-format` | `json_schema` | **Reasoned** | Where the model supports a strict schema the provider holds it to the vocabulary. `json_object` for models that only promise valid JSON, most local ones; the prompt spells the shape out and the answer is checked either way. |
| `reasoning-effort` | `low` | **Reasoned** | Sent as `reasoning_effort` to reasoning models such as gpt-oss. A fifteen-way classification of one sentence needs little. Blank for models without it. |
| `max-tokens` | `2048` | **Reasoned** | The answer is a few dozen tokens of JSON; the rest is room for reasoning, which counts against this. An answer cut off here is a failure, counted, and declined on the third. |
| `calls-per-day` | `200` | **Guess, bounded by arithmetic** | At most this many calls in **any 24 hours**, attempted, whatever they return. A rolling window, not a calendar day, so it cannot be spent twice across midnight. Below the intake on purpose, and inside Groq's free tier for the default model (below). `0` pauses enrichment without a deploy. |
| `batch-size` | `20` | **Reasoned** | Per hourly run. 24 runs of 20 could ask for 480, so the ceiling above is what binds, and a run never holds a connection for long. |
| `timeout` | `60s` | **Guess** | Seconds on Groq; a local model on a laptop can take longer. A minute is an outage, and the run stops. |
| `max-retries` | `2` | **Reasoned** | 429, 5xx and a broken connection are retried with exponential backoff and jitter from 2s, so a call takes at most three attempts. Groq's free tier answers 429 at its per-minute limits, so this is common. A 400, 413 or 422 is not retried: the same request gets the same answer. |
| schedule | hourly at `:47` | **Reasoned** | Thirty minutes from discovery's `:17`, so the two never compete for the five connections. |

### What the ceiling costs

**Estimated, not measured.** No production call has been made yet; `radar.enrichment.tokens` will
replace these figures with readings. A call is about 700 input tokens (the system prompt with the
fifteen segments, the schema, the text) and, at low reasoning effort, up to roughly 200 output
tokens.

| Where | Per call | At the 200 ceiling |
| --- | --- | --- |
| Groq free tier, `openai/gpt-oss-20b` | nothing | about 180,000 tokens a day, inside its 200,000 tokens and 1,000 requests a day |
| Groq paid, `openai/gpt-oss-20b` ($0.17 / $0.36 per MTok) | ~$0.0002 | ~$0.04 a day, ~$1.20 a month |
| Ollama, on a developer's machine | nothing but the machine's time | not a production option: the t3.micro has no memory for a model |

Groq's free tier also limits a minute: 30 requests and 8,000 tokens for this model, so a run of
20 calls at about 900 tokens can meet the token limit within the minute. Those calls answer 429
and are retried with backoff, and a run that still cannot finish stops and leaves the rest for the
next hour. The limits were read from console.groq.com/docs/rate-limits on 2026-12-08 and are
Groq's to change; the account's own limits page is the authority.

The intake figure is the measured page volume for SP at 10 notices a page (see the PNCP section),
before deduplicating identical texts, which only lowers it.

## Matching — `radar.matching.*`

The hourly re-score of every open notice against every profile, in `radar-api`. The design is in
[ADR 0017](adr/0017-matching-rescores-the-open-window-hourly.md).

| Property | Value | Status | Why |
| --- | --- | --- | --- |
| `enabled` | **`true`** | **Load-bearing default** | Costs only database time. Off, matches silently stop following new notices, classifications and profile edits. |
| `cron` | `0 57 * * * *` | **Reasoned** | Ten minutes after enrichment's `:47`, so a notice classified this hour is scored this hour. Overridable for operators and measurements. |
| lock | 30 minutes | **Reasoned** | A run is seconds of database time; the lock only has to outlast it and stay short of the next run. |

### What a run costs

Notices times profiles evaluations, all in memory, and writes only for pairs that change in kind.
At the measured SP intake the open window is a few thousand notices: with ten profiles, tens of
thousands of evaluations an hour, which is milliseconds of CPU. The design limit is in the ADR.

## Notifications — `radar.notifications.*`

The match digests by email, in `radar-api`. The design is in
[ADR 0023](adr/0023-match-digests-by-email-over-plain-smtp.md).

| Property | Value | Status | Why |
| --- | --- | --- | --- |
| `enabled` | **`false`** | **Load-bearing default** | Sending needs a relay and a verified sender. Switched on, a missing `from`, `smtp.host` or `console-url` stops the startup rather than the first run. |
| `cron` | `0 10 8,13,18 * * *` | **Reasoned** | Thirteen minutes after matching's `:57`, three times a day. A dispensa's window is days, so hourly would gain hours and cost up to twenty-four messages a day. |
| `from` | `${RADAR_MAIL_FROM:}` | **Required when on** | With Resend, an address on a domain verified there; otherwise Resend sends only to the account owner. |
| `console-url` | blank | **Required when on** | Linked from every digest; an absolute http or https address. No default, so a digest never links to somebody's localhost. |
| `smtp.host`, `smtp.port` | blank, `587` | **Required when on** | Resend is `smtp.resend.com`, 587 with STARTTLS or 465 with SSL. |
| `smtp.username`, `smtp.password` | blank | **Secret** | Resend: user `resend`, an API key as the password. Blank username means no authentication, as Mailpit locally. |
| `smtp.start-tls`, `smtp.ssl` | `true`, `false` | **Reasoned, checked at startup** | STARTTLS is required, not opportunistic, so a relay that cannot upgrade is refused rather than spoken to in clear; `ssl` is for port 465, which accepts nothing else. One or the other, never both, and credentials are refused on a connection with neither. Server identity is checked either way. |
| digest size | 20 entries | **Reasoned** | One screen of a phone's mail app. The rest is counted and covered, not held back. |
| SMTP timeouts | 10s connect, read and write | **Reasoned** | A relay slower than that is down for this run; the next one is hours away and nothing is lost. |

Locally, `docker compose` runs Mailpit, which keeps every message instead of delivering it:
`RADAR_NOTIFICATIONS_ENABLED=true docker compose up`, then read the digests at
<http://localhost:8025>. For Resend, set `RADAR_SMTP_HOST=smtp.resend.com`,
`RADAR_SMTP_PORT=587`, `RADAR_SMTP_STARTTLS=true`, `RADAR_SMTP_USERNAME=resend`,
`RADAR_SMTP_PASSWORD=<api key>` and `RADAR_MAIL_FROM=<address on the verified domain>`.

## HTTP API — `radar.admin-token`

| Property | Value | Status | Why |
| --- | --- | --- | --- |
| `admin-token` | `${RADAR_ADMIN_TOKEN:}` | **Secret, blank by default** | The operator's token: registers companies, issues keys and creates operator accounts. Blank means it does none of it, which is the safe default. Compared in constant time. |
| `accounts.sign-up-enabled` | **`false`** | **Load-bearing default** | Whether companies register themselves. Emails are not verified yet, so it stays off on the internet ([ADR 0024](adr/0024-accounts-with-a-password-and-a-session-cookie.md)). Local compose switches it on. |
| `accounts.secure-cookie` | **`true`** | **Load-bearing default** | The session cookie travels over HTTPS only. Local compose, on plain HTTP, switches it off. |
| session length | 30 days | **Judgement** | From sign in, not extended by use. |
| sign ins | 5 in 15 minutes per email and address, 50 per email, 20 a minute per address | **Judgement** | Enough for a typo, useless for guessing, and no way for a stranger to lock an owner out with five guesses. In memory, for one instance. |
| sign ups | 5 an hour per address, 30 for everyone | **Judgement** | Far above a pilot's demand, far below a flood. |
| password hash | PBKDF2-HMAC-SHA512, 210,000 | **Measured** | OWASP's cost, and half the time of SHA-256 under this image's flags. |
| match page size | 1 to 100, default 20 | **Reasoned** | A profile has a few hundred matches at most; offset paging is not a cost at that size. |

## Memory, measured with the listener live

The constraint is a t3.micro: 1 GB of RAM, two JVMs at `-Xmx256m`, and a stated ceiling of **400
MiB** for the pair before this stops being viable.

Measured 2026-09-23, `docker compose up`, both services healthy and idle, two readings about two
and a half minutes apart:

| Container | RSS | Note |
| --- | --- | --- |
| `radar-api` | **157.4 MiB** | unchanged in substance since stage 1 |
| `radar-ingestion` | **193.1 MiB** | now carries JDBC and HikariCP, ShedLock, and the SQS listener container |
| **Both JVMs** | **350.5 MiB** | **against a 400 MiB ceiling** |
| `radar-postgres` | 28.9 MiB | local only; production uses RDS |
| `radar-localstack` | 421.3 MiB | local only; production uses real SQS |

Re-measured 2026-12-08 the same way, after the code quality pass (see
[code-quality-pass-2026-12.md](code-quality-pass-2026-12.md)), second of two readings 2.5 minutes
apart:

| Container | RSS | Change |
| --- | --- | --- |
| `radar-api` | **146.0 MiB** | -11.4 MiB; its code did not change, so read this as run-to-run noise |
| `radar-ingestion` | **193.4 MiB** | +0.3 MiB, with `shedlock-spring` removed and JaCoCo kept out of the image |
| **Both JVMs** | **339.4 MiB** | **against a 400 MiB ceiling** |

The pass neither spent nor freed anything measurable. The planning figure stays the higher of the
two, 350.5 MiB.

**Under the ceiling, with about 50 MiB of headroom — roughly 12%.** That is not much. The things
that would spend it:

- another Hikari pool, or raising `maximum-pool-size` above 5;
- a second SQS listener container, since each has its own polling threads and buffers;
- anything that adds a framework rather than a class.

### Stage 05: enrichment, measured twice, and the first version rejected

Measured 2026-12-08 in compose, with enrichment switched on against a stub of the Messages API and
its cron overridden to every minute, so that the readings include the request path rather than an
idle client. Eight readings 30 seconds apart; the figure is the median.

| `radar-ingestion` | RSS | Verdict |
| --- | --- | --- |
| With the provider's official Java SDK, enrichment **off** | about 216 MiB | +23 MiB for a feature nobody switched on |
| With the provider's official Java SDK, enrichment **running** | about 241 MiB | both JVMs at **396 MiB**, against a 400 MiB ceiling: **rejected** |
| With plain HTTP over the existing `RestClient`, enrichment **running** | **195.6 MiB** | +2 MiB on stage 04: **kept** |

`radar-api` read 147.1 MiB in the same run, so **both JVMs: 342.7 MiB** with enrichment working.

The SDK cost was paid even switched off because it brings the Kotlin runtime and
`jackson-module-kotlin`, and Spring Boot registers that module into its own `ObjectMapper` as soon
as it is on the classpath. The decision and the alternatives are in
[ADR 0016](adr/0016-enrichment-is-a-scheduled-job-with-a-call-ceiling.md). The planning figure stays
the highest reading that shipped, 350.5 MiB, until stage 06 below.

### Stage 06: matching in radar-api

Measured 2026-12-08 the same way, with matching overridden to run every minute against one profile
and enrichment running against the stub. Eight readings 30 seconds apart, median:

| Container | RSS | Change |
| --- | --- | --- |
| `radar-api` | **161.4 MiB** | +14.3 MiB: scheduling, ShedLock, four JDBC adapters and the scoring run |
| `radar-ingestion` | **198.3 MiB** | +2.7 MiB, within run-to-run noise |
| **Both JVMs** | **359.7 MiB** | **against a 400 MiB ceiling** |

That is the highest reading yet, so it becomes the planning figure: **40 MiB of headroom, 10%**.

### Enrichment on open models (ADR 0020)

Switching the provider from Claude to Groq's OpenAI-compatible API changed one class for another
of the same size, and no dependency. Measured anyway, as CLAUDE.md asks, 2026-12-08, with
enrichment running every minute against a stub of the chat completions API and matching against
one profile, eight readings, median: `radar-ingestion` **197.0 MiB**, `radar-api` 163.0 MiB, both
JVMs **360.0 MiB**. Unchanged within run-to-run noise.

### A longer run reads higher

The same local run, read right after the stack resumed from a host sleep, with matching and
enrichment having run for a while against real data: **radar-api 191.9 MiB, radar-ingestion 199.5
MiB, both JVMs 391.4 MiB**, against the 400 MiB ceiling. The short measurements above, taken
minutes after start, read 30 to 40 MiB lower for radar-api: the heap grows towards `-Xmx` as the
JVM runs, and resident memory follows it. One reading, so not a planning figure yet, but it says
the ceiling is closer than the planning figure suggests. Before production the heap needs either a
lower `-Xmx` or a collector that returns memory, measured over hours, not minutes.

### Stage 07: the HTTP API, and GraphQL measured out

GraphQL was measured first, in the same radar-api image, idle, six readings each: **145.6 MiB
without it, 172.1 MiB with `spring-boot-starter-graphql` and a one-field schema**. 26.5 MiB, two
thirds of the headroom, so it was not added; see
[ADR 0018](adr/0018-a-rest-api-with-api-keys-and-no-graphql.md).

The REST API itself, measured with matching and enrichment running every minute and the match
list requested every 30 seconds, eight readings, median:

| Container | RSS |
| --- | --- |
| `radar-api` | **157.5 MiB** |
| `radar-ingestion` | **194.0 MiB** |
| **Both JVMs** | **351.5 MiB** |

**One reading that does not fit, recorded rather than dropped.** On the first start of the whole
stack, radar-ingestion read 225 to 229 MiB for four minutes, with the same image that measured 198
MiB in stage 06 and 194 MiB after the container was recreated. Nothing in its logs explains it.
Taken at face value it would put both JVMs near 385 MiB. The first measurement on the real
instance, after the first apply (infra/README.md), has to settle this before the box is trusted.
Stage 07 adds the HTTP API to `radar-api`, the lighter of the two. **Whatever is added next should
be measured before it is merged, not after**, which is how the SDK was caught.

### Stage 09: the web console, measured as an A/B

Measured 2026-12-14 on the same compose stack, the `radar-api` image built from `main` and then the
one with the console, each recreated, given a minute, then read eight times 30 seconds apart while
the console's five files, the profile list and a page of matches were requested before every
reading:

| `radar-api` image | Readings | Median |
| --- | --- | --- |
| `main`, without the console | 157.6 to 160.4 MiB | **158.6 MiB** |
| With the console | 154.3 to 157.7 MiB | **155.9 MiB** |

No measurable cost: the difference is inside run-to-run noise, as expected of a few static files
served by a resource handler the service already had. See
[ADR 0021](adr/0021-a-web-console-served-by-radar-api.md).

### Stage 10: paced PNCP requests

Measured 2026-12-14 on the compose stack with the stage 10 image, discovery every ten minutes,
eight readings 30 seconds apart from a minute after start. Before the first discovery run
radar-ingestion read **200.7 to 201.9 MiB**, in line with the 194 to 199 MiB of stages 06 and 07
at the same age: a class with two longs and a lock costs nothing measurable.

Then discovery ran against the real PNCP for the first time in days, with no 429, and stored 547
new notices in a few minutes. radar-ingestion went to **240 MiB within two minutes and 281.5 MiB
after ten**, with a committed heap of only 56 MiB. That growth is outside the heap and predates
this stage, which only made it visible by letting discovery work; it is the subject of the next
section.

### Observation, 2026-12-14: radar-ingestion after almost six days

The same stack had been up since 2026-12-08, with enrichment and discovery on short local
schedules. **radar-ingestion read 296.6 MiB** (`ps` inside the container: 314 MB resident), against
its 320 MiB container limit and the 199.5 MiB read after the longer run above. Nothing about
radar-ingestion changed in between, and it read the same before and after Ollama was stopped for
this measurement.

With `-Xmx256m` the heap is allowed to grow that far, and it is not handed back: the short
measurements in this document were all taken before the heap had grown. Taken with radar-api's
reading above, **both JVMs come to about 452 MiB, over the 400 MiB ceiling.** This is the
production risk to settle before the first apply, not after it:

- size the heap to what the service needs rather than to the ceiling (a lower `-Xmx`, measured
  over days, not minutes), and cap what lives outside it (metaspace, thread stacks, direct
  buffers), for both services;
- or let the JVM return unused heap (G1's periodic collection), and measure whether that holds;
- then measure for days on the real instance, as infra/README.md already asks for the first
  apply.

Only the two JVMs count toward the ceiling. Postgres is RDS in production and LocalStack does not
exist there; both appear above only because `docker compose up` runs the whole thing locally.

**Corrected the same day by stage 11, below: the heap was not what grew.** Read with `jcmd` from a
sidecar, the six day old process had a committed heap of 64 MiB, a quarter of `-Xmx`. The rest was
outside the heap.

### Stage 11: the JVM's own memory, capped, measured as an A/B

**What grows.** Native Memory Tracking on radar-ingestion, during and after one full day of
discovery (734 notices fetched and published, plus the consumer storing them):

| | Before (`-Xmx256m` only, 12 CPUs visible) | After (stage 11 flags, 2 CPUs) |
| --- | --- | --- |
| Container, `docker stats` | **301.6 MiB**, against a 320 MiB limit | **210.3 MiB** |
| Java heap, committed | 70 MiB | 66 MiB |
| Metaspace | 63 MiB | 53 MiB |
| Code cache | 40 MiB | 21 MiB |
| Other (direct buffers) | 41 MiB | 8 MiB |
| Threads | 78 | 56 |
| NMT total, committed | 273 MiB | 205 MiB |

Same image, same workload, the stage 10 code. One process each, run one after the other, with
today's chunks reset to pending and the discovery lock cleared before each, so both runs fetched
the same 734 notices; readings every 30 seconds through the run and two minutes after it.

**Why.** Three things lived outside the heap and were sized by the machine rather than by the
service:

- **Netty's pooled direct buffers.** The AWS SDK's asynchronous SQS client runs on Netty, which
  gives every event loop thread its own buffer arena and makes twice as many threads as it sees
  processors. The developer machine shows the container twelve; a t3.micro has two.
- **The JIT.** Tiered compilation keeps profiled and optimised copies of hot code. C1 alone
  compiles less, into half the code cache. These are I/O-bound services: a request waits on PNCP,
  SQS, PostgreSQL or the model, never on the CPU.
- **Thread stacks and metaspace**, unbounded by default.

**The decision**, in each image's `JAVA_TOOL_OPTIONS` and nowhere else:

| Flag | Why |
| --- | --- |
| `-Xmx256m` | Unchanged, as CLAUDE.md fixes it. The heap is not the problem: it stays at a quarter of this. |
| `-XX:+UseSerialGC` | What the JVM already picks under 1792 MB; written down so a bigger box cannot change it. |
| `-XX:TieredStopAtLevel=1` | C1 only: half the code cache, no C2 compiler threads. |
| `-XX:ReservedCodeCacheSize=64m` | Three times what C1 used. |
| `-XX:MaxMetaspaceSize=128m` | Over twice what either service uses; a leak fails loudly instead of eating the box. |
| `-Xss512k` | Half the default stack for platform threads; virtual threads do not use it. |
| `-XX:MaxDirectMemorySize=64m` | Eight times what Netty used with two processors. Netty takes its own limit from this. |
| `-XX:+ExitOnOutOfMemoryError` | Was only in the production compose file; a cap that is hit should restart the service, which `restart: unless-stopped` does. |

And `cpus: 2` on both JVM services in the local compose file. Production already has two vCPUs, so
this changes nothing there; locally it makes every measurement in this document a measurement of
the program that will run on the instance. Before it, local readings overstated the native side by
tens of MiB.

Neither compose file sets `JAVA_TOOL_OPTIONS` any more. The variable replaces the image's value
wholesale, and keeping the flags in three places is how one copy would have drifted.
`JvmMemoryFlagsWiringTest` holds all four files to this.

**radar-api**, the same flags, measured as an A/B with the console's files, the profile list and
every profile's matches requested before each of eight readings 30 seconds apart, and one matching
run inside each window: **159.3 MiB before** (156.5 to 167.8), **130.6 MiB after** (128.9 to
135.1), medians.

**Both JVMs: 340.9 MiB**, radar-ingestion at the end of a full day's discovery plus radar-api under
load, against the 400 MiB ceiling; the same two readings were 460.9 MiB before. CPU cost: a discovery run is paced at one
request every three seconds and took the same time in both configurations. The figure that has to
hold is still the one on the instance, over days: infra/README.md asks for it at the first apply.

### Stage 12: match digests, measured three ways and with NMT

radar-api only; radar-ingestion is unchanged. The same load as stage 11 (the console's files, the
profile list, every profile's matches, then a reading, eight times 30 seconds apart, a matching run
inside each window), against the local database's real data: 854 notices, three profiles, one
company. With notifications on, the cron ran every two minutes into Mailpit, and the first run sent
a real digest of 59 notices.

| radar-api | Median of eight readings | Range |
| --- | --- | --- |
| main (stage 11), no notifications | 134.6 MiB | 129.0 to 135.7 |
| stage 12, notifications off | 135.1 MiB | 134.1 to 135.6 |
| stage 12, notifications on, first boot on V9 | 147.9 MiB | 144.0 to 148.4 |

Off, the stage costs nothing. On, the first reading was 13 MiB higher, so the same two
configurations were measured again with `-XX:NativeMemoryTracking=summary`, the schema already at
V9 and a digest sent in the window: **132 MB committed both times**, the heap at 38 and 39 MB,
Metaspace at 38 and 37 MB, 27 threads each. Jakarta Mail costs about 1 MB of Metaspace. The 13 MiB
belong to the boot that ran the V9 migration, the first digest and a matching run back to back:
the Serial collector grew the heap for them and does not hand it back. That is the reading the
budget keeps, to be safe.

**Both JVMs, worst case: 358.7 MiB**, stage 11's 340.9 with radar-api's 130.6 replaced by 148.4, the
highest reading here, against the 400 MiB ceiling.

### Stage 13: accounts, measured as an A/B

radar-api only, on 2026-12-15, stage 12's image against stage 13's: the same load as before plus
three sign ins before each of eight readings (stage 12 has no such endpoint and refuses them),
notifications on, a matching run inside each window.

| radar-api | Median | Range |
| --- | --- | --- |
| stage 12 | 138.1 MiB | 129.9 to 138.6 |
| stage 13 | 137.7 MiB | 133.2 to 141.7 |

The medians say nothing and the highest readings say **about 3 MiB**. NMT was not run for a
difference this size.

**radar-ingestion read 237 MiB** in the same session, under an hour and a half after a restart and
with real discovery running, against stage 11's 210.3 after its measured day. This stage does not
touch it, so stage 11's figure was not the worst case. **Both JVMs, worst case: 378.7 MiB** of 400,
and the next stage that adds load to ingestion starts from that number.

## Scoring — the domain

| Setting | Value | Label | Basis |
| --- | --- | --- | --- |
| weights | `keyword 30 · segment 30 · value 15 · state 15 · deadline 10` | **Product decision** | Chosen deliberately, reasoning in [ADR 0005](adr/0005-scoring-weights-disqualification-and-time.md). Not derived from data, because there is none yet. |
| deadline horizon, comfortable | `14 days` | **Guess, weakly corroborated** | The samples show time from publication to close of 10, 13, 14, 20 and 44 days, median 14. So a notice seen on its publication day typically has about 14 days left and scores full timing strength, decaying as it ages. Coherent — but that corroboration is five records and was found *after* the number was picked. |
| deadline horizon, viable | `2 days` | **Guess, and a product guess** | No data on how long a small supplier actually needs to assemble certificates. |
| deadline floor strength | `0.10` | **Guess** | Above zero on purpose, so it is not a second disqualification. The specific value is taste. |
| default minimum score | `50` | **Product decision** | Interacts with the weights: 40 is the highest score reachable with no capability signal, so a 50 threshold makes a capability signal mandatory. |

## The honest summary

Of the numbers above, **one is properly evidenced** (`page-size`, and only as "valid"), **one has an
evidenced base with an estimated multiplier** (`max-total-pages`), **one is corroborated after the
fact** (the 14-day horizon), and **everything else is convention or product judgement.**

**The resilience configuration in particular is entirely convention. The first real outage will be
the first evidence any of it has ever had.** That is normal for a system with no production
traffic, and it is worth knowing rather than discovering.

The `Feedback` aggregate exists so that the scoring numbers can eventually be argued with from
evidence rather than from taste.
