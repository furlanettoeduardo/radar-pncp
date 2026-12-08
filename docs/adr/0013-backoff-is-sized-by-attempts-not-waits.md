---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# The transient backoff is sized by the attempts it buys, not by the waits it sets

Amends the numbers in [ADR 0012](0012-transient-failures-extend-visibility.md). The decision there
stands: a transient failure extends the message's visibility, poison is left to the redrive policy.
Only the arithmetic changes.

## Context and Problem Statement

ADR 0012 sized the backoff by summing the wait after each of the three receives:
30s + 2 min + 8 min = 10 min 30s, against an RDS single-AZ maintenance reboot of one to three
minutes.

**The wait after the third receive is never followed by an attempt.** SQS moves a message to the
dead letter queue when a receive beyond `maxReceiveCount` is attempted, so with three receives the
attempts happen at 0s, 30s and 2 min 30s, and the 8 minute extension on the third only postpones
the dead letter queue. The outage the consumer actually survived was **two and a half minutes**,
shorter than the reboot it was sized for. `ConsumerFailuresTest` summed the same three waits and
locked the miscount in.

## Considered Options

- **Multiplier of 20, and no extension on the last receive.**
- **Raise `maxReceiveCount` to 4** and keep the multiplier of 4, so three waits separate four
  attempts: 30s + 2 min + 8 min.
- **Keep extending on the last receive** with any multiplier.

## Decision Outcome

Chosen option: **multiplier of 20, and no extension on the last receive.**

| Receive | Then hidden for | Next attempt |
| --- | --- | --- |
| 1 | 30s | at 30s |
| 2 | 10 min | at **10 min 30s** |
| 3 | not extended: the last receive | none; the redrive policy takes it |

The span between the first attempt and the last is the sum of the waits followed by another
attempt, `ConsumerFailures.attemptSpanSeconds`, and it is what the test now asserts: 630 seconds,
the same ten and a half minutes ADR 0012 intended, now actually delivered.

### Why not raise maxReceiveCount

It would also deliver the span, and poison would take two minutes rather than ninety seconds to
dead-letter, which is tolerable. It is rejected because the count is a queue attribute owned by the
stage 8 Terraform and mirrored in `docker/localstack/create-queues.sh` and the integration tests,
and because ADR 0012 already argued for keeping it low. The multiplier is ours to change; the
count is the queue's.

### Why not keep extending on the last receive

With a multiplier of 20 the third extension would be 12,000 seconds: three hours and twenty minutes
during which a message that has exhausted its retries is hidden instead of visible in the dead
letter queue. It buys no attempt in exchange.

## Consequences

- Good, because the consumer survives the outage ADR 0012 said it did.
- Good, because a message that outlasts every retry reaches the dead letter queue immediately
  instead of hours later, and its last failure is logged as such.
- Bad, because the gap between the second and third attempt is ten minutes. A message caught by an
  outage of thirty seconds still waits ten minutes for its third attempt if its second one also
  failed. Accepted: two consecutive failures already mean the outage is not a blip.
- `visibility-timeout` still scales the whole backoff: at 60s the span is 60s + 20 min = 21 min.
  The coupling ADR 0012 described is unchanged.
