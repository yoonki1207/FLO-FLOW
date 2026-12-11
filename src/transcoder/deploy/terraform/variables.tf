variable "region" {
  description = "The AWS region everything goes in."
  type        = string
  default     = "ap-northeast-2"
}

variable "name" {
  description = "The name of the cluster, and the start of every other resource's name."
  type        = string
  default     = "transcoder"
}

variable "allowed_cidr" {
  description = <<-EOT
    The addresses that may reach the cluster's API (kubectl), as a CIDR block such as
    203.0.113.7/32. deploy/up.sh passes the address this computer reaches the internet from.
  EOT
  type        = string
}
