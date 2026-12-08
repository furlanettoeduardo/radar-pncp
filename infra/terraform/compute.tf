data "aws_ssm_parameter" "al2023" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

resource "aws_instance" "app" {
  ami                    = data.aws_ssm_parameter.al2023.value
  instance_type          = var.instance_type
  subnet_id              = data.aws_subnets.default.ids[0]
  vpc_security_group_ids = [aws_security_group.app.id]
  iam_instance_profile   = aws_iam_instance_profile.app.name

  # A t3 defaults to unlimited CPU credits, which bills for every burst beyond the baseline.
  # Standard throttles instead: a slow discovery run is better than a surprise on the bill.
  credit_specification {
    cpu_credits = "standard"
  }

  metadata_options {
    http_tokens                 = "required" # IMDSv2 only
    http_put_response_hop_limit = 2          # containers reach the instance role through one hop
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = 30 # the free tier's 30 GB of EBS
    encrypted   = true
  }

  user_data_replace_on_change = true
  user_data = templatefile("${path.module}/user-data.sh.tftpl", {
    image_repository         = var.image_repository
    image_tag                = var.image_tag
    db_host                  = aws_db_instance.radar.address
    queue_name               = aws_sqs_queue.discovered.name
    log_group                = aws_cloudwatch_log_group.app.name
    domain_name              = var.domain_name
    enrichment_enabled       = var.enrichment_enabled
    enrichment_calls_per_day = var.enrichment_calls_per_day
    enrichment_model         = var.enrichment_model
  })

  tags = {
    Name = "radar-pncp"
  }

  lifecycle {
    # The AMI comes from AWS's "latest" parameter. A new one is published every few weeks, and
    # replacing the instance for it is a deploy, so it happens with the next image_tag change, not
    # on whichever plan happens to notice it.
    ignore_changes = [ami]
  }
}
