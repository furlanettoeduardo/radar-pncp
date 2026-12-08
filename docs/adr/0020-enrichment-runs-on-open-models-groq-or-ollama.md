---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# Enrichment runs on open models: Groq in production, Ollama locally

Supersedes the provider and model decisions of
[ADR 0016](0016-enrichment-is-a-scheduled-job-with-a-call-ceiling.md). Everything else in it
stands: the scheduled job, the outcomes, the call ceiling, the cache.

## Context and Problem Statement

Stage 05 classified notices with Claude, over the Messages API. The project owner decided the
project does not use Anthropic models: enrichment either runs locally, with Ollama, or on Groq.

## Decision Outcome

### One client for both: the OpenAI-compatible chat completions API

Groq serves an OpenAI-compatible API at `https://api.groq.com/openai/v1`; Ollama serves the same
shape at `http://localhost:11434/v1`. `ChatCompletionsEnrichmentProvider` speaks it over Spring's
`RestClient`, as before, so switching between them is configuration: the address, the key, the
model and the answer format. No client library was added; the heap measurement of ADR 0016 still
holds, since the request path is the same size.

### Groq in production, with `openai/gpt-oss-20b`

Read from Groq's documentation on 2026-12-08: the cheapest listed production model, at $0.17 per
million input tokens and $0.36 per million output, and one that holds a **strict** JSON schema, so
the provider itself keeps the answer inside the closed vocabulary. Its free tier, 1,000 requests and
200,000 tokens a day, covers the 200-call ceiling at about 900 tokens a call. Its per-minute limit,
8,000 tokens, is the one a run meets: those calls answer 429 and are retried with backoff, and what
a run cannot finish waits an hour.

### Ollama locally, not in production

The t3.micro has no memory to spare for a model, so Ollama is a developer's option: the compose
file points radar-ingestion at the host's Ollama, with a small model and JSON mode. Most local
models promise valid JSON but not a schema, so the prompt spells the shape out, and the answer is
checked either way.

### What changed in the details

- **Answer format.** `json_schema` with `strict: true` where the model supports it, `json_object`
  where it does not; the prompt now states the JSON shape, so it is prompt version 2, and every
  classification made under version 1 stops being a cache hit.
- **A key only for a remote provider.** A local Ollama needs none; a remote address without a key
  still refuses to start.
- **Refusals.** There is no refusal stop reason on this API. A `content_filter` finish is the
  decline; everything else that is unusable is a failure, counted and declined on the third, as
  before.
- **Reasoning effort.** Sent as `reasoning_effort` to reasoning models such as gpt-oss, low by
  default; blank for models without it.

### Consequences

- Good, because the model is a configuration choice among open models, and the default costs
  nothing inside Groq's free tier.
- Good, because a developer can run the whole pipeline offline against a local model.
- Bad, because a small open model classifies less well than a frontier one. The confidence each
  answer carries, the coverage the matches report and the feedback users give are where that will
  show; the prompt version is the lever when it does.
- Bad, because Groq's free tier is rate limited by the minute, so a full run is often spread over
  more than one hour.

### Confirmation

`ChatCompletionsEnrichmentProviderTest` pins the request and every outcome against a stub of the
API, in both answer formats; `EnrichmentConfigurationTest` pins the key rules; `EnrichmentRunIT`
runs it end to end.
