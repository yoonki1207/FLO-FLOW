# The two buckets, and the queue S3 reports uploads to the ingest bucket through.

# The buckets are not Terraform's. deploy/up.sh makes them when they are missing, and deploy/down.sh
# leaves them, so the uploaded batches and the stored originals outlive the cluster and a test can
# start again without uploading everything again. Terraform only knows their names.
#
# The names are fixed, not random, so every run of up.sh finds the same buckets, from any folder:
# Terraform's record is only in the folder up.sh ran in, and the buckets must not depend on it.
# Bucket names are shared by every AWS account in the world; the account number keeps these apart.
locals {
  # Originals and HLS renditions: storage.s3.bucket in the apps' settings.
  media_bucket = "${var.name}-media-${data.aws_caller_identity.current.account_id}"
  # Where distributors upload their batches: ingest.bucket in the api's settings. The api sets its
  # expiry rule and its event settings itself at every start (S3Config), so they are not here.
  ingest_bucket = "${var.name}-ingest-${data.aws_caller_identity.current.account_id}"

  media_bucket_arn  = "arn:aws:s3:::${local.media_bucket}"
  ingest_bucket_arn = "arn:aws:s3:::${local.ingest_bucket}"
}

# S3 cannot send events to RabbitMQ, which is where MinIO sends them locally. It sends them here,
# and the api's IngestBucketEventSqsListener receives them.
#
# down.sh deletes this queue but not the bucket, so until up.sh makes the queue again, S3 has
# nowhere to send the bucket's events and drops them. Uploading a batch's signal file again after
# up.sh brings it back.
resource "aws_sqs_queue" "ingest_events" {
  name = "${var.name}-ingest-bucket-events"
  # How long a received message stays hidden from other receivers. Handling one takes well under a second.
  visibility_timeout_seconds = 60
  # A message that failed 5 times moves to the queue below, as a RabbitMQ message does after its retries.
  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.ingest_events_dlq.arn
    maxReceiveCount     = 5
  })
}

resource "aws_sqs_queue" "ingest_events_dlq" {
  name = "${var.name}-ingest-bucket-events-dlq"
  # 14 days, the most SQS keeps a message.
  message_retention_seconds = 1209600
}

# Lets S3 send to the queue, and only for the ingest bucket of this account. S3 checks this when the
# api sets the bucket's event settings, so the api does not start without it.
resource "aws_sqs_queue_policy" "ingest_events" {
  queue_url = aws_sqs_queue.ingest_events.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "s3.amazonaws.com" }
      Action    = "sqs:SendMessage"
      Resource  = aws_sqs_queue.ingest_events.arn
      Condition = {
        ArnEquals    = { "aws:SourceArn" = local.ingest_bucket_arn }
        StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id }
      }
    }]
  })
}

data "aws_caller_identity" "current" {}
