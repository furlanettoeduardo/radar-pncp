output "instance_id" {
  description = "The application instance, for SSM sessions and port forwards."
  value       = aws_instance.app.id
}

output "public_ip" {
  description = "Point domain_name's DNS record here, if one is used."
  value       = aws_instance.app.public_ip
}

output "api_url" {
  description = "Where the API answers."
  value       = var.domain_name == "" ? "http://localhost:8080 through an SSM port forward (see infra/README.md)" : "https://${var.domain_name}"
}

output "database_endpoint" {
  description = "PostgreSQL, reachable only from the instance."
  value       = aws_db_instance.radar.address
}

output "queue_url" {
  description = "The discovered-procurement queue."
  value       = aws_sqs_queue.discovered.id
}

output "dead_letter_queue_url" {
  description = "Where messages go after three failed receives."
  value       = aws_sqs_queue.discovered_dlq.id
}

output "admin_token_parameter" {
  description = "Read the operator token with: aws ssm get-parameter --with-decryption --name <this>"
  value       = aws_ssm_parameter.admin_token.name
}
