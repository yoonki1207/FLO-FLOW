# What each app may do in AWS. Each app's pods run under a Kubernetes service account of its own,
# and EKS Pod Identity gives those pods temporary credentials of the matching IAM role. No app
# holds a long-lived key.

locals {
  namespace = "transcoder"
  media     = local.media_bucket_arn
  ingest    = local.ingest_bucket_arn

  # What each app does with storage, from its code.
  app_policies = {
    # Stores originals, deletes rejected and orphaned ones, lists them for the cleanup. Reads batch
    # files from the ingest bucket, copies their audio over, and writes each batch's Ack.json. At
    # start it sets the ingest bucket's expiry rule and event settings. Receives the bucket's events.
    api = [
      { actions = ["s3:ListBucket"], resources = [local.media, local.ingest] },
      { actions = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"], resources = ["${local.media}/*"] },
      { actions = ["s3:GetObject", "s3:PutObject"], resources = ["${local.ingest}/*"] },
      { actions = ["s3:PutLifecycleConfiguration", "s3:PutBucketNotification"], resources = [local.ingest] },
      {
        actions   = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:GetQueueAttributes"]
        resources = [aws_sqs_queue.ingest_events.arn]
      },
    ]
    # Checks originals and writes resized covers. ListBucket makes a missing file an error that says so
    # ("NoSuchKey") instead of "access denied".
    worker = [
      { actions = ["s3:ListBucket"], resources = [local.media] },
      { actions = ["s3:GetObject"], resources = ["${local.media}/originals/*", "${local.media}/covers/originals/*"] },
      { actions = ["s3:PutObject"], resources = ["${local.media}/covers/processed/*"] },
    ]
    # Reads an original and writes its HLS renditions.
    transcode-worker = [
      { actions = ["s3:ListBucket"], resources = [local.media] },
      { actions = ["s3:GetObject"], resources = ["${local.media}/originals/*"] },
      { actions = ["s3:PutObject"], resources = ["${local.media}/hls/*"] },
    ]
  }
}

# Who may take on the roles: EKS Pod Identity, on behalf of a pod.
data "aws_iam_policy_document" "pod_identity_trust" {
  statement {
    actions = ["sts:AssumeRole", "sts:TagSession"]
    principals {
      type        = "Service"
      identifiers = ["pods.eks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "app" {
  for_each = local.app_policies

  name               = "${var.name}-${each.key}"
  assume_role_policy = data.aws_iam_policy_document.pod_identity_trust.json
}

data "aws_iam_policy_document" "app" {
  for_each = local.app_policies

  dynamic "statement" {
    for_each = each.value
    content {
      actions   = statement.value.actions
      resources = statement.value.resources
    }
  }
}

resource "aws_iam_role_policy" "app" {
  for_each = local.app_policies

  name   = "storage"
  role   = aws_iam_role.app[each.key].id
  policy = data.aws_iam_policy_document.app[each.key].json
}

# Pods running under the service account named after the app get the app's role.
resource "aws_eks_pod_identity_association" "app" {
  for_each = local.app_policies

  cluster_name    = module.eks.cluster_name
  namespace       = local.namespace
  service_account = each.key
  role_arn        = aws_iam_role.app[each.key].arn
}
