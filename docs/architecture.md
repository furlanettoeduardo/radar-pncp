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
        DDB[("DynamoDB<br/>enrichment cache")]
    end

    PG[("PostgreSQL 16<br/>notices, profiles, matches")]
    CLIENT["API consumer"]

    PNCP -->|"scheduled poll"| ING
    ING -->|"raw notice"| SQS
    SQS -->|"consume"| ING
    SQS -.->|"after max receives"| DLQ
    ING -->|"enrich"| LLM
    ING -->|"cache lookup / store"| DDB
    ING -->|"persist enriched notice"| PG
    API -->|"read, and owns the schema via Flyway"| PG
    CLIENT -->|"REST / GraphQL"| API

    classDef built stroke-width:2px;
    classDef planned stroke-dasharray:6 4,stroke-width:1.5px;

    class API,PG built;
    class ING,PNCP built;
    class SQS,DLQ built;
    class LLM,DDB,CLIENT planned;
```

## What exists today, after stage 04

| Component | State | Evidence |
| --- | --- | --- |
| `radar-domain` | Model, five scoring rules, scoring engine, the ingestion decision, three ports | 119 tests, including seeded invariants for the 0-100 bound and determinism; 95.9% of lines covered |
| `radar-shared` | The `ProcurementDiscovered` contract, versioned, purity enforced | 15 tests, `SharedContractsPurityTest`, enforcer `enforce-shared-purity`; 100% covered |
| `radar-api` | Boots, owns the schema through Flyway (V1 to V5), actuator answers | `RadarApiApplicationIT`, 4 tests against real PostgreSQL 16 |
| `radar-ingestion` | Chunked discovery on a schedule under a database lock, the PNCP client, the SQS publisher and consumer, PostgreSQL persistence, coverage gap detection | 148 unit tests and 73 integration tests against real PostgreSQL 16 and LocalStack SQS; 89.4% of lines covered |
| PostgreSQL 16 | `procurement`, `discovery_chunk`, `discovery_coverage_gap`, `shedlock` | `SchemaConstraintsIT`, and every adapter test applies the real migrations |
| SQS and its dead letter queue | LocalStack locally, real SQS in production; redrive after three receives | `SqsProcurementPublisherIT`, `DatabaseOutageDoesNotPoisonMessagesIT` |

Coverage has a floor per module that `mvn verify` enforces; see
[CONTRIBUTING](../CONTRIBUTING.md#definition-of-done-for-a-stage).

### Measured footprint

Taken with `docker stats` against the compose stack, both services healthy and idle, on
2026-12-08:

| Container | Resident | Container limit |
| --- | --- | --- |
| `radar-api` | 146.0 MiB | 320 MiB |
| `radar-ingestion` | 193.4 MiB | 320 MiB |
| **Both JVMs** | **339.4 MiB** | ceiling 400 MiB |

The stage 03 idle floor, with no business logic, was 265.6 MiB for the two JVMs. How the figures
are taken, what spends the remaining headroom, and the history of each reading are in
[configuration.md](configuration.md#memory-measured-with-the-listener-live).

The domain is framework free and enforced twice, by the maven-enforcer-plugin on the dependency
tree and by `DomainPurityTest` on the imports.

Not started: LLM enrichment, the DynamoDB cache, matching and its persistence, GraphQL and REST,
auth and the EC2 deployment. `MatchRepository` and `EnrichmentProvider` are still declarations with
no implementation anywhere.

## Constraints that shape the design

These are not preferences; they decide what may and may not be added.

- **1 GB of RAM, two JVMs at 256 MB each.** No second database engine, no in-process message
  broker, no agent that wants its own heap. The remaining memory belongs to the OS and to
  PostgreSQL while it runs on the same box.
- **AWS free tier only.** No EKS, no ALB, no NAT Gateway, no Fargate. Queueing is SQS, the cache
  is DynamoDB, compute is one EC2 instance.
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
