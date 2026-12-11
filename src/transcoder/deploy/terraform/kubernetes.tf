# What the apps in the cluster need from the AWS side: the namespace, the passwords, and the
# settings that name AWS resources. The apps themselves are in deploy/k8s and kubectl applies them.
#
# The passwords are made here and go straight into the cluster as Secrets, so no one has to type
# or copy them. They are also kept in terraform.tfstate, which is why that file stays out of git.
#
# depends_on: these are made after, and deleted before, everything in the cluster module. That
# includes the access entry that lets Terraform into the cluster.

resource "kubernetes_namespace_v1" "transcoder" {
  metadata {
    name = local.namespace
  }
  depends_on = [module.eks]
}

resource "random_password" "rabbitmq" {
  length  = 32
  special = false
}

resource "kubernetes_secret_v1" "db" {
  metadata {
    name      = "db"
    namespace = kubernetes_namespace_v1.transcoder.metadata[0].name
  }
  data = {
    username = aws_db_instance.db.username
    password = random_password.db.result
  }
  depends_on = [module.eks]
}

resource "kubernetes_secret_v1" "rabbitmq" {
  metadata {
    name      = "rabbitmq"
    namespace = kubernetes_namespace_v1.transcoder.metadata[0].name
  }
  data = {
    username = "transcoder"
    password = random_password.rabbitmq.result
  }
  depends_on = [module.eks]
}

# The environment variables the apps' application.yaml reads. Each app gets all of them and uses
# the ones it knows.
resource "kubernetes_config_map_v1" "aws" {
  metadata {
    name      = "aws"
    namespace = kubernetes_namespace_v1.transcoder.metadata[0].name
  }
  data = {
    DB_URL        = "jdbc:mysql://${aws_db_instance.db.endpoint}/${aws_db_instance.db.db_name}"
    RABBITMQ_HOST = "rabbitmq"
    S3_ENDPOINT   = "https://s3.${var.region}.amazonaws.com"
    S3_REGION     = var.region
    S3_BUCKET     = aws_s3_bucket.media.bucket
    # Empty on purpose: without a key the apps use the credentials EKS Pod Identity hands them.
    S3_ACCESS_KEY            = ""
    S3_SECRET_KEY            = ""
    S3_INGEST_BUCKET         = aws_s3_bucket.ingest.bucket
    INGEST_EVENTS_TARGET_ARN = aws_sqs_queue.ingest_events.arn
    INGEST_EVENTS_QUEUE_URL  = aws_sqs_queue.ingest_events.id
  }
  depends_on = [module.eks]
}
