# Mirrored by docker/localstack/create-queues.sh and the integration tests, which create their
# queues from the same numbers. Change them together. See ADR 0012 and ADR 0013.
resource "aws_sqs_queue" "discovered_dlq" {
  name                      = "radar-procurement-discovered-dlq"
  message_retention_seconds = 1209600 # 14 days, the most SQS allows: time for a person to look
  sqs_managed_sse_enabled   = true
}

resource "aws_sqs_queue" "discovered" {
  name                       = "radar-procurement-discovered"
  visibility_timeout_seconds = 30
  message_retention_seconds  = 345600 # 4 days
  receive_wait_time_seconds  = 20     # long polling: fewer empty receives, which are billed
  sqs_managed_sse_enabled    = true

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.discovered_dlq.arn
    maxReceiveCount     = 3
  })
}

resource "aws_sqs_queue_redrive_allow_policy" "dlq" {
  queue_url = aws_sqs_queue.discovered_dlq.id

  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue"
    sourceQueueArns   = [aws_sqs_queue.discovered.arn]
  })
}
