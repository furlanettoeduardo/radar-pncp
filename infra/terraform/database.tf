resource "aws_db_subnet_group" "default" {
  name       = "radar-pncp"
  subnet_ids = data.aws_subnets.default.ids
}

resource "aws_db_instance" "radar" {
  identifier     = "radar-pncp"
  engine         = "postgres"
  engine_version = "16"
  instance_class = var.db_instance_class

  # The free tier's 20 GB of general purpose storage. The data is a few thousand rows a month.
  allocated_storage     = 20
  max_allocated_storage = 20
  storage_type          = "gp2"
  storage_encrypted     = true

  db_name                      = "radar"
  username                     = "radar"
  password_wo                  = ephemeral.random_password.db.result
  password_wo_version          = var.secrets_version
  db_subnet_group_name         = aws_db_subnet_group.default.name
  vpc_security_group_ids       = [aws_security_group.db.id]
  publicly_accessible          = false
  multi_az                     = false
  auto_minor_version_upgrade   = true
  backup_retention_period      = 7
  copy_tags_to_snapshot        = true
  deletion_protection          = true
  skip_final_snapshot          = false
  final_snapshot_identifier    = "radar-pncp-final"
  performance_insights_enabled = false

  lifecycle {
    prevent_destroy = true
  }
}
