---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# Matching re-scores the open window hourly in radar-api, and keeps potential matches to aim enrichment

## Context and Problem Statement

Stage 02 built the scoring engine; nothing ran it. Stage 06 makes matches exist: every open notice
scored against every search profile, and the result kept where the API can read it.

Four questions: which service scores, when, what is kept, and how enrichment, which costs money
per call, learns where a call would change an answer. ADR 0006 promised that last one: an
unenriched notice scores up to 70 on free signals, so model calls can be spent on the notices near
a threshold rather than on all of them. Stage 05 could not keep that promise, because no score
existed yet; it spent its ceiling soonest-to-close first.

## Decision Outcome

### radar-api scores, on a schedule

radar-api owns the schema and the matching queries, and with 147 MiB resident it has the headroom
radar-ingestion, at 196, does not. Scoring reads the rows ingestion writes and writes rows only
the API reads, so it sits on the read side. An hourly job at 57 past, ten minutes after
enrichment, under its own ShedLock lock: a notice classified this hour is scored this hour.

### A full re-score of the open window, not an incremental one

What changes a score is a new notice, a new classification, an edited profile, or time passing,
since the deadline rule reads the clock. Re-scoring only the affected pairs would mean four change
feeds to keep right. At the measured intake the open window is a few thousand notices, and scoring
a pair is arithmetic in memory, so the whole window is re-scored every hour.

**Where this stops being true:** the cost is notices times profiles. At about 8,000 open notices
and 100 profiles that is 800,000 evaluations an hour, still seconds of CPU; the writes are the
part that grows, and they are bounded below. Revisit past a few hundred profiles, or with national
scope, which ADR 0010 already marks as a design limit.

### Kept: matches, potential matches, and nothing else

For each pair, `ProcurementMatching` decides:

- **Matched**, at or over the profile's threshold: upserted with status `MATCHED`, to be shown.
- **Potential**, below the threshold but liftable over it if every pending rule fired in full:
  upserted with status `POTENTIAL` and its ceiling. Today the only pending rule is the segment,
  waiting for enrichment.
- **No match**: nothing kept, and anything an earlier run kept for the pair is removed, so an
  edited profile or a closed notice leaves no stale match behind.

Only changes are written. The upsert changes a row only when the verdict differs from the one
kept, so an hourly re-score of an unchanged window writes nothing, and `evaluated_at` stays the
time the verdict was reached. A pair that never matched writes nothing either: the run reads the
ids kept for a profile, and removes only those that no longer hold. One table holds both kinds
with a status, so a pair moving between matched and potential is one upsert on one key.

Each profile is one transaction, so its results land together and a run commits once per profile
rather than once per row. A profile whose results cannot be stored, deleted mid-run or holding a
row that no longer reads, is skipped and counted; the others are still scored.

### Enrichment is aimed by the scores

The enrichment candidates query orders by the highest ceiling of any potential match on the
notice, then by the best provisional match, then by closing time. A potential match is the only
case where a classification turns "no" into "yes"; a provisional match is already shown and can
only rise. When the ceiling binds, the calls go first where they change an answer, which is
ADR 0006's promise, kept with one join and no new message between the services.

### Considered options

- **Score in radar-ingestion, right after storing a notice.** Rejected: the consumer path is sized
  for one database round trip (ADR 0012), profiles belong to the API, and ingestion has the least
  memory to spare.
- **Score on read, when the API is asked.** Rejected: every list request would score the whole
  window, and enrichment could not be aimed by scores nobody kept.
- **Keep every evaluated pair.** Rejected: thousands of rows an hour of which almost all say
  "no", written for nobody to read.

### Consequences

- Good, because enrichment's ceiling now buys the classifications that matter, measurably: the
  notices it picks first are the ones a profile already likes.
- Good, because a profile edit takes effect within the hour and cleans up after itself.
- Bad, because a match appears up to an hour after its notice is stored. ADR 0010's discovery is
  daily, so this is not the bottleneck.
- Bad, because matches of closed notices stay as last scored, which is history the API must
  filter rather than a live state, and the table grows with every notice ever matched. The run
  reads only their ids; a retention rule belongs with stage 08's operations.

### Confirmation

`ProcurementMatchingTest` pins the three decisions, `MatchingJobTest` the run, the JDBC contracts
the storage, and `JdbcEnrichmentRepositoryIT.aProcurementAProfileCouldMatchGoesFirst` the
targeting.
