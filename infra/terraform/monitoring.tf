# Ten alarms, the free tier's ten. Each one is something a person must act on; the runbook
# says what to do for each.
resource "aws_sns_topic" "alerts" {
  name = "radar-pncp-alerts"
}

resource "aws_sns_topic_subscription" "email" {
  topic_arn = aws_sns_topic.alerts.arn
  protocol  = "email"
  endpoint  = var.alert_email
}

# At least as long as the dead letter queue keeps a message (14 days), so the log line that explains
# a dead-lettered message still exists when someone gets to it. See docs/runbook.md.
resource "aws_cloudwatch_log_group" "app" {
  name              = "/radar-pncp"
  retention_in_days = 14
}

locals {
  alarm_actions = [aws_sns_topic.alerts.arn]
}

resource "aws_cloudwatch_metric_alarm" "dead_letters" {
  alarm_name          = "radar-pncp-dead-letters"
  alarm_description   = "A message failed three receives. Read why in the logs, then redrive. Runbook: Redrive."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = aws_sqs_queue.discovered_dlq.name }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

resource "aws_cloudwatch_metric_alarm" "queue_not_draining" {
  alarm_name          = "radar-pncp-queue-not-draining"
  alarm_description   = "A notice has waited over an hour: the consumer is down or failing."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateAgeOfOldestMessage"
  dimensions          = { QueueName = aws_sqs_queue.discovered.name }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 3
  threshold           = 3600
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

# A publication date that left the lookback window uncovered. The only alarm that means data was
# lost; recoverable only by backfill. A metric filter on the log line rather than an exported
# Micrometer metric: a CloudWatch registry would cost heap this design does not have.
resource "aws_cloudwatch_log_metric_filter" "coverage_gap" {
  name           = "radar-pncp-coverage-gap"
  log_group_name = aws_cloudwatch_log_group.app.name
  pattern        = "\"discovery coverage gap\""

  metric_transformation {
    name          = "CoverageGaps"
    namespace     = "RadarPncp"
    value         = "1"
    default_value = "0"
  }
}

resource "aws_cloudwatch_metric_alarm" "coverage_gap" {
  alarm_name          = "radar-pncp-coverage-gap"
  alarm_description   = "A publication date was never collected. Backfill it. Runbook: Backfill."
  namespace           = "RadarPncp"
  metric_name         = aws_cloudwatch_log_metric_filter.coverage_gap.metric_transformation[0].name
  statistic           = "Sum"
  period              = 3600
  evaluation_periods  = 1
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

resource "aws_cloudwatch_metric_alarm" "instance_recover" {
  alarm_name          = "radar-pncp-instance-recover"
  alarm_description   = "The host failed its system check; EC2 moves the instance to healthy hardware."
  namespace           = "AWS/EC2"
  metric_name         = "StatusCheckFailed_System"
  dimensions          = { InstanceId = aws_instance.app.id }
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 2
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  alarm_actions       = concat(local.alarm_actions, ["arn:aws:automate:us-east-1:ec2:recover"])
}

resource "aws_cloudwatch_metric_alarm" "instance_unhealthy" {
  alarm_name          = "radar-pncp-instance-unhealthy"
  alarm_description   = "The instance itself failed its status check; it is rebooted."
  namespace           = "AWS/EC2"
  metric_name         = "StatusCheckFailed_Instance"
  dimensions          = { InstanceId = aws_instance.app.id }
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 3
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  alarm_actions       = concat(local.alarm_actions, ["arn:aws:automate:us-east-1:ec2:reboot"])
}

resource "aws_cloudwatch_metric_alarm" "cpu_credits" {
  alarm_name          = "radar-pncp-cpu-credits-low"
  alarm_description   = "CPU credits nearly spent: with standard credits the instance is about to be throttled."
  namespace           = "AWS/EC2"
  metric_name         = "CPUCreditBalance"
  dimensions          = { InstanceId = aws_instance.app.id }
  statistic           = "Minimum"
  period              = 300
  evaluation_periods  = 3
  threshold           = 20
  comparison_operator = "LessThanThreshold"
  alarm_actions       = local.alarm_actions
}

resource "aws_cloudwatch_metric_alarm" "db_storage" {
  alarm_name          = "radar-pncp-db-storage-low"
  alarm_description   = "Under 2 GiB of database storage left of 20."
  namespace           = "AWS/RDS"
  metric_name         = "FreeStorageSpace"
  dimensions          = { DBInstanceIdentifier = aws_db_instance.radar.identifier }
  statistic           = "Minimum"
  period              = 900
  evaluation_periods  = 1
  threshold           = 2147483648
  comparison_operator = "LessThanThreshold"
  alarm_actions       = local.alarm_actions
}

resource "aws_cloudwatch_metric_alarm" "db_memory" {
  alarm_name          = "radar-pncp-db-memory-low"
  alarm_description   = "The database instance is under 64 MiB of freeable memory."
  namespace           = "AWS/RDS"
  metric_name         = "FreeableMemory"
  dimensions          = { DBInstanceIdentifier = aws_db_instance.radar.identifier }
  statistic           = "Minimum"
  period              = 300
  evaluation_periods  = 3
  threshold           = 67108864
  comparison_operator = "LessThanThreshold"
  alarm_actions       = local.alarm_actions
}

resource "aws_cloudwatch_metric_alarm" "db_connections" {
  alarm_name          = "radar-pncp-db-connections-high"
  alarm_description   = "More connections than the two pools of five can explain: something else is connecting."
  namespace           = "AWS/RDS"
  metric_name         = "DatabaseConnections"
  dimensions          = { DBInstanceIdentifier = aws_db_instance.radar.identifier }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 2
  threshold           = 20
  comparison_operator = "GreaterThanThreshold"
  alarm_actions       = local.alarm_actions
}

# Notices the mapper could not read. A few are PNCP publishing something malformed; many in an hour
# is a change in PNCP's payload or a bug in the mapper, and every one of them is a notice no profile
# will ever see.
resource "aws_cloudwatch_log_metric_filter" "rejected_notices" {
  name           = "radar-pncp-rejected-notices"
  log_group_name = aws_cloudwatch_log_group.app.name
  pattern        = "\"PNCP notice rejected\""

  metric_transformation {
    name          = "RejectedNotices"
    namespace     = "RadarPncp"
    value         = "1"
    default_value = "0"
  }
}

resource "aws_cloudwatch_metric_alarm" "rejected_notices" {
  alarm_name          = "radar-pncp-rejected-notices"
  alarm_description   = "Over 10 notices rejected in an hour: PNCP changed its payload or the mapper broke."
  namespace           = "RadarPncp"
  metric_name         = aws_cloudwatch_log_metric_filter.rejected_notices.metric_transformation[0].name
  statistic           = "Sum"
  period              = 3600
  evaluation_periods  = 1
  threshold           = 10
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}
