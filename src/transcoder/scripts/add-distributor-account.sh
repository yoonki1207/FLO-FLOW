#!/usr/bin/env bash
# Gives a distributor an account on the local MinIO for uploading batches. Run it once after
# registering the distributor with the api:
#
#   scripts/add-distributor-account.sh <distributor id>
#
# The account's access key is the distributor id. Its secret key is made up here and printed on
# standard output, once; nothing else is printed there, so a script can capture it. Running this
# again for the same distributor replaces the secret key.
#
# The account may upload and read files below its own folder of the ingest bucket, {id}/, and
# list that folder. It may not delete, and it may not touch any other folder or bucket.
#
# Needs docker and openssl, and the MinIO container from compose.yaml must be running. The work is
# done by the mc client inside that container, which acts as MinIO's root account there.
set -euo pipefail

if (( $# != 1 )) || [[ ! "$1" =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ ]]; then
  echo "Usage: ${0##*/} DISTRIBUTOR_ID   (the id the api gave the distributor, in lower case)" >&2
  exit 2
fi

id="$1"
bucket="${S3_INGEST_BUCKET:-ingest}"
policy="ingest-$id"
compose_file="$(cd -- "$(dirname -- "$0")" && pwd)/../compose.yaml"
mc() {
  docker compose -f "$compose_file" exec -T minio mc "$@"
}

# What the account may do, in the format AWS uses for IAM policies and MinIO reads as well.
# ListBucket is an action on the bucket, so the condition is what limits it to one folder.
# PutObject covers a plain upload and each part of a large one; the two multipart actions let an
# upload tool resume or give up a large upload.
mc admin policy create local "$policy" /dev/stdin >&2 <<EOF
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["s3:GetBucketLocation"],
      "Resource": ["arn:aws:s3:::$bucket"]
    },
    {
      "Effect": "Allow",
      "Action": ["s3:ListBucket"],
      "Resource": ["arn:aws:s3:::$bucket"],
      "Condition": {"StringLike": {"s3:prefix": ["$id/*"]}}
    },
    {
      "Effect": "Allow",
      "Action": ["s3:PutObject", "s3:GetObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"],
      "Resource": ["arn:aws:s3:::$bucket/$id/*"]
    }
  ]
}
EOF

secret="$(openssl rand -hex 20)"
mc admin user add local "$id" "$secret" >&2
# Attaching a policy the account already has is an error, so it is attached only if it is
# missing. An account that existed before may lack it: an earlier run can have stopped right
# after creating the account.
if [[ "$(mc admin user info local "$id")" != *"$policy"* ]]; then
  mc admin policy attach local "$policy" --user "$id" >&2
fi

echo "$secret"
