---
status: accepted
date: 2026-12-15
decision-makers: Eduardo Furlanetto
---

# Accounts with an email, a password and a session cookie, next to the API keys

## Context and Problem Statement

The console had no accounts. A company pasted its API key and the operator pasted
`RADAR_ADMIN_TOKEN`, again in every tab, because the key lived in the tab's session storage
([ADR 0021](0021-a-web-console-served-by-radar-api.md)). A key is the right credential for a program
and the wrong one for a person, and only the operator could register a company.

## Decision Outcome

- **One sign in for everybody.** An account is an email and a password, and is either one company's
  or an operator's. The account says which, so the page does not ask.
- **Companies sign themselves up** with CNPJ, CNAE, state, email and password, and are signed in at
  once. `radar.accounts.sign-up-enabled` is off by default, because opening a service to strangers is
  the operator's decision; local compose switches it on. At most 5 sign-ups an hour from one address
  and 30 from everyone, so one caller cannot use up everybody's.
- **Operators are created with the operator token**, never by public sign-up: whoever could create
  one that way would own every company. The token is typed once, and typing it again replaces a
  forgotten password.
- **A company that only has a key** gives itself a login with that key, which is also how it
  recovers a forgotten password. It replaces the login there was: a leaked key may have been used to
  create one, and it must not outlive the key. A session cannot do it, so a borrowed browser cannot
  change who signs in. An operator can issue the key from the new list of companies.
- **The session is a cookie no script can read**: 32 random bytes, `HttpOnly`, `SameSite=Strict`,
  `Secure` unless switched off for plain HTTP on a local machine, 30 days from sign in. Only its
  SHA-256 is stored. Signing out deletes it on the server, and a new password ends every session.
- **Cross-site requests are refused twice.** Another site's request does not carry the cookie, and a
  session may only change something with the header `X-Radar-Console`, which another origin cannot
  add without a permission this service never gives. A request that presents a bearer token is judged
  by it alone, never by the cookie beside it.
- **Passwords are hashed with PBKDF2-HMAC-SHA512, 210,000 iterations**, from the JDK, with a random
  salt and the cost kept in the hash. The measurement below is why it is not SHA-256.
- **Guessing is limited** before a password is hashed: five attempts in fifteen minutes at one email
  from one address, fifty at one email from anywhere, and twenty a minute from one address. Counting
  by email alone would let anybody lock anybody out with five wrong guesses. The address is the last
  entry of `X-Forwarded-For`, the one the proxy in front wrote. An unknown email does the same work and gets the same answer as a wrong password. At most
  two hashes run at once, so a flood of sign-ins is turned away instead of taking both CPUs.
- **Keys stay**, for programs, unchanged. So does the operator token on the admin endpoints.

### The hash, measured

In the image's base, two CPUs, five runs of each. OWASP gives the two as equivalent in strength:

| Algorithm | With the image's `-XX:TieredStopAtLevel=1` | Without it |
| --- | --- | --- |
| PBKDF2-HMAC-SHA256, 600,000 | 2,084 to 3,140 ms | 229 to 828 ms |
| PBKDF2-HMAC-SHA512, 210,000 | 1,250 to 1,764 ms | 275 to 1,563 ms |

The flag keeps the optimising compiler out, and with it the fast SHA. It is part of what holds both
JVMs under their ceiling ([configuration.md](../configuration.md)), so the algorithm moved instead.
Through the running service a sign in went from 2.2 s to 0.86 s, once every thirty days.

### Consequences

- Good: nobody pastes a token to read their matches, and a company starts without the operator.
- Good: no new dependency, and script in the page no longer reaches a person's credential. The one
  key still kept in a tab is the one an operator opens on purpose to see a company's console.
- Bad: **an email is not verified.** Somebody can sign up with an address or a CNPJ that is not
  theirs, and the CNPJ is then taken. Digests therefore never go to the account's email by
  themselves: the company sets that address separately. Verification and recovery by email come
  before the sign-up is opened on the internet.
- Bad: an attacker with ten or more addresses can still lock one email out of signing in, fifteen
  minutes at a time, and one with many can keep both hashing turns busy. Sessions already open are
  not affected. Stopping that is the work of something in front of the service.
- Bad: signing up says when a CNPJ or an email is taken, which tells a stranger who is registered.
  The sign-up limits bound how fast it can be asked.
- Bad: the limits live in memory, which is right for one instance and not for two.

## Considered Options

- **Spring Security.** Declined in ADR 0018 on memory; what is needed here is one filter and one
  table of sessions.
- **bcrypt or Argon2.** A new dependency. PBKDF2 is on OWASP's list and in the JDK.
- **JWT.** It cannot be revoked without the table it is meant to avoid.
- **Signing in with Google.** No password to keep, but an external service, a registered
  application and a domain first. It can be added beside this one.
- **A link by email instead of a password.** Depends on email reaching strangers, which needs the
  verified domain that does not exist yet.
