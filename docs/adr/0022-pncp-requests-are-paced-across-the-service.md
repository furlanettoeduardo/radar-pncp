---
status: accepted
date: 2026-12-14
decision-makers: Eduardo Furlanetto
---

# PNCP requests are paced across the service, and a 429 holds every request

## Context and Problem Statement

From 2026-12-08 a local run of the whole stack against the real PNCP lost most of its discovery
chunks. PNCP answered 429 at 8 concurrent requests and still did at 2. The client treated a 429 as
ordinary unavailability: three attempts from a 200 ms backoff, each one counted by the circuit
breaker, which then opened and failed every remaining chunk of the run in milliseconds. Four
publication dates left the lookback window uncollected and were reported as coverage gaps.

PNCP publishes no rate limit. It was measured on 2026-12-14 from this host:

- twelve requests in about two seconds were answered, and the thirteenth got a 429;
- the 429 carried no `Retry-After`, and PNCP kept refusing for about thirty seconds;
- thirty requests three seconds apart were all answered.

So the limit is on bursts. A per-request retry cannot fix that: every thread backs off and retries
into the same refusal, and concurrency adds the threads back up into a burst.

## Decision Outcome

- **One pacer per service.** Every attempt waits for a turn on a `RequestPacer` shared by every
  thread, which starts requests at least `min-request-interval` apart: 3s, the measured rate.
- **A 429 holds everyone.** It holds the pacer for `Retry-After`, in seconds or as a date measured
  from the server's own `Date`, capped at the run's deadline. When PNCP sends none, as it does, the
  hold is `rate-limit-cooldown`: 60s, the measured thirty seconds rounded up. Callers already
  asleep when the 429 arrives wake, see the hold, and wait behind it.
- **A 429 is not an outage.** It is a `PncpThrottledException`, still a `PncpUnavailableException`
  to every caller and still retried. The circuit breaker ignores it, so being asked to slow down
  never opens the circuit. A wait cut short by the run's deadline is a `PncpCancelledException`,
  ignored by both the retry and the breaker, because nothing was asked of PNCP.
- **The numbers around it moved with it** (each one argued in docs/configuration.md):
  - `max-concurrent-requests` 8 → 2;
  - `read-timeout` 10s → 20s, because normal answers took up to 14.3s in December;
  - `operation-deadline` 5m → 15m, because a paced run needs longer to cover a day;
  - retry backoff from 200ms → 1s.

### Consequences

- Good: a run no longer bursts, so it should not be throttled at all, and when it is, it waits a
  minute instead of skipping the rest of the run.
- Good: no new dependency. Resilience4j's rate limiter would have meant another module; the
  pacer is a small class with its own tests on a fake clock.
- Bad: a run is slower by design, at most one request every three seconds. A day of the configured
  scope is about 300 pages, about fifteen minutes; chunks a run does not reach stay pending, and
  the three-hourly schedule gives eight runs a day.
- Bad: the 3s rate is one afternoon's measurement from one host. If PNCP's limit is per client
  address and changes, `RADAR_PNCP_MINREQUESTINTERVAL` moves it without a release.

## Considered Options

- **Lower concurrency alone.** Measured not to work: PNCP returned 429 at 2.
- **Longer retry backoff, honouring `Retry-After` per request.** PNCP sends no `Retry-After`. Even
  if it did, each thread would wait out its own refusal while the others kept bursting.
- **`resilience4j-ratelimiter`.** Does the spacing, but not the shared hold after a 429. It would
  also be a new runtime dependency for about forty lines of code.

Amends the PNCP numbers in [ADR 0008](0008-virtual-threads-and-structured-concurrency-for-page-fetching.md)
and [ADR 0010](0010-ingestion-runs-daily.md); their designs stand.
