# Code quality pass, December 2026

A review and refactor of the whole codebase between stage 04 and stage 05, on branch
`refactor-quality-pass`. It changes no feature and adds no runtime dependency. It fixes defects the
review found, removes code nothing used, and tightens what the types and the schema will accept.

The code was read from four angles: Java and Spring usage, failures that could pass unnoticed, the
schema and its SQL, and the design of the domain types. Every finding was checked against the code
before anything changed. Every fix was written test first: a failing test, then the change that
makes it pass, then a refactor with the tests green.

## How to read this

Each entry says what was wrong, what it cost, and what changed. **Severity** is the reviewer's,
after verification:

- **High**: data loss, or an outage the design claims to survive.
- **Medium**: wrong behaviour or a wrong signal in a reachable case.
- **Low**: latent, or a matter of keeping the code honest.

## Defects fixed

### Consumer

| Severity | What was wrong | What changed |
| --- | --- | --- |
| **High** | The transient-failure backoff counted the wait after the third receive, which no attempt ever follows: SQS dead-letters a message when a receive beyond `maxReceiveCount` is attempted. The attempts spanned **2 min 30s**, not the 10 min 30s ADR 0012 promised, so a one to three minute RDS reboot dead-lettered every message in flight. | Multiplier 4 → 20, and the last receive is no longer extended. The attempts now span 10 min 30s. `ConsumerFailures.attemptSpanSeconds` states the arithmetic and the test asserts it. [ADR 0013](adr/0013-backoff-is-sized-by-attempts-not-waits.md). |
| Medium | A failure of `visibility.changeTo`, which is a call to SQS, replaced the database failure being handled. The log blamed SQS for the database's outage. | The SQS failure is attached as suppressed to the original, which is always the one rethrown. |
| Medium | `ProcurementContentionException`, three compare-and-sets lost to another writer, was classified as poison. | Classified as transient: the payload is fine, and the row stops moving. |
| Medium | The late-arrival distribution, which ADR 0010 reads to size the lookback, counted edits to old notices as late arrivals, which would push the lookback and PNCP request volume up for no reason. | `IngestionOutcome.Stored` split into `Inserted` and `Replaced`. Only an insert is a late arrival. The `radar.procurement.ingested` counter's `outcome` tag is now `inserted` or `replaced` instead of `stored`. |
| Low | An unreadable SQS receive count fell back to the first receive silently. | It still falls back to the shortest backoff, now with a warning. |

### Discovery job

| Severity | What was wrong | What changed |
| --- | --- | --- |
| Medium | A failure in `resolveGap` after `complete` had succeeded was recorded as a failure of a chunk that had succeeded. Its coverage gap stayed open forever, so a covered date looked lost. | Fetching and publishing are the chunk's work. The bookkeeping after it has its own handling, and a failure there is logged as the database's. |
| Medium | When `recordFailure` threw (the database down too), it replaced the original failure and aborted the run. | The failure is counted and logged first. A failure to write it down is logged, and the run carries on. |
| Medium | A shutdown interrupt failed every remaining chunk, one by one, each one counted as a PNCP failure. | The run stops at the interrupt. The remaining chunks stay pending, not attempted. |
| Low | A chunk cut off by the run's budget counted in `radar.pncp.chunks.failed`, making a budget look like an outage. | Not counted as a PNCP failure, the same way as a chunk never reached. |
| Low | The boolean `complete()` returns was ignored, so a chunk another run had completed resolved its gap again. | A lost completion resolves nothing. |

### PNCP client

| Severity | What was wrong | What changed |
| --- | --- | --- |
| **High** | A page whose `totalPaginas` was missing or not an integer defaulted to one page. Page 1 of a 71 page day was fetched, the chunk completed, its gap was resolved, and seventy pages were lost with nothing saying so. | `totalPaginas` is required, and at least 1, whenever a page carries notices. Its absence is a contract change and fails loudly. Every recorded sample carries it, so the PNCP contract assumption is unchanged, only enforced. |
| Medium | HTTP 429 and 408 were treated as permanent refusals: never retried, invisible to the circuit breaker. | Both are `PncpUnavailableException`: retried with backoff, and counted by the breaker. |

### Schema and SQL

