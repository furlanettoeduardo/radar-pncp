---
status: accepted
date: 2026-12-14
decision-makers: Eduardo Furlanetto
---

# Match digests by email, over plain SMTP

## Context and Problem Statement

Until stage 12 a company found out about a match only by opening the console or calling the API.
A dispensa's proposal window is a few working days, so a match nobody looks at in that time is an
opportunity lost, and every paid service in this market sends alerts. The product owner chose email,
through Resend or a company's own SMTP server, and the hosting is moving from AWS to Oracle Cloud,
so the delivery must not be tied to either cloud.

## Decision Outcome

- **One digest per company, three times a day.** At 08:10, 13:10 and 18:10 in Brasília, thirteen
  minutes after the hourly matching run, a company with open matches it was not told about gets
  one message listing them. Never one message per match, and nothing when there is nothing new.
- **What a digest says is a domain rule** (`DigestPolicy`): only notices still open; one entry per
  notice, with the best score any of the company's profiles gave; best score first, then the
  deadline that comes soonest; at most twenty entries, and the rest counted as "and N more" and
  covered all the same, so a notice is never held back to be old news in the next digest.
- **Send, then record.** Only a delivered digest marks its matches in `match_notification`. A digest
  recorded and then lost would hide its matches for good; one sent and not recorded is repeated,
  which is the cheaper mistake. A refused recipient skips that company; a mail server that cannot
  be used stops the run, since every other digest would meet the same wall.
- **A match told once stays told.** `match_notification` has no foreign key to `match`, like
  `feedback`: a pair that stops matching and matches again comes back under the same derived id,
  and the company is not told twice about the same notice.
- **Plain SMTP, plain text.** `spring-boot-starter-mail`, configured from `radar.notifications.smtp.*`.
  Resend, a company's own server, Amazon SES and any other relay speak it, so the provider is
  configuration. Plain text rather than HTML: it reads the same in every client, a notice's text can
  never be markup in it, and there is no template engine to load.
- **The company owns its address.** `PUT /api/v1/company/notifications` sets it; `null` clears it,
  which is how a company stops the emails, and every digest says so.
- **Off by default.** `radar.notifications.enabled`; switched on, a missing sender, host or console
  address stops the startup instead of the first run.

### Consequences

- Good: the provider changes without a release, and nothing ties the project to a cloud.
- Good: local runs send to Mailpit, a container that keeps every message, so nobody real is
  emailed while testing; the same image proves delivery in `SmtpDigestSenderIT`.
- Bad: one new runtime dependency, Jakarta Mail. Its memory is measured in docs/configuration.md.
- Bad: deliverability is the operator's job. Resend needs a verified sending domain (SPF and DKIM)
  before it sends to anyone but the account owner, and a new domain lands in spam until it has a
  reputation.
- Bad: no per-profile or per-frequency preference yet, and no one-click unsubscribe link; clearing
  the address in the console is the only opt-out.

## Considered Options

- **Resend's HTTP API.** One provider only, and an HTTP client and a JSON contract to keep, for
  nothing SMTP does not already do.
- **One message per match.** Twenty matches would be twenty emails, and an inbox that hears from
  us that often learns to ignore us.
- **Hourly digests, after every matching run.** Faster by at most a few hours on windows measured
  in days, at up to twenty-four messages a day.
- **WhatsApp.** Asked for by Brazilian users, but it needs a business account, templates approved
  by Meta and a paid API; worth a stage of its own once email proves the demand.
