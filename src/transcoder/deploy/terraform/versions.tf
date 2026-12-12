# The AWS side of the transcoder: network, EKS cluster, database, queue, image registry, and the
# AWS permissions of each app. deploy/up.sh runs it and deploy/down.sh deletes it all. The two S3
# buckets are not part of it (storage.tf says why); see "AWS(EKS)에 올리기" in
# src/transcoder/README.md.

terraform {
  required_version = ">= 1.15"

  required_providers {
    aws = {
      source = "hashicorp/aws"
      # 6.23 is the first that reads the credentials `aws login` leaves.
      version = "~> 6.75"
    }
    kubernetes = {
      source  = "hashicorp/kubernetes"
      version = "~> 3.6"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.9"
    }
  }
}

provider "aws" {
  region = var.region

  # Every resource gets this tag, so what this project made can be found in the console.
  default_tags {
    tags = {
      Project = var.name
    }
  }
}

# Talks to the cluster's API with a token from the AWS CLI, as kubectl does.
provider "kubernetes" {
  host                   = module.eks.cluster_endpoint
  cluster_ca_certificate = base64decode(module.eks.cluster_certificate_authority_data)

  exec {
    api_version = "client.authentication.k8s.io/v1beta1"
    command     = "aws"
    args        = ["eks", "get-token", "--cluster-name", module.eks.cluster_name, "--region", var.region]
  }
}
