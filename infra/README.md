# Infrastructure

Terraform for the whole AWS footprint, in `us-east-1`, inside the free tier. The design is in
[ADR 0019](../docs/adr/0019-one-instance-rds-and-sqs-in-the-default-vpc.md).

| Resource | What for | Free tier |
| --- | --- | --- |
| EC2 `t3.micro`, Amazon Linux 2023, 30 GB gp3 | Both services, as Docker containers | 750 hours a month |
| RDS PostgreSQL 16 `db.t4g.micro`, 20 GB | The schema radar-api owns | 750 hours, 20 GB |
| SQS queue and dead letter queue | Discovered procurements | 1 million requests a month |
| SSM Parameter Store, SecureString | The database password, the operator token, the model key | Standard parameters are free |
| CloudWatch: one log group, ten alarms, two metric filters | Logs and alerts | 5 GB of logs, 10 alarms |
| SNS topic with an email subscription | Where alarms go | 1,000 emails a month |

**Not here, on purpose:** a NAT gateway, a load balancer, EKS or Fargate (CLAUDE.md), Secrets
Manager ($0.40 a secret a month, where SSM is free), and a CloudWatch Micrometer registry (heap).

**Which free tier applies depends on when the AWS account was created.** Check the Billing
console's Free Tier page before the first apply. Outside it, the footprint costs roughly $25 to
$30 a month: the instance, the database, its storage, and the instance's public IPv4 address,
which AWS bills by the hour. The model provider is billed separately; see the enrichment section of
[configuration.md](../docs/configuration.md).

## First deployment

Nothing here has been applied by the author of this code: there were no credentials, and an apply
changes a bill. Read the plan before applying it.

1. **A bucket for the state.** State holds resource attributes and must not live on a laptop.
   Create a private, versioned S3 bucket once, by hand or with the AWS CLI.
2. **Initialise**, naming the bucket:
   ```bash
   cd infra/terraform
   terraform init -backend-config="bucket=<your-state-bucket>"
   ```
3. **Variables.** Only `alert_email` is required. Put it in a `terraform.tfvars`, which is ignored
   by git:
   ```hcl
   alert_email = "you@example.com"
   image_tag   = "<the full 40 character SHA of a commit on main>"
   # domain_name = "radar.example.org"      # optional; see "Reaching the API"
   ```
4. **Plan, read it, apply that plan:**
   ```bash
   terraform plan -out=tfplan
   terraform show tfplan
   terraform apply tfplan
   ```
5. **Confirm the alarm subscription** from the email AWS sends, or no alarm reaches anyone.
6. **Enrichment, optionally, against Groq.** Put the Groq key by hand, then set `enrichment_enabled = true` and
   apply again:
   ```bash
   aws ssm put-parameter --region us-east-1 --type SecureString \
     --name /radar-pncp/groq-api-key --value "<key>"
   ```

The instance installs Docker on first boot, pulls the two images from GHCR, and starts them under
systemd. radar-api migrates the schema; radar-ingestion waits for it to be healthy.

## Reaching the API

- **Without a domain** (the default) no port is open at all. Reach the API through Session
  Manager, which needs the AWS CLI's session plugin:
  ```bash
  aws ssm start-session --region us-east-1 --target <instance_id> \
    --document-name AWS-StartPortForwardingSession \
    --parameters '{"portNumber":["8080"],"localPortNumber":["8080"]}'
  ```
  then `http://localhost:8080`.
- **With `domain_name`**, point its DNS A record at the `public_ip` output before applying. Caddy
  then obtains a Let's Encrypt certificate and serves the API on 443. An API key never crosses the
  internet in clear text either way. The certificate lives on the instance and a deploy replaces
  the instance, so each deploy requests a new one: Let's Encrypt allows five duplicates a week.

The operator token for `/api/v1/admin/` is in SSM:

```bash
aws ssm get-parameter --region us-east-1 --with-decryption \
  --name /radar-pncp/admin-token --query Parameter.Value --output text
```

## Upgrading

CI publishes both images, tagged with the commit, on every push to `main`. To deploy a commit, set
`image_tag` to its SHA and apply: the user data changes, so the instance is replaced and boots the
new images. The database and the queues are untouched. To roll back, apply the previous SHA.

A replacement takes a few minutes of downtime. That is the price of one instance; discovery and
enrichment are hourly or daily, the queue keeps messages for four days, and the API serves a
handful of companies.

## What the instance protects, and what it does not

- Each service gets only its own secrets: radar-api the database password and the operator token,
  radar-ingestion the database password and, with enrichment on, the model key.
- radar-api and Caddy cannot reach the instance metadata service, so an SSRF in the API cannot
  hand out the role's credentials. radar-ingestion can: it reaches SQS with them.
- The database connection verifies RDS's certificate (`sslmode=verify-full`).
- The Compose binary is verified against its published SHA-256, Caddy is pinned by digest, and the
  two services by commit SHA.
- **Open:** both services connect as the database's master user. radar-ingestion needs only data
  access, and a role limited to that would narrow what a compromise of it could do; creating one
  needs a password the migrations must not hold, so it is a manual step not yet written down.
- **Open:** egress is unrestricted; narrowing it would need VPC endpoints, which cost money.

## Rotating secrets

Raise `secrets_version` by one and apply: a new database password and a new operator token are
generated, sent to RDS and SSM, and never written to state. Restart the services on the instance
so they read them:

```bash
aws ssm send-command --region us-east-1 --instance-ids <instance_id> \
  --document-name AWS-RunShellScript --parameters 'commands=["systemctl restart radar"]'
```
