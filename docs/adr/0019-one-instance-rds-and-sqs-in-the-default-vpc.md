---
status: accepted
date: 2026-12-08
decision-makers: Eduardo Furlanetto
---

# One instance, RDS and SQS in the default VPC, with secrets that never reach Terraform state

## Context and Problem Statement

Stage 08 deploys what stages 01 to 07 built. CLAUDE.md fixes the frame: a `t3.micro`, two JVMs at
256 MB, the AWS free tier, `us-east-1`, and no EKS, ALB, NAT gateway or Fargate. Within it, the
questions are how the services run, how the API is reached safely without a load balancer, where
secrets live, and what tells a person that something is wrong.

## Decision Outcome

### Two containers under systemd, on one instance, from images CI publishes

Docker Compose on Amazon Linux 2023, started by a systemd unit, from images CI builds and pushes to
GHCR on every push to `main`, tagged with the commit. The instance pulls a tag, so a deploy is a
change of `image_tag` and a rollback is the previous one. GHCR rather than ECR: the repository is
public, so pulls need no credentials and cost nothing.

`-XX:+ExitOnOutOfMemoryError` is set in production, with `restart: unless-stopped`: a JVM that ran
out of heap is restarted rather than left running in a state nobody can reason about. This was
deferred from the code quality pass to here.

### The default VPC, no NAT, no open ports by default

The default VPC's subnets are public, which lets the instance reach PNCP, SQS, SSM and the model
provider without a NAT gateway, the most expensive line a small AWS bill usually has. The
instance's security group has **no ingress at all** unless `domain_name` is set; it is managed
through Session Manager, so there is no port 22 and no key pair. RDS is not publicly accessible
and admits only the instance's security group.

### TLS without a load balancer: Caddy, and only with a domain

The API carries bearer keys, so it must never be served over plain HTTP across the internet.
Without a domain, it is reached through an SSM port forward. With one, Caddy terminates TLS with a
Let's Encrypt certificate and proxies to radar-api; it is a small Go process outside the two JVMs'
400 MiB, capped at 64 MiB.

### Secrets: generated ephemerally, written only to RDS and SSM

The database password and the operator token are `ephemeral` random values sent through write-only
arguments (`password_wo`, `value_wo`). They exist in RDS and in SSM SecureString parameters, and
**never in the Terraform state**, so a copy of the state is not a copy of the credentials.
`secrets_version` is how a rotation is asked for. The model provider's key is not Terraform's to
know: an operator puts it in SSM by hand. The instance fetches all three at every service start, so
a rotation takes effect with a restart, and they never appear in user data.

### Hardening, after a review

A security review of the first version found the Compose binary installed without a checksum, the
images deployed by a moving tag, every secret given to both services, the API's containers able to
reach the instance role through the metadata service, failed secret reads written as empty values,
and an unverified TLS connection to the database. All are fixed: a published SHA-256 is checked, a
deploy names a full commit SHA and Caddy a digest, each service receives only its own secrets, the
public-facing Docker network is cut off from `169.254.169.254`, a failed read stops the service
start, and JDBC uses `sslmode=verify-full` against the RDS certificate bundle. What remains open is
listed in infra/README.md.

### Alarms that each mean a person must act

Ten CloudWatch alarms, the free tier's ten, to one SNS email topic: a dead-lettered
message, a queue not draining, a coverage gap, the instance failing its system check (EC2 recovers
it) or its instance check (EC2 reboots it), CPU credits nearly spent, the database's storage,
memory and connections, and more than ten notices an hour the mapper could not read. The coverage
gap, the one alarm that means data was lost, and the rejections are metric filters on log lines
the services already write: exporting Micrometer to CloudWatch would
cost heap this design does not have.

### Considered options

- **ECS on EC2.** The scheduler's agent is another process in 1 GiB, for one instance and two
  containers that systemd already restarts.
- **PostgreSQL on the instance.** It would save the RDS line on the bill and spend the RAM the two
  JVMs need, with backups, upgrades and recovery left to us.
- **Secrets Manager.** $0.40 a secret a month, for what SSM SecureString does free.
- **An ALB for TLS.** Not free tier, and forbidden by CLAUDE.md.

### Consequences

- Good, because the whole footprint is in one Terraform root that `fmt` and `validate` check on
  every push, with versions pinned and the provider lock committed.
- Good, because nothing is reachable from the internet unless a domain is configured, and then
  only over TLS.
- Bad, because a deploy replaces the instance: a few minutes of downtime, acceptable for hourly and
  daily jobs, a four day queue and a handful of API clients.
- Bad, because none of this has been applied yet. There were no credentials, and an apply changes a
  bill, which CLAUDE.md reserves for a person. infra/README.md is the procedure, plan first.
- Bad, because the free tier's terms depend on the account's age, and outside them this footprint
  costs roughly $25 to $30 a month.

### Confirmation

CI runs `terraform fmt -check` and `terraform validate` on every push. The user data template was
rendered with and without a domain and the resulting compose files checked with
`docker compose config`. The first real apply should be followed by the memory measurement
configuration.md describes, on the instance, before trusting it.