| Severity | What was wrong | What changed |
| --- | --- | --- |
| Medium | Nothing in the schema refused a state outside the 27 the domain knows. One lowercase `sp` in a hand-run backfill stored fine and then broke `pending()` for every cycle after it, stopping all discovery. | `V5__constrain_states_and_chunk_counts.sql` adds CHECK constraints for the state on all three tables, a positive modality on chunks and gaps, non-negative chunk counts, and no gap resolved before it was detected. `SchemaConstraintsIT` keeps the CHECK list and the enum equal in both directions. |
| Low | `recordAttempt` and `recordFailure` updated completed chunks, so a late duplicate run could write a failure on a row that succeeded. | Both are conditional on `completed_at IS NULL`. |
| Low | `detectGaps` with an empty scope sent `IN ()`, a PostgreSQL syntax error. | An empty scope returns no gaps. |
| Low | Running the backfill again did not refresh `planned_at`. | It does. |

### Domain types

| Severity | What was wrong | What changed |
| --- | --- | --- |
| **High** | `NaN` passed every `[0,1]` range check, because every comparison with it is false. One NaN confidence made the engine's running total NaN and rounded the whole score to zero, erasing every other rule's points with no error. | `Confidence`, `RuleOutcome.Contributed` and `DeadlineHorizon` write the check positively, so NaN fails it. |
| Medium | Since July 2026 (IN RFB 2.229/2024) a CNPJ may be alphanumeric. `Cnpj` stripped letters and rejected registrations the government issued, and it accepted junk around a number by deleting it. | Twelve letters or digits plus two numeric check digits, upper-cased. Only punctuation and whitespace are stripped; anything else is refused. |
| Medium | `SegmentMatchRule` matched `OTHER` against `OTHER`, contrary to ADR 0004. A company with an unmapped CNAE earned segment points on every notice the model could not classify. | `OTHER` never matches. The rule stays silent, as ADR 0004 says. |
| Medium | `ScoringEngine` accepted two rules with the same id. Both earned that id's weight, and points or coverage could pass 100 and fail at evaluation time, inside the consumer. | Duplicate ids are refused when the engine is built. |
| Medium | `Match` accepted any id, although ADR 0005 makes it the pair's derived id so that re-scoring is an upsert. It also accepted a rule speaking twice. | Both are refused. |
| Low | `MatchReason` could claim points for a rule that did not fire, or carry a disqualification. `ScoringResult` validated nothing and kept a caller's mutable list. `Biddable` accepted a window closing before it opened. | Each refuses those states. |

## Dead code removed

| What | Why it could go |
| --- | --- |
| `ProcurementSource` and `ProcurementQuery` (domain ports), `PncpProcurementSource.find/fetch(query)` and their helpers | No production caller since discovery became chunked in stage 04. It was a second pagination path with its own cap, tested but never run. The tests now exercise `fetchChunk`, the path that runs. [ADR 0014](adr/0014-discovery-fetches-by-chunk-only.md). |
| `StructuredFanOut.startBudget()` and the two-argument `runAll` | Used only by the path above. They were the last `Instant.now()` in the services: every deadline now derives from the injected `Clock`. |
| `DiscoveryCycle.coversWhenCompleted` | A duplicate of `DiscoveryChunk.wouldCover`, the rule the job actually uses, which had no test of its own. The test moved to it. |
| `shedlock-spring` | Locks are taken through `LockingTaskExecutor`, from `shedlock-core`, never through the annotation or its AOP. |
| The `Instant` parameter of `DiscoveryChunkRepository.recordAttempt` | Neither implementation used it. |

## Code and build hygiene

- **Coverage is measured and enforced.** JaCoCo runs on every build, and `jacoco:check` fails
  `mvn verify` below a floor:
  - **Default:** 80% of lines and branches.
  - **Domain:** 95% of lines.
  - **Shared:** 95% of lines and branches.
  - **API:** none until it has code of its own.

  The agent arrives in radar-ingestion through `@{argLine}`, next to `--enable-preview`, and
  `PreviewFlagWiringTest` guards both. It is a build plugin only, so nothing changes in the images.
- `PncpProcurementMapper` switches exhaustively over the sealed `BiddabilityAssessment` instead of
  `instanceof` plus a cast, and writes U+FFFD as an escape rather than as a literal glyph.
- `ProcurementDiscoveredListener` registers its late-arrival distribution once, and imports what it
  used to spell out in full.
