# The two buckets, and the queue S3 reports uploads to the ingest bucket through.

# Bucket names are shared by every AWS account in the world, so these get a random ending.
resource "random_id" "bucket_suffix" {
  byte_length = 4
}

# Originals and HLS renditions: storage.s3.bucket in the apps' settings.
resource "aws_s3_bucket" "media" {
  bucket = "${var.name}-media-${random_id.bucket_suffix.hex}"
  # terraform destroy deletes the files too. Without this it refuses to delete a bucket that has any.
  force_destroy = true
}

# Where distributors upload their batches: ingest.bucket in the api's settings. The api sets its
# expiry rule and its event settings itself at every start (S3Config), so they are not here.
resource "aws_s3_bucket" "ingest" {
  bucket        = "${var.name}-ingest-${random_id.bucket_suffix.hex}"
  force_destroy = true
}

# S3 cannot send events to RabbitMQ, which is where MinIO sends them locally. It sends them here,
# and the api's IngestBucketEventSqsListener receives them.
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
        ArnEquals    = { "aws:SourceArn" = aws_s3_bucket.ingest.arn }
        StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id }
      }
    }]
  })
}

data "aws_caller_identity" "current" {}
