#!/usr/bin/env bash
# Gives a distributor an AWS account (an IAM user) for uploading batches to the ingest bucket on
# AWS. The AWS counterpart of add-distributor-account.sh, which does the same on the local MinIO.
# Run it once after registering the distributor with the api on AWS:
#
#   scripts/add-distributor-account-aws.sh <distributor id>
#
# It prints the access key id and the secret access key on standard output, on one line with a
# space between them, once; nothing else is printed there, so a script can capture them. Running
# this again for the same distributor replaces the key.
#
# The account may do what the MinIO account may: upload and read files below its own folder of
# the ingest bucket, {id}/, and list that folder. It may not delete, and it may not touch any
# other folder or bucket.
#
# Needs the AWS CLI signed in as an administrator (aws login). The bucket is S3_INGEST_BUCKET, or
# else the one deploy/terraform made. deploy/down.sh deletes these users.
set -euo pipefail

if (( $# != 1 )) || [[ ! "$1" =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ ]]; then
  echo "Usage: ${0##*/} DISTRIBUTOR_ID   (the id the api gave the distributor, in lower case)" >&2
  exit 2
fi

id="$1"
here="$(cd -- "$(dirname -- "$0")" && pwd)"
bucket="${S3_INGEST_BUCKET:-$(terraform -chdir="$here/../deploy/terraform" output -raw ingest_bucket)}"
user="distributor-$id"
# deploy/down.sh finds the users to delete by this path.
path="/transcoder/distributors/"

if ! aws iam get-user --user-name "$user" >/dev/null 2>&1; then
  aws iam create-user --user-name "$user" --path "$path" >/dev/null
fi

# The same policy as the MinIO account's, in the format both read. Putting it again replaces it.
aws iam put-user-policy --user-name "$user" --policy-name ingest --policy-document "$(cat <<EOF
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
)"

# A user may have two keys at most. Removing the old ones first makes "run it again" replace the key.
for key in $(aws iam list-access-keys --user-name "$user" --query 'AccessKeyMetadata[].AccessKeyId' --output text); do
  aws iam delete-access-key --user-name "$user" --access-key-id "$key"
done
aws iam create-access-key --user-name "$user" \
  --query 'join(`" "`, [AccessKey.AccessKeyId, AccessKey.SecretAccessKey])' --output text
