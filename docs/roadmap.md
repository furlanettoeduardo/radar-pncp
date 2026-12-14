# Roadmap

One branch and one pull request per stage, named `stage-NN-short-slug`. A stage is done when it is
merged with tests proving it and, for anything that runs inside either service, a memory reading
under real load ([configuration.md](configuration.md)).

## Done

| Stage | What | Pull request |
| --- | --- | --- |
| 01 | Foundation: modules, build, enforced domain purity | before #7 |
| 02 | Domain model and scoring rules | before #7 |
| 03 | PNCP adapter | before #7 |
| 04 | SQS messaging | before #7 |
| — | Code quality pass | #7 |
| 05 | LLM enrichment | #8, then #21 (open models) |
| 06 | Search profiles and matching | #9 |
| 07 | REST API with per-company keys | #10 |
| 08 | Deployment: Terraform and CI, not yet applied | #11 |
| 09 | Web console | #31 |
| 10 | PNCP requests paced across the service | #32 |
| 11 | JVM native memory capped | #33 |

## Next

These come from what the system does not do yet, as seen from a company using it: it finds
opportunities, but only in São Paulo, only by the notice's one-line object, and only for someone
who opens the console to look.

### Stage 12: tell the company when something new matches

A company finds out about a match only by opening the console or calling the API. For a
dispensa, whose proposal window is a few working days, a match nobody looks at is a match lost.

- A notification address per company, set by the operator, and an opt-out.
- A digest after each matching run: only matches not notified before, only notices still open,
  one message per company, never one per match.
- Delivery behind a port in the domain, so the provider is an adapter.
- **Decision needed before building the adapter:** the delivery provider and whether it adds a
  runtime dependency. Plain SMTP works with every provider (Amazon SES, Brevo, Resend, any host)
  and does not tie the project to one cloud.

### Stage 13: cover more than São Paulo

`radar.discovery.states` already takes a list, and discovery is already chunked by date, modality
and state ([ADR 0014](adr/0014-discovery-fetches-by-chunk-only.md)). What limits scope now is
request time under the 3-second pacing ([ADR 0022](adr/0022-pncp-requests-are-paced-across-the-service.md)),
the enrichment call ceiling, and storage.

- Re-measure `page-size: 50` against PNCP: five times fewer requests, which pacing makes worth
  more than it was when [ADR 0010](adr/0010-ingestion-runs-daily.md) kept 10.
- Price each added state in requests, run time, classifications per day and database growth before
  turning it on.
- **Decision needed:** which states. National scope is the upper bound and has its own arithmetic
  in ADR 0010.

### Stage 14: match on the items, not only the object

A notice's object is often generic ("aquisição de materiais de consumo"), while its items say what
is actually being bought. PNCP serves the items per notice (`docs/samples/portal-compra-itens.json`).

- Fetch the items of each open notice once, store them, and let the keyword rule read them.
- Show the items that matched in the console's breakdown.
- **Decision needed:** this adds one PNCP request per notice, a change to the contract assumptions
  this project makes, and it competes with stage 13 for the same paced request budget.

### Stage 15: run off AWS without rewriting anything

Optional, if the project leaves AWS. SQS is the only AWS service the code depends on; PostgreSQL,
Groq or Ollama, and Docker Compose run anywhere.

- A PostgreSQL-backed queue adapter behind the existing ports, chosen by configuration, keeping the
  consumer's poison and transient classification.
- A compose file for a single VPS, without LocalStack.
- **Decision needed:** where it would run.

## Not planned

- **Preparing proposals or bid documents.** The radar's job is to find the opportunity; what a
  company does with it is its own work and its own liability.
