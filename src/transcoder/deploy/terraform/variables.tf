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

variable "bucket_suffix" {
  description = "The suffix of an existing pair of buckets, or the account number by default."
  type        = string
  default     = ""
}

variable "db_snapshot" {
  description = <<-EOT
    The database snapshot to make the database from, or "" for a new, empty database. deploy/up.sh
    passes the newest one deploy/down.sh took. It counts only when the database is made; a database
    that exists is never made again from another snapshot.
  EOT
  type        = string
  default     = ""
}
