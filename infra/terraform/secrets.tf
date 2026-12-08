# Generated at apply time and sent to RDS and SSM through write-only arguments. They never reach
# the state file, so a copy of the state is not a copy of the credentials. secrets_version is how
# a rotation is asked for.
ephemeral "random_password" "db" {
  length  = 40
  special = false
}

ephemeral "random_password" "admin_token" {
  length  = 48
  special = false
}

resource "aws_ssm_parameter" "db_password" {
  name             = "/radar-pncp/db-password"
  description      = "PostgreSQL password for the radar user"
  type             = "SecureString"
  value_wo         = ephemeral.random_password.db.result
  value_wo_version = var.secrets_version
}

resource "aws_ssm_parameter" "admin_token" {
  name             = "/radar-pncp/admin-token"
  description      = "The operator token for /api/v1/admin/. See docs/runbook.md."
  type             = "SecureString"
  value_wo         = ephemeral.random_password.admin_token.result
  value_wo_version = var.secrets_version
}

# The model provider key is not Terraform's to know. It is put by hand, once, with
#   aws ssm put-parameter --name /radar-pncp/anthropic-api-key --type SecureString --value ...
# and only read at boot, by name, when enrichment_enabled is true.
