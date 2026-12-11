# One image repository per app. deploy/up.sh builds the images and pushes them here.
locals {
  images = ["api", "worker", "transcode-worker", "frontend"]
}

resource "aws_ecr_repository" "app" {
  for_each = toset(local.images)

  name = "${var.name}/${each.key}"
  # terraform destroy deletes the images too. Without this it refuses to delete a repository that has any.
  force_delete = true
}
