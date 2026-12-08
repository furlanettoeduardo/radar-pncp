---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# The enrichment cache lives in PostgreSQL, not in DynamoDB

## Context and Problem Statement

The architecture has drawn a DynamoDB table as the enrichment cache since stage 01: model calls are
the main variable cost, so an answer is kept and reused rather than paid for twice. ADR 0007 fixed
what the cache is keyed on, a hash over the notice text alone, so that PNCP editing a metadata
field the model never reads does not spend a call.

Building it in stage 05 made the shape of the data concrete. At the measured intake of roughly 800
notices a day for SP, the cache is a few thousand rows a year of a 64 character key, a segment, a
confidence and a timestamp. And the cache is not only read by key. Choosing work is a query across
it: *which open procurements have a text that is neither classified nor refused under the current
prompt?* Stage 06 scoring is another: *each procurement with its classification, if any*.

## Considered Options

- **PostgreSQL**, in the database every other table already lives in.
- **DynamoDB**, as drawn.

## Decision Outcome

Chosen option: **PostgreSQL**, in three tables created by V6: `enrichment`, `enrichment_decline`
and `enrichment_call`.

**The work query is a join, and DynamoDB cannot join.** With the cache in DynamoDB, picking work
means reading every open procurement from PostgreSQL, hashing each text in Java and asking DynamoDB
about each hash, every hour, to find the handful that changed. In PostgreSQL it is one `NOT EXISTS`
against the primary key, with the hash computed by `sha256()` in the query.

**Every service earns its place in 1 GB.** The README says so of this whole repository. A DynamoDB
client is a second AWS SDK service module, its HTTP client and its classes in a 256 MB heap that
already holds the SQS client, for a table that fits in PostgreSQL's buffer cache many times over.
It is also an IAM policy, a Terraform resource, a LocalStack service and a second store to back up
in stage 08.

**DynamoDB's strengths are not needed here.** Its case is unbounded scale and single digit
millisecond reads by key from anywhere. This cache is read once per candidate by a job that then
spends seconds on a model call; the read latency is noise.

### Consequences

- Good, because the work query is a single SQL statement, and the cache cannot drift from the
  procurements it describes: both live under one transaction boundary.
- Good, because the AWS footprint shrinks by one service and the heap by one client.
- Good, because the key's two implementations, `EnrichmentKey` in Java and `sha256()` in SQL, are
  held together by `JdbcEnrichmentRepositoryIT` against the real database.
- Bad, because the cache now shares PostgreSQL's disk and connections with everything else. At a
  few thousand rows a year that is not a measurable cost; the place to revisit is national scope,
  which ADR 0010 already names as a design limit.
- Bad, because the architecture diagram has promised DynamoDB since stage 01, and it changes now.

### Confirmation

`docs/architecture.md` drops DynamoDB from the target. `EnrichmentRunIT` runs a classification
through the real schema end to end.
