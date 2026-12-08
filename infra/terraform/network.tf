# The default VPC: its subnets are public, which is what lets the instance reach PNCP, SQS and the
# model provider without a NAT gateway, the single most expensive line a small AWS bill can have.
# Nothing is reachable from outside unless domain_name is set.
data "aws_vpc" "default" {
  default = true
}

data "aws_subnets" "default" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.default.id]
  }
}

resource "aws_security_group" "app" {
  name        = "radar-pncp-app"
  description = "radar-pncp application instance"
  vpc_id      = data.aws_vpc.default.id

  egress {
    description = "PNCP, SQS, SSM, CloudWatch, the model provider and GHCR, all over HTTPS"
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

# Only with a domain: Caddy answers the ACME challenge on 80 and serves the API on 443.
resource "aws_vpc_security_group_ingress_rule" "https" {
  for_each = var.domain_name == "" ? toset([]) : toset(["80", "443"])

  security_group_id = aws_security_group.app.id
  description       = "Caddy, port ${each.key}"
  ip_protocol       = "tcp"
  from_port         = tonumber(each.key)
  to_port           = tonumber(each.key)
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_security_group" "db" {
  name        = "radar-pncp-db"
  description = "radar-pncp PostgreSQL, from the application instance only"
  vpc_id      = data.aws_vpc.default.id
}

resource "aws_vpc_security_group_ingress_rule" "db_from_app" {
  security_group_id            = aws_security_group.db.id
  description                  = "PostgreSQL from the application instance"
  ip_protocol                  = "tcp"
  from_port                    = 5432
  to_port                      = 5432
  referenced_security_group_id = aws_security_group.app.id
}
