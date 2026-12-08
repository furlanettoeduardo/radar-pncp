terraform {
  # 1.11 for write-only arguments and ephemeral resources: the database password and the operator
  # token are generated at apply time and sent to RDS and SSM without ever being written to state.
  required_version = ">= 1.11.0, < 2.0.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.7"
    }
  }

  # Remote state in S3 with native locking. Partial on purpose: a backend block cannot read
  # variables, so the bucket is given at init time. See infra/README.md.
  #   terraform init -backend-config="bucket=<your-state-bucket>"
  backend "s3" {
    key          = "radar-pncp/terraform.tfstate"
    region       = "us-east-1"
    encrypt      = true
    use_lockfile = true
  }
}
