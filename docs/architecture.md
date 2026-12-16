# Architecture

Target architecture of radar-pncp and the honest state of it today. This file is updated at the
end of every roadmap stage: a box moves from *planned* to *built* only when there is a test
proving it.

## Target architecture

Solid boxes exist and are covered by tests. Dashed boxes are planned and not implemented yet.

```mermaid
flowchart LR
    subgraph ext["External services"]
        PNCP["PNCP open API<br/>procurement notices"]
        LLM["LLM provider<br/>enrichment"]
    end

    subgraph box["AWS t3.micro, 1 GB RAM"]
        direction TB
        ING["<b>radar-ingestion</b><br/>JVM, -Xmx256m<br/>port 8081"]
        API["<b>radar-api</b><br/>JVM, -Xmx256m<br/>port 8080"]
    end

    subgraph managed["AWS managed, free tier"]
        SQS[["SQS radar-notices"]]
        DLQ[["SQS radar-notices-dlq"]]
    end

    PG[("PostgreSQL 16<br/>notices, enrichment cache,<br/>profiles, matches")]
    CLIENT["API consumer"]

    PNCP -->|"scheduled poll"| ING
    ING -->|"raw notice"| SQS
    SQS -->|"consume"| ING
    SQS -.->|"after max receives"| DLQ
    ING -->|"classify, hourly, within a call ceiling"| LLM
    ING -->|"notices, classifications"| PG
    API -->|"read, and owns the schema via Flyway"| PG
    CLIENT -->|"REST, per-company API keys"| API

    classDef built stroke-width:2px;
    classDef planned stroke-dasharray:6 4,stroke-width:1.5px;

    class API,PG built;
    class ING,PNCP built;
    class SQS,DLQ,LLM built;
    class CLIENT built;
```

## What exists today, after stage 08

