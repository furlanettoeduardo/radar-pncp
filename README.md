# radar-pncp

Ingests Brazilian public procurement notices from the [PNCP](https://pncp.gov.br) open API,
enriches them with an LLM, and matches them against company profiles.

Two Spring Boot services, one t3.micro, inside the AWS free tier. The constraint is the point:
every dependency and every AWS service in this repository had to earn its place in 1 GB of RAM.

> **Status: complete, ready to deploy.** Notices are discovered from PNCP, published to SQS and
> stored in PostgreSQL without losing a day quietly. An hourly job asks an open model on Groq which of fifteen
> segments each open notice belongs to, within a ceiling on calls, and an hourly matching run scores
> every open notice against every company's search profile. Companies manage their profiles and read
> their matches, with the reasons behind each score, through a REST API authenticated with
> per-company keys ([docs/api.md](docs/api.md)), and can have a digest of new matches emailed to them
> three times a day over any SMTP relay ([ADR 0023](docs/adr/0023-match-digests-by-email-over-plain-smtp.md)). The AWS footprint is Terraform in
> [infra/](infra/README.md), checked by CI on every push and not yet applied. See
> [docs/architecture.md](docs/architecture.md) for what is built,
> [docs/configuration.md](docs/configuration.md) for which of the numbers are evidence,
> [docs/runbook.md](docs/runbook.md) for operating it, [docs/roadmap.md](docs/roadmap.md) for what
> comes next, and [docs/adr](docs/adr) for why.

## Stack

Java 21 · Spring Boot 3.5 · PostgreSQL 16 · Flyway · Resilience4j · virtual threads and structured
concurrency · Maven multi-module · Docker Compose · JUnit 5, AssertJ, ArchUnit, Testcontainers,
WireMock · Terraform · GitHub Actions · AWS EC2, RDS, SQS, SSM, CloudWatch

## Modules

| Module | Responsibility | Depends on |
| --- | --- | --- |
| `radar-domain` | Domain model and business rules. Zero framework, enforced by the build. | nothing |
| `radar-shared` | Message contracts between the services. Records only. | nothing |
| `radar-ingestion` | PNCP client, scheduler, SQS traffic, LLM enrichment. Port 8081. | domain, shared |
| `radar-api` | The REST API, matching, auth. Owns the schema. Port 8080. | domain, shared |

Dependencies point inwards only. Adapters know the domain; the domain knows nobody. Two
independent checks enforce it — `maven-enforcer-plugin` on the dependency tree and ArchUnit on
the imports. See [ADR 0002](docs/adr/0002-bom-import-and-enforced-domain-purity.md).

## Getting started

Requirements: JDK 21, Maven 3.9+, Docker.

```bash
# Run the whole stack. Builds both images from source; the first build is slow.
docker compose up

# Build and run unit tests
mvn -q clean verify

# Build and run integration tests as well (Testcontainers, needs Docker)
mvn -q verify -Pintegration

# Format the code. The build fails on unformatted code, so run this before committing.
mvn spotless:apply
```

If a port is already taken on your machine — a local PostgreSQL on 5432 is the usual culprit —
override it without editing the file:

```bash
RADAR_POSTGRES_PORT=55432 docker compose up
```

`RADAR_API_PORT` and `RADAR_INGESTION_PORT` work the same way. Only the published host port
changes; the services still reach PostgreSQL as `postgres:5432` on the compose network.

Once the stack is up:

| Endpoint | Service |
| --- | --- |
| <http://localhost:8080/> | the web console |
| <http://localhost:8080/actuator/health> | radar-api |
| <http://localhost:8080/actuator/info> | radar-api |
| <http://localhost:8081/actuator/health> | radar-ingestion |
| <http://localhost:8081/actuator/info> | radar-ingestion |
| <http://localhost:8025> | Mailpit: the digests radar-api sent, with `RADAR_NOTIFICATIONS_ENABLED=true` |
| `localhost:5432`, database `radar`, user `radar` | PostgreSQL |

To try enrichment locally, run [Ollama](https://ollama.com) on the host, pull a small model, and
switch it on; the compose file points radar-ingestion at the host's Ollama by default:

```bash
ollama pull llama3.2:3b
RADAR_ENRICHMENT_ENABLED=true docker compose up
```

For Groq instead, see the [runbook](docs/runbook.md#enrichment).

To watch a whole cycle in minutes rather than hours, override the schedules and give the operator a
token:

```bash
RADAR_ADMIN_TOKEN=<32 or more characters> RADAR_DISCOVERY_CRON="0 */10 * * * *" RADAR_ENRICHMENT_CRON="0 */5 * * * *" RADAR_MATCHING_CRON="30 */5 * * * *" docker compose up
```

Then open <http://localhost:8080/> and choose **Criar conta da empresa**: an email and a password, and
the company is in. Create a profile, and its matches appear after the next matching run, each with
the breakdown of its score. The token is for the operator, who uses it once, under **Primeiro acesso
do operador**. Everything the console does is also in
the API ([docs/api.md](docs/api.md)).

Only `health` and `info` are exposed. Any other actuator endpoint returns 404 by design, and a
test asserts it.

## Database

`radar-api` owns the schema. Flyway migrations live in
`radar-api/src/main/resources/db/migration` and run on startup. No other module writes
migrations.

## Documentation

- [Architecture and current state](docs/architecture.md)
- [HTTP API reference](docs/api.md)
- [Infrastructure and deployment](infra/README.md)
- [Configuration, and which of it is evidence](docs/configuration.md) — every tunable number,
  labelled evidenced, estimated or guessed
- [Architecture decision records](docs/adr)
- [Contributing](CONTRIBUTING.md) — branches, commits, TDD, definition of done
- [How matching works](docs/adr/0005-scoring-weights-disqualification-and-time.md) — weights, disqualification and time
- [PNCP API samples](docs/samples) — recorded responses the client is written against
- [Code quality pass, December 2026](docs/code-quality-pass-2026-12.md) — what a whole-codebase
  review found and fixed between stages 04 and 05, and what it deliberately left alone

## License

[MIT](LICENSE)
