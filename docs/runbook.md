# Runbook — ingestion

What to check when something looks wrong, and what the numbers behind it mean.

`infra/terraform` creates the queues and the alarms from the numbers on this page; the
[Alarms](#alarms) section says what to do when each one fires. Deploying, reaching the API and
rotating secrets are in [infra/README.md](../infra/README.md).

## Queue attributes

| Attribute | Value | Label | Basis |
| --- | --- | --- | --- |
| `VisibilityTimeout` (main) | **30s** | **Reasoned** | The work behind one message is a single database round trip, measured in milliseconds, so this is about a hundred times the expected handling time. It is also the base of the transient-failure backoff, which is why it is not simply as small as possible. |
| `maxReceiveCount` | **3** | **Guess, deliberately low** | A genuinely poisoned message should stop being retried quickly and become visible. Low is only safe because a database outage no longer consumes these — see below. |
| `MessageRetentionPeriod` (main) | **4 days** | **Reasoned** | Must comfortably exceed the longest a message can legitimately be in flight, which is the ~10.5 minute backoff span, and must survive an outage that starts on a Friday evening. |
| `MessageRetentionPeriod` (DLQ) | **14 days** | **SQS maximum** | A message nobody has diagnosed yet is worth keeping for as long as SQS allows. This is the ceiling, not a preference. |
| `ReceiveMessageWaitTimeSeconds` | **20s** | **SQS maximum** | Long polling. An idle consumer at the maximum spends about 129,600 receive requests a month; anything shorter spends more for no benefit. |
| **CloudWatch log retention** | **14 days** | **Derived — must be ≥ DLQ retention** | See below. |

### Log retention is at least DLQ retention, and that is not a coincidence

**DLQ retention: 14 days. Log retention: 14 days.** Side by side, because one constrains the other.

**A message on the dead letter queue carries no reason.** SQS records that it exceeded
`maxReceiveCount`, not what went wrong on any of those receives. The only account of that is the
consumer's log line, correlated by message id.

So if logs expire before the DLQ does, there is a window in which a message is still sitting there,
still redrivable, and **no longer diagnosable**. Raising DLQ retention without raising log retention
opens that window silently. If one of the two numbers moves, the other moves first.

## Redrive

**Redrive is safe, because the consumer is idempotent.** Ingestion deduplicates on the content hash,
so replaying a message that was already processed stores nothing and counts as `unchanged`. There is
no need to work out which DLQ messages were already applied before redriving them.

**The DLQ can contain messages that were processed successfully.** A message is dead-lettered when
it exceeds its receive count, and a receive can fail after the work was done — a crash between
storing and acknowledging, for instance. Do not assume a message on the DLQ represents lost data;
assume it represents an unfinished conversation with SQS.

**Before redriving, read the logs.** Redriving poison simply fills the DLQ again three receives
later. Find the message id in the logs first:

- `poison message <control number> on receive N` — the payload or the contract is wrong. Redriving
  changes nothing until the cause is fixed. A schema version newer than this consumer understands is
  the one case where redrive after a deploy is exactly right.
- `transient failure consuming <control number> ... hiding it for Ns` — the database was unavailable
  and the message was waiting it out. Reaching the DLQ anyway means the outage outlasted about ten
  and a half minutes, and redrive is the correct response once the database is back.

## Health queries

Run against the application database.

**Anything permanently lost:**

```sql
SELECT publication_date, modality_code, state, detected_at
FROM discovery_coverage_gap
WHERE resolved_at IS NULL
ORDER BY publication_date;
```

Empty is the healthy state, which is the point of a separate table. A row means a publication date
left the lookback window without any cycle ever completing it after that date closed, and its
notices were never collected. It is recoverable only by backfill. This is what
the `radar-pncp-coverage-gap` alarm fires on, from the log line the job writes for it.

**Backfills that are stuck:**

```sql
SELECT cycle_date, publication_date, modality_code, state, attempts, last_failure_at, last_failure
FROM discovery_chunk
WHERE origin = 'MANUAL'
  AND completed_at IS NULL
  AND attempts >= 8
ORDER BY publication_date;
```

Eight attempts is a full day of cycles. A manual chunk retries every cycle until it succeeds or
somebody removes it, so without this query a backfill that can never succeed retries forever and
quietly. Each failure is also logged at WARN with its attempt count.

**What the current cycle still owes:**

```sql
SELECT publication_date, modality_code, state, attempts, last_failure
FROM discovery_chunk
WHERE completed_at IS NULL
  AND (cycle_date = (now() AT TIME ZONE 'America/Sao_Paulo')::date OR origin = 'MANUAL')
ORDER BY publication_date, modality_code;
```

Non-empty between cycles is normal — the next attempt is at most three hours away. Non-empty and
unchanged across several cycles is not.

## Backfill

To fetch a publication date again, record a manual chunk and let the next cycle do the work. The
fetching, publishing and completion ordering then exist once rather than twice.

Run `radar-api/src/main/resources/db/operations/backfill-discovery-chunk.sql` with **bound**
parameters — never substituted into the text, and never typed by hand against production. In
production, run it on the instance through Session Manager, with a throwaway PostgreSQL client
container and `psql -v` variables, which psql binds as parameters with `:'name'`.

| Parameter | Meaning |
| --- | --- |
| `publication_date` | the Brazilian calendar date to refetch, `yyyy-mm-dd` |
| `modality_code` | 4, 6 or 8 |
| `state` | two-letter code, e.g. `SP` |

It is safe to run twice: the second run resets the chunk rather than failing. A manual chunk is
never reported as a coverage gap, never extends how far back discovery is considered responsible,
and resolves any open gap for that date when it completes.

To stop a backfill that cannot succeed, delete its row.

## Why a database outage no longer fills the DLQ

Worth knowing before changing any of the numbers above.

A redrive policy counts receives and cannot see why a receive failed. With three receives at a plain
30 second visibility timeout, **any database outage longer than about ninety seconds dead-letters
every message in flight** — and an RDS single-AZ maintenance reboot is minutes.

The consumer therefore distinguishes the two; the decision and its alternatives are recorded in
[ADR 0012](adr/0012-transient-failures-extend-visibility.md). A transient failure extends the message's visibility
instead of letting it come straight back: 30s after the first receive, then 10 minutes after the
second, so the three attempts span about ten and a half minutes. The third receive is the last and
is not extended: if it fails too, the message goes to the dead letter queue straight away, logged as
a transient failure that outlasted its retries. The arithmetic is in
[ADR 0013](adr/0013-backoff-is-sized-by-attempts-not-waits.md). Extending visibility does not
consume a receive.

Consequences to keep in mind:

- **`maxReceiveCount: 3` is not the ninety-second budget it looks like.** It is about ten minutes
  for transient failures and about ninety seconds for poison.
- **Raising the visibility timeout raises the whole backoff**, since it is the base. Changing it
  from 30s to 60s makes the span twenty-one minutes, not eleven.
- An outage longer than ten and a half minutes still dead-letters, and that is intended: at that
  point an operator should know, and redrive is safe.

## Enrichment

The hourly job that classifies open procurements with a model. The design is in
[ADR 0016](adr/0016-enrichment-is-a-scheduled-job-with-a-call-ceiling.md); every number is in
[configuration.md](configuration.md#enrichment--radarenrichment).

### Switching it on, pausing it, and the bill

| To | Set | Effect |
| --- | --- | --- |
| Turn it on, against Groq | `RADAR_ENRICHMENT_ENABLED=true` and `RADAR_ENRICHMENT_API_KEY` | Starts at the next `:47`. Without a key the service refuses to start, on purpose. |
| Turn it on, against a local Ollama | `RADAR_ENRICHMENT_ENABLED=true`, `RADAR_ENRICHMENT_BASE_URL=http://localhost:11434/v1`, `RADAR_ENRICHMENT_MODEL=llama3.2:3b`, `RADAR_ENRICHMENT_RESPONSE_FORMAT=json_object`, `RADAR_ENRICHMENT_REASONING_EFFORT=` | No key needed. The compose file sets these by default for the host's Ollama. |
| Pause it without a deploy of code | `RADAR_ENRICHMENT_CALLS_PER_DAY=0` | Every run stops at its first candidate with `budget spent`. Nothing is lost; candidates stay pending. |
| Change the model | `RADAR_ENRICHMENT_MODEL` | Every later call goes to it. Answers already kept stay; they are keyed by text and prompt, not by model. |
| Change when it runs | `RADAR_ENRICHMENT_CRON` | A Spring cron, in Brasilia time. |

The worst case per day is `calls-per-day` calls, whatever they return. Read the actual spend off
`radar.enrichment.tokens`, tagged `input`, `output`, `cache_read` and `cache_write`.

### What to watch

`radar.enrichment.outcome`, by `outcome`:

| Outcome | Normal | Worth a look |
| --- | --- | --- |
| `classified` | Most of every run | Zero for a day while `enabled` is true |
| `cache_hit` | Some: one text, several notices | |
| `declined`, `already_declined` | A few: texts too vague, or refused | A run where most are declined: read the reasons in the log, then the prompt |
| `unavailable` | Rare, and the run stops at it | Several runs in a row: the provider is down, the key is wrong, or the model id is |
| `budget_spent` | Once a day when the ceiling binds | |

`unavailable` loses nothing. The procurements stay pending and the next run takes them. A 401 or a
404 is also `unavailable`, never `declined`, so a wrong key does not blacklist good texts: fix the
key and the next run proceeds.

### Health queries

```sql
-- Open notices still waiting for a classification, under prompt version 1.
SELECT count(*)
FROM procurement p
WHERE p.proposal_closes_at > now()
  AND NOT EXISTS (
    SELECT 1 FROM enrichment e
    WHERE e.text_hash = encode(sha256(convert_to(p.object_description, 'UTF8')), 'hex')
      AND e.prompt_version = 1);

-- Calls spent in the last 24 hours, against the ceiling.
SELECT count(*) FROM enrichment_call WHERE called_at > now() - INTERVAL '24 hours';

-- Why texts were refused, most recent first.
SELECT reason, count(*) FROM enrichment_decline GROUP BY reason ORDER BY count(*) DESC;
```

### Asking again

- **One refused text**: delete its row from `enrichment_decline`. It becomes a candidate again at
  the next run, if its notice is still open.
- **Everything, after changing the prompt or the answer format**: raise
  `ChatCompletionsEnrichmentProvider.PROMPT_VERSION` in the same change. Answers under the old version stop
  being cache hits and are asked again, soonest to close first, within the ceiling. Old rows are
  kept and cost nothing; they are what a comparison between prompts would read.

## Matching

The hourly run in `radar-api` that scores every open notice against every search profile. The
design is in [ADR 0017](adr/0017-matching-rescores-the-open-window-hourly.md).

`radar.matching.decisions`, by `decision`: `matched` and `potential` are upserts, `removed` is a
pair that no longer holds. Each run logs one line with the same counts and, if it stopped early,
why. A run that finds no profiles scores nothing and writes nothing, which is correct before the
first profile exists.

```sql
-- A profile's matches, best first, as the API will list them.
SELECT procurement_control_number, score, evidence_coverage, provisional, evaluated_at
FROM match WHERE profile_id = :profile AND status = 'MATCHED' ORDER BY score DESC;

-- What enrichment will be aimed at next: open notices some profile could match once classified.
SELECT m.procurement_control_number, max(m.ceiling) AS best_ceiling
FROM match m JOIN procurement p ON p.control_number = m.procurement_control_number
WHERE m.status = 'POTENTIAL' AND p.proposal_closes_at > now()
GROUP BY m.procurement_control_number ORDER BY best_ceiling DESC LIMIT 20;
```

To pause matching, set `RADAR_MATCHING_ENABLED=false` and restart `radar-api`. Matches already kept
stay as they were last scored.

## Notifications

The match digests by email, in `radar-api`; the design is in
[ADR 0023](adr/0023-match-digests-by-email-over-plain-smtp.md) and the settings in
[configuration.md](configuration.md).

`radar.notifications.digests`, by `outcome`: `delivered`, `rejected` (the server refused that
recipient; the company is tried again next run) and `unavailable` (the server could not be used; the
run stopped). Alert on `rejected` staying above zero across runs: a refused address is retried
three times a day and never fixes itself. Each run logs one line with the counts and, if it stopped, why. A digest delivered but
not recorded is logged as an error and may be repeated once; nothing is lost.

```sql
-- Companies receiving digests, and when each was last told something.
SELECT c.cnpj, c.notification_email, max(n.notified_at) AS last_digest
FROM company c LEFT JOIN match_notification n ON n.company_id = c.id
WHERE c.notification_email IS NOT NULL GROUP BY c.cnpj, c.notification_email;

-- What the next run would send, per company.
SELECT sp.company_id, count(*) AS pending
FROM match m JOIN search_profile sp ON sp.id = m.profile_id
JOIN procurement p ON p.control_number = m.procurement_control_number
WHERE m.status = 'MATCHED' AND p.proposal_closes_at > now()
  AND NOT EXISTS (SELECT 1 FROM match_notification n WHERE n.match_id = m.id)
GROUP BY sp.company_id;
```

To pause digests, set `RADAR_NOTIFICATIONS_ENABLED=false` and restart `radar-api`; matches found
meanwhile are sent in the first digest after it is switched back on, if their notices are still open.
A company that wants no more email clears its address in the console's Notificações screen.

## The HTTP API

The reference is [api.md](api.md); the design is in
[ADR 0018](adr/0018-a-rest-api-with-api-keys-and-no-graphql.md).

### Operators and their passwords

On the sign in page, **Primeiro acesso do operador** asks for `RADAR_ADMIN_TOKEN` once and creates an
operator account, which then signs in with its email and password. The same form with the same email
replaces a forgotten password.

### Onboarding a company

A company can register itself when `RADAR_SIGN_UP_ENABLED=true`. Otherwise, or for one that will
use the API, an operator registers it in the console, or with the token:

```bash
curl -X POST https://<host>/api/v1/admin/companies \
  -H "Authorization: Bearer $RADAR_ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"cnpj": "11.222.333/0001-81", "primaryCnae": "6201-5/01", "state": "SP"}'
```

The answer carries the company's key, `rk_…`, **once**. Hand it over by a channel the company
trusts; it cannot be shown again, only replaced.

### A company that forgot its password

Issue it a new key from the list of companies in the operator's console, or as below. With the key,
**Tenho uma chave de API ou esqueci a senha** on the sign in page sets a new password. Issuing a key
revokes the one the company's programs use.

### A leaked or lost key

`POST /api/v1/admin/companies/{id}/api-keys` with the operator token issues a new key and revokes the
old one at once. There is no way to recover a key, by design: only its hash is stored.

### A leaked operator token

Change `RADAR_ADMIN_TOKEN` and restart `radar-api`, then **look for operators nobody knows**: the token
creates accounts, and those outlive it. Company keys are unaffected. With the variable blank, the
token opens nothing, which is the safe state to fall back to.

```sql
SELECT id, email, created_at FROM account WHERE role = 'OPERATOR' ORDER BY created_at;
-- Deleting the account ends its sessions with it.
DELETE FROM account WHERE id = :id AND role = 'OPERATOR';
```

```sql
-- Keys per company, live and revoked.
SELECT c.cnpj, count(*) FILTER (WHERE k.revoked_at IS NULL) AS live, count(*) AS issued
FROM company c LEFT JOIN api_key k ON k.company_id = c.id GROUP BY c.cnpj;
```

## Alarms

Every alarm goes to the SNS topic's email. Each one means a person has something to do.

| Alarm | Means | Do |
| --- | --- | --- |
| `radar-pncp-dead-letters` | A message failed three receives | Read the log line for its control number, fix the cause, then [redrive](#redrive). |
| `radar-pncp-queue-not-draining` | A notice has waited over an hour | The consumer is down or failing: check `radar-ingestion`'s logs and `systemctl status radar`. |
| `radar-pncp-coverage-gap` | A publication date was never collected | [Backfill](#backfill) it. The only alarm that means data was lost. |
| `radar-pncp-instance-recover` | The host failed; EC2 moved the instance | Nothing, if it comes back healthy. Check the services started. |
| `radar-pncp-instance-unhealthy` | The instance failed its own check; EC2 rebooted it | Look at the console output and the logs from before the reboot. |
| `radar-pncp-cpu-credits-low` | Standard credits nearly spent; throttling is next | Usually a runaway loop or an oversized discovery window; see what is busy. |
| `radar-pncp-db-storage-low` | Under 2 GiB left of 20 | Check `match` and `feedback` growth; matches of closed notices are the first retention candidate. |
| `radar-pncp-db-memory-low` | The database is short of memory | Check for long-running queries in `pg_stat_activity`. |
| `radar-pncp-db-connections-high` | More connections than the two pools explain | Something else is connecting; find it in `pg_stat_activity`. |
| `radar-pncp-rejected-notices` | Over 10 notices an hour the mapper could not read | Read the `PNCP notice rejected` lines: a field PNCP changed, or a mapper bug. Compare with docs/samples. |

Logs are in the CloudWatch log group `/radar-pncp`, one stream per service, kept 14 days.
