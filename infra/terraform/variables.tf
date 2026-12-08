variable "alert_email" {
  type        = string
  description = "Where alarms are sent. AWS emails a confirmation link that must be clicked once."

  validation {
    condition     = can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.alert_email))
    error_message = "alert_email must be an email address."
  }
}

variable "image_tag" {
  type        = string
  description = <<-EOT
    The commit whose images to run: CI tags both images with the full SHA of the commit it built.
    A SHA rather than a branch, so that what runs is reproducible and a deploy is a reviewed change.
  EOT

  validation {
    condition     = can(regex("^[0-9a-f]{40}$", var.image_tag))
    error_message = "image_tag must be a full 40 character commit SHA."
  }
}

variable "image_repository" {
  type        = string
  description = "GHCR namespace the CI workflow pushes the two images to."
  default     = "ghcr.io/furlanettoeduardo/radar-pncp"
}

variable "domain_name" {
  type        = string
  description = <<-EOT
    DNS name pointed at the instance's public IP. When set, Caddy terminates TLS for it with a
    Let's Encrypt certificate and ports 80 and 443 open. When empty, no port is open at all and
    the API is reached through an SSM port forward: an API key must never cross the internet in
    clear text.
  EOT
  default     = ""

  validation {
    condition     = var.domain_name == "" || can(regex("^([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]{2,}$", var.domain_name))
    error_message = "domain_name must be a lower case DNS name, or empty."
  }
}

variable "instance_type" {
  type        = string
  description = "The application instance. The whole design is sized for 1 GiB."
  default     = "t3.micro"

  validation {
    condition     = contains(["t3.micro", "t2.micro"], var.instance_type)
    error_message = "instance_type must be a free tier micro instance: t3.micro or t2.micro."
  }
}

variable "db_instance_class" {
  type        = string
  description = "The RDS instance class."
  default     = "db.t4g.micro"

  validation {
    condition     = contains(["db.t4g.micro", "db.t3.micro"], var.db_instance_class)
    error_message = "db_instance_class must be a free tier micro class."
  }
}

variable "secrets_version" {
  type        = number
  description = <<-EOT
    Raise by one to rotate the database password and the operator token. They are write-only:
    generated at apply time, sent to RDS and SSM, and never stored in state, so Terraform cannot
    see whether they changed and needs this number to know when to send new ones.
  EOT
  default     = 1
}

variable "enrichment_enabled" {
  type        = bool
  description = "Turn LLM enrichment on, against Groq. Needs the /radar-pncp/groq-api-key parameter set by hand first."
  default     = false
}

variable "enrichment_calls_per_day" {
  type        = number
  description = "The rolling 24 hour ceiling on model calls. See docs/configuration.md."
  default     = 200

  validation {
    condition     = var.enrichment_calls_per_day >= 0 && var.enrichment_calls_per_day <= 5000
    error_message = "enrichment_calls_per_day must be between 0 and 5000."
  }
}

variable "enrichment_model" {
  type        = string
  description = "The Groq model enrichment asks. See ADR 0020."
  default     = "openai/gpt-oss-20b"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9._/-]*$", var.enrichment_model))
    error_message = "enrichment_model must be a model id: lower case letters, digits, dots, slashes and hyphens."
  }
}
