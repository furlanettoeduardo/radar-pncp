---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# A REST API with per-company keys, without Spring Security and without GraphQL

## Context and Problem Statement

Stage 07 puts matches in front of the companies they are for. A company registers, describes what
it sells as search profiles, reads its matches with the reasons behind each score, and says
whether a match was relevant. CLAUDE.md lists "REST controllers, GraphQL, matching queries, auth"
for radar-api.

Two JVMs share a 400 MiB ceiling and measured 359.7 MiB at the end of stage 06: about 40 MiB of
headroom for everything stage 07 and later add to either service.

## Decision Outcome

### REST under /api/v1, errors as RFC 9457 problems

Plural, kebab-case resources under `/api/v1`. Every error is a problem document with a stable
`code`. The domain's validation is the request validation: a record that refuses a blank keyword
says why, and that message is the 400's detail. Lists of matches are paged with `limit` and
`offset`, at most 100, with the total in `meta`; a profile has a few hundred matches at most, so
offset paging is not a performance concern. The reference is [docs/api.md](../api.md).

### No GraphQL, on a measurement

`spring-boot-starter-graphql` with a one-field schema was built into the same radar-api image and
measured in compose, idle, six readings each:

| radar-api | Resident |
| --- | --- |
| Without GraphQL | 145.6 MiB |
| With GraphQL | 172.1 MiB |

**26.5 MiB**, two thirds of the remaining headroom, for a second way to ask for the same five
resources. GraphQL earns its cost when clients compose deep, varied queries over a graph; these
clients read a profile's matches and post a verdict. If that changes, the measurement is the
place to start, and a separate process outside the 1 GB box is the likely answer.

### Authentication: per-company API keys in a servlet filter, not Spring Security

Two kinds of caller. The **operator** holds a token from `RADAR_ADMIN_TOKEN`, at least 32
characters, and can use the endpoints under `/api/v1/admin/`, nothing else. A **company** holds its
own key and can do everything else, to its own data only.

**The filter decides on the path the router uses, never on the raw request URI.** The first
version checked the raw URI for the operator's prefix; the raw URI is not percent-decoded and
keeps `;parameters`, while Spring MVC routes on the decoded path without them. A security review
found that `/api/v1/%63ompanies/{id}/api-keys` passed the check with a company key and then
reached the operator's endpoint: any company could have rotated, and so taken over, another
company's key. The path is now normalised exactly as the router normalises it, the operator's
endpoints are an allow-list under one prefix, and `HttpApiIT` sends the encoded, decorated and
double-slashed variants with a company key and expects a 401 for each.

- A key is 32 random bytes, base64url, prefixed `rk_` so a leaked one is recognisable in a log or
  a repository scan. It is shown once and only its SHA-256 is stored: with 256 bits of entropy
  there is nothing to brute force, so no salt or slow hash is needed, and lookup is an index
  probe rather than a comparison an attacker could time.
- Issuing a key revokes the company's previous ones: one working key at a time, and rotation is
  one call.
- A missing, wrong or revoked key gets the same 401. Another company's profile or match is a 404,
  never a 403, so a response never confirms that someone else's id exists.
- The operator token is compared in constant time, and a blank token means nobody is an operator,
  which is the safe default.

A filter of about a hundred lines does this. Spring Security would bring its filter chain,
auto-configuration and classes into the same heap for two bearer token checks; it was not
measured, because the filter needs nothing it provides.

### Bounded input

A request body over 64 KiB is refused with a 413 before it is read. A profile holds at most 50
keywords and 50 CNAEs of at most 100 characters each, and a company at most 20 profiles: every
keyword is matched against every open notice every hour, so one company's profile size is a cost
the scoring run pays for everyone.

### Considered and deferred

- **Rate limiting.** One instance behind no load balancer, a handful of companies: a limiter in
  the JVM would protect little that the box's own size does not. Stage 08 can put limits at the
  edge if the API is exposed beyond a few known clients.
- **OpenAPI.** springdoc adds a runtime dependency and a UI to the heap. The reference is a
  document; a generated spec can come with a build-time plugin, which costs nothing at runtime.

### Consequences

- Good, because the API costs no new runtime dependency: radar-api measured 157.5 MiB with it
  serving requests, and both JVMs 351.5 MiB.
- Good, because a leaked database dump contains no usable credentials.
- Bad, because the ownership check is the controllers' job, not a framework's: `OwnedProfiles` is
  the one place it lives, and `HttpApiIT` holds it to the 404 rule.
- Bad, because there is no GraphQL, which CLAUDE.md listed. This ADR is the reason, with the number.

### Confirmation

`HttpApiIT` runs the whole journey against PostgreSQL: registration, key rotation, profiles,
matching, the match list with its breakdown and provisional flag, feedback, and the 401, 404, 400
and 409 cases. `JdbcApiKeysIT` pins issuing, hashing and revocation.
