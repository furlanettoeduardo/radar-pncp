---
status: accepted
date: 2026-12-14
decision-makers: Eduardo Furlanetto
---

# A web console served by radar-api, as static files, without a framework

## Context and Problem Statement

Stage 07 put matches behind a REST API, and the only way to use it was curl. A company that wants
to read its opportunities, tune a profile or say a match was not relevant needs pages, and so does
the operator who registers companies and hands them keys.

The constraints are the ones every stage carries: two JVMs share a 400 MiB ceiling on a t3.micro,
the AWS footprint stays inside the free tier (ADR 0019), and a new runtime dependency is a
decision to ask about, not to make.

## Decision Outcome

### Static files in radar-api, at the root

The console is `index.html`, one stylesheet and three ES modules in
`radar-api/src/main/resources/static`, served by Spring MVC's resource handler at `/`, on the same
origin and port as the API. No new dependency: the resource handler is already part of
`spring-boot-starter-web`. Nothing changes in AWS: the console ships inside the image that already
runs.

The files are revalidated on every load (`Cache-Control: no-cache`, a 304 when unchanged), so a
deploy is picked up on the next visit.

### Plain JavaScript, no build

No framework and no Node build: a hash router and one function per screen, about a thousand lines
in all. The Maven build stays the only build. What could be pure is pure (`format.js`: the PNCP
link, money, deadlines, the profile form's body, error sentences) and is tested with Node's
built-in runner, `node --test`, which needs no package; CI runs it next to `mvn verify`.

### A key that only this page can read

> Superseded for people by [ADR 0024](0024-accounts-with-a-password-and-a-session-cookie.md): they
> sign in with a password and carry a cookie. A key is kept in the tab only when an operator opens a
> company's console with it.

The company's key, or the operator's token, is typed in and kept in the tab's `sessionStorage`:
it is gone when the tab closes, and other tabs and sites cannot read it. Whatever script runs in
the page can, so every response carries a policy that lets the page run only its own scripts and
styles and talk only to its own origin:

```
default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self';
connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'
```

with `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`,
`Cross-Origin-Opener-Policy: same-origin` and a `Permissions-Policy` that turns off device features
(`SecurityHeadersFilter`, ahead of the key check, so a refused request carries them too).
`Strict-Transport-Security` is sent only when the request came over HTTPS, directly or through
Caddy's `X-Forwarded-Proto`: without a domain the console is reached through an SSM port forward
on plain HTTP to localhost, where HSTS would be wrong. The
console is written for that policy: no inline script or handler, every value from the API set as
text and never parsed as markup, widths set through the CSSOM rather than style attributes, and
an id taken from the address bar used in an API path only when it is a UUID.
API answers are `Cache-Control: no-store`, since one of them carries a new key.

A cookie session was the alternative. It would keep the key out of script's reach, but it needs
CSRF protection, a login endpoint and server-side session state, for a console whose keys are
already scoped to one company and revocable by the operator.

### The breakdown, without a copy of the weights

Each reason in a match now carries `weight`, the most its rule can give. The console draws the
score as a stacked bar out of 100, the points each rule gave from the left, then what is waiting
for classification, missed or unavailable, with a mark at the profile's minimum score. A copy of
the weights in JavaScript would drift from the scoring the day the weights change; the field is
additive and existing clients ignore it.

### Portuguese on screen, English in the code

The people who use the console are Brazilian companies reading Brazilian notices, so every string
on screen is Brazilian Portuguese. Identifiers, comments and documentation stay in English, as the
rest of the repository. The reasons inside a breakdown come from the domain in English and are
shown as a technical detail under a Portuguese label.

### Considered Options

- **A framework (React, Vue) with a Node build, served from S3 and CloudFront.** Better for a large
  product; here it adds a second build and toolchain, and an AWS footprint change, for five screens.
- **Swagger UI (springdoc).** A page for trying endpoints, not a product, and a runtime dependency
  that ADR 0018 already declined on memory.
- **Server-rendered pages (Thymeleaf).** A new dependency and template rendering on the heap, and
  the same JSON API would still be needed by other clients.

## Consequences

- Good: anyone with a key reads and acts on their matches in a browser; the operator issues keys
  without curl.
- Good: no dependency, no build step, no AWS change; the memory cost is the handful of files the
  resource handler serves.
- Bad: the console's markup is built in JavaScript, which is more code than templates for the same
  screens; it stays small only while the console does.
- Bad: a key in `sessionStorage` is readable by script in the page, so the content policy is part
  of the security model, and any change to it is a security change.
