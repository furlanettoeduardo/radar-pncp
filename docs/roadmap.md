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
| 12 | Match digests by email, over plain SMTP ([ADR 0023](adr/0023-match-digests-by-email-over-plain-smtp.md)) | #35 |
| 13 | Accounts: sign up, and sign in with email and password ([ADR 0024](adr/0024-accounts-with-a-password-and-a-session-cookie.md)) | #36 |

## Next

These come from what the system did not do yet, as seen from a company using it: it found
opportunities, but only in São Paulo, only by the notice's one-line object, and only for someone
who opened the console to look. Stage 12 closed the last of those.

### Stage 14: cover more than São Paulo

`radar.discovery.states` already takes a list, and discovery is already chunked by date, modality
and state ([ADR 0014](adr/0014-discovery-fetches-by-chunk-only.md)). What limits scope now is
request time under the 3-second pacing ([ADR 0022](adr/0022-pncp-requests-are-paced-across-the-service.md)),
the enrichment call ceiling, and storage.

- Re-measure `page-size: 50` against PNCP: five times fewer requests, which pacing makes worth
  more than it was when [ADR 0010](adr/0010-ingestion-runs-daily.md) kept 10.
- Price each added state in requests, run time, classifications per day and database growth before
  turning it on.
- **Decided 2026-12-14: every state.** National scope is the case ADR 0010 left as a design limit,
  so this stage starts from its arithmetic.

### Stage 15: match on the items, not only the object

A notice's object is often generic ("aquisição de materiais de consumo"), while its items say what
is actually being bought. PNCP serves the items per notice (`docs/samples/portal-compra-itens.json`).

- Fetch the items of each open notice once, store them, and let the keyword rule read them.
- Show the items that matched in the console's breakdown.
- **Decided 2026-12-14: approved**, at one PNCP request per notice. It competes with stage 14 for
  the same paced request budget, so it is sized after national discovery is measured.

### Stage 16: move to Oracle Cloud

**Decided 2026-12-14: the project leaves AWS for Oracle Cloud's Always Free tier.** SQS is the only
AWS service the code depends on; PostgreSQL, Groq or Ollama, and Docker Compose run anywhere. Always
Free's Ampere instances are ARM, so the images must be built for arm64 as well.

- A PostgreSQL-backed queue adapter behind the existing ports, chosen by configuration, keeping the
  consumer's poison and transient classification.
- A compose file for a single VM, PostgreSQL in a container next to the services, without
  LocalStack.
- Multi-architecture images (amd64 and arm64) from CI.
- Infrastructure for the Oracle instance, replacing `infra/terraform`'s AWS resources, and an ADR
  superseding [ADR 0011](adr/0011-aws-region-us-east-1.md) and
  [ADR 0019](adr/0019-one-instance-rds-and-sqs-in-the-default-vpc.md).

## Later: from a working radar to a product

After stage 16 the radar is technically level with the entry tier of the paid alert services:
national coverage, item-level matching, email digests, explained scores. What separates it from a
product a company would pay for, recorded on 2026-12-14 to be worked on later:

1. **Coverage beyond PNCP.** Under Lei 14.133/2021 (art. 176), municipalities of up to 20,000
   inhabitants have until April 2027 to publish on PNCP. Until then part of the small procurements
   appears only on municipal or private portals, which the paid services already read.
2. **Everything before matching.** Sign-up and passwords came with stage 13. Still missing before it
   can be opened to strangers: verifying the email, recovering a password by email, proof that the
   CNPJ belongs to whoever typed it, billing and subscriptions, terms of use and a privacy policy
   under the LGPD, and a domain of our own with verified sending (SPF and DKIM).
3. **Everything after matching.** WhatsApp alerts, several users per company, price history from
   past contracts, bid automation, and document management for the habilitação.
4. **Operations.** Support, monitoring a customer can rely on, and a service level worth paying for.

Before investing in any of these, a free pilot with five to ten real companies in one segment
should show whether the matching is right.

## Not planned

- **Preparing proposals or bid documents.** The radar's job is to find the opportunity; what a
  company does with it is its own work and its own liability.