| Component | State | Evidence |
| --- | --- | --- |
| `radar-domain` | Model, five scoring rules, scoring engine, the ingestion, enrichment and matching decisions, eight ports | 96.6% of lines covered; every port held to a contract shared by its fake and its adapter |
| `radar-shared` | The `ProcurementDiscovered` contract, versioned, purity enforced | `SharedContractsPurityTest`, enforcer `enforce-shared-purity`; 100% covered |
| `radar-api` | Owns the schema (V1 to V8); companies, search profiles, matches and feedback in PostgreSQL; an hourly matching run; the REST API under `/api/v1`, authenticated with per-company keys | `HttpApiIT` runs the whole journey; `MatchingJobTest`, the JDBC contracts against real PostgreSQL 16; [api.md](api.md), [ADR 0018](adr/0018-a-rest-api-with-api-keys-and-no-graphql.md) |
| `radar-ingestion` | Chunked discovery, the PNCP client, the SQS publisher and consumer, PostgreSQL persistence, coverage gap detection, and hourly enrichment aimed at the notices a classification can turn into a match | 90.9% of lines covered; `JdbcEnrichmentRepositoryIT` pins the targeting order |
| LLM enrichment | An open model on Groq, or Ollama locally, classifies open notices into the closed segment vocabulary, cached by text, within a call ceiling, off by default | [ADR 0015](adr/0015-enrichment-cache-in-postgresql.md), [ADR 0016](adr/0016-enrichment-is-a-scheduled-job-with-a-call-ceiling.md), [ADR 0020](adr/0020-enrichment-runs-on-open-models-groq-or-ollama.md) |
| Accounts | Companies sign themselves up, operators are created with the operator token, and both sign in with an email and a password; the session is an `HttpOnly` cookie, passwords and tokens are stored hashed | `AccountsApiIT`, `ApiKeyFilterTest`; [ADR 0024](adr/0024-accounts-with-a-password-and-a-session-cookie.md) |
| Notifications | A digest of new open matches per company, three times a day, over plain SMTP (Resend, a company's own server, any relay); only delivered digests are recorded, off by default | `NotificationJourneyIT` sends one through Mailpit; [ADR 0023](adr/0023-match-digests-by-email-over-plain-smtp.md) |
| Matching | Matched pairs kept to show, potential pairs kept to aim enrichment, stale pairs removed, unchanged verdicts not rewritten | [ADR 0017](adr/0017-matching-rescores-the-open-window-hourly.md) |
| PostgreSQL 16 | Notices, discovery chunks and gaps, the enrichment cache, companies, profiles, matches, ShedLock | Every adapter test applies the real migrations |
| SQS and its dead letter queue | LocalStack locally, real SQS in production; redrive after three receives | `SqsProcurementPublisherIT`, `DatabaseOutageDoesNotPoisonMessagesIT` |

Coverage has a floor per module that `mvn verify` enforces; see
[CONTRIBUTING](../CONTRIBUTING.md#definition-of-done-for-a-stage).

### Measured footprint

`docker stats` against the compose stack on 2026-12-08, with matching and enrichment running every
minute and the match list requested every 30 seconds, median of eight readings:

| Container | Resident | Container limit |
| --- | --- | --- |
| `radar-api` | 157.5 MiB | 320 MiB |
| `radar-ingestion` | 194.0 MiB | 320 MiB |
| **Both JVMs** | **351.5 MiB** | ceiling 400 MiB |

The planning figure stays the highest stage reading, 359.7 MiB. One cold start read radar-ingestion
at about 228 MiB and did not reproduce; it is recorded in configuration.md and is the first thing
the first measurement on the real instance, after the first apply, should settle.

How the figures are taken, and the history of each reading, are in
[configuration.md](configuration.md#memory-measured-with-the-listener-live).

The domain is framework free and enforced twice, by the maven-enforcer-plugin on the dependency
tree and by `DomainPurityTest` on the imports.

The AWS footprint is code: [infra/terraform](../infra/terraform) creates the instance, the
database, the queues, the secrets, the logs and ten alarms, and CI checks it on every push. It
has **not been applied**: there were no credentials, and an apply changes a bill, which is a
person's decision. [infra/README.md](../infra/README.md) is the procedure, plan first, and
[ADR 0019](adr/0019-one-instance-rds-and-sqs-in-the-default-vpc.md) the design. GraphQL was
measured and declined; see ADR 0018.

## Constraints that shape the design

These are not preferences; they decide what may and may not be added.

- **1 GB of RAM, two JVMs at 256 MB each.** No second database engine, no in-process message
  broker, no agent that wants its own heap. The remaining memory belongs to the OS and to
  PostgreSQL while it runs on the same box.
- **AWS free tier only.** No EKS, no ALB, no NAT Gateway, no Fargate. Queueing is SQS, the
  enrichment cache is a PostgreSQL table ([ADR 0015](adr/0015-enrichment-cache-in-postgresql.md)),
  compute is one EC2 instance.
- **The domain is framework free.** See
  [ADR 0002](adr/0002-bom-import-and-enforced-domain-purity.md).
- **Capability outranks geography.** Weights are data, a closed deadline disqualifies rather
  than scoring low, and a criterion nobody could evaluate is reported as coverage rather than
  as a penalty. See [ADR 0004](adr/0004-closed-segment-vocabulary-instead-of-cnae-inference.md)
  and [ADR 0005](adr/0005-scoring-weights-disqualification-and-time.md).
- **PNCP timestamps are naive.** They are read as America/Sao_Paulo at the adapter boundary and
  the domain only ever sees `Instant`.
- **`radar-api` owns the schema.** Flyway lives in `radar-api` and nowhere else, so there is
  exactly one writer of migrations even once `radar-ingestion` also writes rows.

## Why SQS sits between the two services

Ingestion is bursty and slow: PNCP pagination, then an LLM call per notice with its own latency
and failure modes. Queries are neither. Separating them means a slow enrichment run cannot make
the query service unresponsive, a failed LLM call is retried rather than lost, and the dead
letter queue makes "failed repeatedly" a visible state instead of a silence in a log file.
