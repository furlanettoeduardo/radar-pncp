# HTTP API

`radar-api`, port 8080. A web console for companies and the operator is served at `/` on the same
port ([ADR 0021](adr/0021-a-web-console-served-by-radar-api.md)); it uses exactly the endpoints
below. Every path below is under `/api/v1`. A program sends
`Authorization: Bearer <token>`; a browser signs in and carries a session cookie instead
([Signing in](#signing-in)). Every error is an [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)
problem document (`application/problem+json`) with a stable `code`. The design is in
[ADR 0018](adr/0018-a-rest-api-with-api-keys-and-no-graphql.md).

| Code | Status | When |
| --- | --- | --- |
| `unauthorized` | 401 | No token or session, or a wrong, revoked or expired one. The same answer for all. |
| `bad_credentials` | 401 | Signing in with a wrong password or an unknown email: the same answer for both. |
| `not_from_console` | 403 | A session tried to change something without `X-Radar-Console`. |
| `key_required` | 403 | Setting a company's login with a session; only its key can. |
| `sign_up_closed` | 403 | Companies cannot register themselves on this server. |
| `invalid_request` | 400 | The domain refused the input; `detail` says why. |
| `not_found` | 404 | Missing, or another company's. The same answer for both. |
| `conflict` | 409 | The operator registered a CNPJ that already exists. |
| `cnpj_taken`, `email_taken` | 409 | A sign up, or a new login, with a CNPJ or an email that is already in use. |
| `limit_reached` | 409 | A company already has 20 profiles. |
| `length_required` | 411 | A request under `/auth/` without a declared length. |
| `too_large` | 413 | A request body over 64 KiB. |
| `too_many_attempts` | 429 | Too many sign ins or sign ups. `Retry-After` says how long to wait. |
| `internal_error` | 500 | Anything else. Nothing about the inside of the service is shown. |

Every answer under `/api/` is `Cache-Control: no-store`, and every response, the console's files
included, carries a content security policy that lets a page run only this origin's scripts.

## Signing in

For people, in a browser; the design is in
[ADR 0024](adr/0024-accounts-with-a-password-and-a-session-cookie.md). These need no credentials.
Signing in sets the cookie `radar_session` (`HttpOnly`, `SameSite=Strict`, 30 days), which then
stands for the account on every endpoint it may use. A request that changes something with a session,
and every `POST` here, must carry the header `X-Radar-Console`, with any value.

| Endpoint | Body | Answer |
| --- | --- | --- |
| `GET /auth/session` | | `{ "session": { "kind", "email" } or null, "signUp", "operatorSetup" }` |
| `POST /auth/login` | `email`, `password` | `200` and the session |
| `POST /auth/sign-up` | `cnpj`, `primaryCnae`, `state`, `email`, `password` | `201`, the company registered and signed in |
| `POST /auth/operator` | `token`, `email`, `password` | `201`, an operator created or given a new password |
| `POST /auth/logout` | | `204`, the session ended on the server |

`kind` is `company` or `operator`. A new password has 8 to 128 characters.

## Operator endpoints

Under `/api/v1/admin/`, for an operator's session or the token in `RADAR_ADMIN_TOKEN`: at least 32
characters, or blank, which means there is no token. A company's key or session is never accepted
here.

### `GET /admin/companies`

The registered companies by CNPJ, with the emails that sign in for each. `limit` (1 to 100, default
50) and `offset`.

```json
{ "data": [{ "id": "…", "cnpj": "11222333000181", "primaryCnae": "6201-5/01", "state": "SP",
             "logins": ["compras@empresa.com.br"] }],
  "meta": { "total": 1, "limit": 50, "offset": 0 } }
```

### `POST /admin/companies`

Registers a company and returns its first API key. **The key is shown here and never again.**

```json
{ "cnpj": "11.222.333/0001-81", "primaryCnae": "6201-5/01", "state": "SP" }
```

`201 Created`, `Location: /api/v1/admin/companies/{id}`:

```json
{ "id": "…", "cnpj": "11222333000181", "primaryCnae": "6201-5/01", "state": "SP",
  "apiKey": "rk_…" }
```

The CNPJ may be formatted or not, numeric or alphanumeric (IN RFB 2.229/2024).

### `POST /admin/companies/{id}/api-keys`

Issues a new key for the company and revokes the one it had. `201 Created`:
`{ "apiKey": "rk_…" }`.

## Company endpoints

Authenticated with the company's own key or session. Everything is scoped to the calling company.

### `PUT /company/login`

With the key only: sets the company's login, `{ "email", "password" }`, replacing the one it had and
ending its sessions.

### `GET /company`

The calling company: `{ "id", "cnpj", "primaryCnae", "state" }`.

### `GET /company/notifications` and `PUT /company/notifications`

Where the company's match digests go: `{ "email": "compras@empresa.com.br" }`, or `{ "email": null }`
when it receives none. `PUT` with an address sets it, and with `null` or a blank string clears it,
which is how a company stops the emails. An address is checked for shape only: one `@`, something on
each side, a dot in the domain, no blanks, at most 254 characters; anything else is a `400`.

A digest lists the company's open matches it was not told about yet, best score first, at most
twenty, and goes out at 08:10, 13:10 and 18:10 in Brasília when there is something new. Sending is
off unless the operator switched it on; see [ADR 0023](adr/0023-match-digests-by-email-over-plain-smtp.md).

### Search profiles

| Method and path | Answer |
| --- | --- |
| `GET /profiles` | `200`, `{ "data": [profile, …] }` |
| `POST /profiles` | `201`, the profile, with `Location` |
| `GET /profiles/{id}` | `200`, the profile |
| `PUT /profiles/{id}` | `200`, the profile as replaced |
| `DELETE /profiles/{id}` | `204`; its matches go with it |

A profile:

```json
{
  "id": "…",
  "keywords": ["notebooks", "computador portátil"],
  "cnaes": ["6201-5/01"],
  "states": ["SP", "RJ"],
  "valueRange": { "minimum": "1000", "maximum": "100000" },
  "minimumScore": 50
}
```

`valueRange` may be `null`. `minimumScore` is 0 to 100. A profile holds at most 50 keywords, 50
CNAEs, each at most 100 characters, and a company at most 20 profiles: every keyword is matched
against every open notice each hour, so a profile's size is a cost all companies share. How each field scores is in
[ADR 0005](adr/0005-scoring-weights-disqualification-and-time.md). A changed profile is applied
at the next hourly matching run.

### `GET /profiles/{id}/matches`

The profile's matches, best score first. Query parameters: `limit` (1 to 100, default 20),
`offset` (default 0), `includeClosed` (default `false`; matches of notices whose proposal window
closed are history).

```json
{
  "data": [
    {
      "id": "…",
      "score": 82,
      "evidenceCoverage": 100,
      "provisional": false,
      "evaluatedAt": "2026-12-08T18:30:30.001290Z",
      "reasons": [
        { "rule": "KEYWORD", "outcome": "CONTRIBUTED", "points": 30, "weight": 30,
          "reason": "matched 1 of 1 keywords: notebooks" }
      ],
      "procurement": {
        "controlNumber": "44935278000126-1-000101/2026",
        "objectDescription": "Aquisição de notebooks para escolas",
        "state": "SP",
        "estimatedValue": 50000,
        "modality": "Pregao - Eletronico",
        "proposalClosesAt": "2026-12-28T15:00:00Z"
      },
      "feedback": "RELEVANT"
    }
  ],
  "meta": { "limit": 20, "offset": 0, "total": 1 }
}
```

- `provisional` is true while a rule is still waiting for an input, today the segment that
  enrichment fills in. Such a score can still rise; see
  [ADR 0006](adr/0006-separate-pending-inputs-from-unavailable-ones.md).
- `evidenceCoverage` is the share of the weight that could be evaluated.
- `weight` is the most a rule can give, so `points` reads as "15 of 30" without a client keeping
  its own copy of the weights.
- `feedback` is the caller's latest verdict, or `null`.

### `POST /matches/{id}/feedback`

`{ "verdict": "RELEVANT" }` or `{ "verdict": "NOT_RELEVANT" }`. `201 Created`:
`{ "id", "verdict", "givenAt" }`. Every verdict is kept; the latest is the one shown.
