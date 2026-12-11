# What deploy/up.sh and the scripts need to know after Terraform ran. None of it is secret.

output "region" {
  value = var.region
}

output "cluster_name" {
  value = module.eks.cluster_name
}

output "ecr_registry" {
  description = "The registry's address, for docker login."
  value       = split("/", aws_ecr_repository.app["api"].repository_url)[0]
}

output "ecr_repositories" {
  value = { for name, repository in aws_ecr_repository.app : name => repository.repository_url }
}

output "media_bucket" {
  value = aws_s3_bucket.media.bucket
}

output "ingest_bucket" {
  value = aws_s3_bucket.ingest.bucket
}

output "ingest_events_queue_url" {
  value = aws_sqs_queue.ingest_events.id
}

output "db_endpoint" {
  value = aws_db_instance.db.endpoint
}