- `FanOutTimedOutException` reports when the run's budget expired, rather than a configured
  duration that is not the budget it was given.

## Considered and not done

| Finding | Why not |
| --- | --- |
| Classify `BadSqlGrammarException` as poison | During a deploy where radar-ingestion runs ahead of radar-api's migrations, bad SQL is transient. ADR 0012 deliberately treats everything the data layer raises as transient, except constraint violations. |
| Null checks in `DiscoverySchedule`'s constructor | Spring never passes null, and its tests build it with nulls on purpose to test the lock arithmetic in isolation. |
| Read the clock again for a chunk's `completed_at` | The job reads the clock once per chunk by design. The value is only used by the runbook, and coverage rests on `cycle_date`. |
| `generate_series(date, date, interval)` resolving to `timestamptz` | PostgreSQL adds a day in local calendar time, so a DST transition still yields every date once. No failing case exists to write a test for. |
| Rounding: the breakdown's points can differ from the score by one | That is a product decision about what a user sees, not a defect. |
| `-XX:+ExitOnOutOfMemoryError` in the images | Right for production, but only together with a restart policy, which is stage 8's deployment design. **Done in stage 08**, in the production compose file with `restart: unless-stopped`. |
| Drop Tomcat from radar-ingestion, which serves only actuator | It changes how health is served, and wants a memory measurement and a decision of its own. |
| An OWASP dependency CVE scan | Needs the full NVD database. Worth adding to CI in stage 8. |

## Open items found along the way

- **`SqsProcurementPublisherIT.anUndatedProcurementRoundTrips` is flaky under load.** It failed once
  in a full `-Pintegration` run, when LocalStack was busy with the two minute outage test, and
  passed in every isolated run. Its 10 second poll is the likely culprit. It is not touched by this
  pass and is left for a change of its own.
- **Alerting on `radar.pncp.notices.rejected`.** A mapper bug that rejects a share of notices is
  counted but not alarmed. **Done in stage 08:** the `radar-pncp-rejected-notices` alarm, from the
  log line.
- **The `outcome` tag of `radar.procurement.ingested` changed** from `stored` to `inserted` and
  `replaced`. Nothing in this repository filters on it; anything outside it must follow.

- **`PncpJson.mapper()` hands out the shared, mutable `ObjectMapper`.** Static analysis flagged it,
  and it is real: any caller could reconfigure it for every other one. Nothing does today.
  Returning an `ObjectReader` or a copy would close it.

## Evidence

Taken on 2026-12-08, on the finished branch.

| Check | Before | After |
| --- | --- | --- |
| `mvn clean verify -Pintegration` | green | green |
| Unit tests (domain / shared / ingestion) | 100 / 15 / 132 | 119 / 15 / 148 |
| Integration tests (ingestion / api) | 35 / 4 | 73 / 4 |
| Line coverage, domain | not measured | 95.9% (floor 95%) |
| Line coverage, shared | not measured | 100% (floor 95%) |
| Line and branch coverage, ingestion | not measured (72.6% of instructions once measured) | 89.4% and 80.4% (floor 80%) |
| Static analysis, high and medium | not run | 0 in domain, shared and api; 3 in ingestion, triaged above and below |
| Both JVMs at rest, `docker stats` | 350.5 MiB | 339.4 MiB, against a 400 MiB ceiling |

The domain test count rose with the new invariant tests and fell by two with `ProcurementQueryTest`.
The integration count nearly doubled with `SchemaConstraintsIT`, which checks every one of the 27
states against every table.

Of the three static analysis findings in ingestion, two are false positives: a `\n` inside a
deliberately multi-line startup message, and a constructor that stores an injected collaborator.
The third is the `PncpJson` item above.

## Correction, found in stage 06

The coverage floors above were verified with `mvn clean verify -Pintegration`, and they hold there.
**The plain `mvn clean verify` failed them for `radar-ingestion`**, which measures about 75% of
lines on unit tests alone, because its JDBC adapters and SQS wiring are tested only against real
PostgreSQL and LocalStack. A check without `clean` read the integration tests' coverage data left
in `target/` and hid it. Since stage 06, `radar-ingestion` and `radar-api` hold 80% under
`-Pintegration` and a lower unit-only floor without it; see CONTRIBUTING.
