---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# Discovery fetches by chunk only; the query-shaped ProcurementSource port is removed

## Context and Problem Statement

Stage 03 introduced `ProcurementSource.find(ProcurementQuery)` as a domain port: a date range and a
set of states, answered by `PncpProcurementSource` with a two-phase fan out over every state and
modality. Stage 04 made the chunk — one publication date, one modality, one state — the unit of
discovery, and `ProcurementDiscoveryJob` has called only `fetchChunk` since.

The query path survived in production code with no production caller. It was a second
implementation of pagination and of the page cap, exercised only by tests, free to drift from the
one that runs; and it was the last caller of `StructuredFanOut.startBudget()`, the only
`Instant.now()` left in the service. No domain rule depends on the port.

## Considered Options

- **Remove the port, `ProcurementQuery` and the query path.** `ProcurementFetcher.fetchChunk` is the
  only way discovery fetches.
- **Keep the port, reimplemented on top of `fetchChunk`.**
- **Keep everything as it is.**

## Decision Outcome

Chosen option: **remove them.** `ProcurementRepository` remains the domain's port for ingestion,
because `ProcurementIngestion` depends on it; a port with no domain dependant was an adapter
interface in the wrong module.

The tests that exercised pagination, rejection, the cap and the run bound through `find` now
exercise the same behaviour through `fetchChunk`, the path production uses.

### Why not reimplement the port on fetchChunk

It would keep a domain type that no domain code uses, to answer a question nobody asks. Its one
distinctive feature, an empty set of states meaning the whole country, is the scope ADR 0010
records as a design limit that the job refuses. A port can be reintroduced the day a domain rule
needs one, shaped by that rule rather than by this history.

## Consequences

- Good, because there is one pagination path and one cap, and the tests cover the one that runs.
- Good, because the service no longer reads the system clock anywhere: every deadline is derived
  from the injected `Clock`.
- Neutral, because the domain module loses two public types; nothing outside this repository
  depends on them.
