# Shared by up.sh and down.sh, both of which run with set -euo pipefail.
tf() {
  terraform -chdir="$HERE/terraform" "$@"
}

# Check the resource addresses before changing anything. A failed state read must stop down.sh
# before it removes the apps or skips the only database backup.
check_state() {
  STATE="$(tf state list)"
  if [[ "$STATE" == *aws_s3_bucket.media* || "$STATE" == *aws_s3_bucket.ingest* ]]; then
    if [[ "${1:-}" != --migrate-buckets ]]; then
      echo "Terraform still manages the buckets. Run deploy/up.sh --migrate-buckets first, in this folder." >&2
      exit 1
    fi
  fi
}

# Keep the exact pair of buckets recorded for this deployment, even if they predate fixed names.
read_buckets() {
  MEDIA_BUCKET="$(tf output -raw media_bucket)"
  INGEST_BUCKET="$(tf output -raw ingest_bucket)"
  BUCKET_SUFFIX="${MEDIA_BUCKET##*-}"
  if [[ -z "$BUCKET_SUFFIX" || "$MEDIA_BUCKET" != "$DB-media-$BUCKET_SUFFIX" ||
        "$INGEST_BUCKET" != "$DB-ingest-$BUCKET_SUFFIX" ]]; then
    echo "The recorded buckets do not match deployment $DB. Check the worktree and Terraform variables." >&2
    exit 1
  fi
}

# The database may no longer exist, so filter the snapshots by DB name locally. AWS CLI JSON
# output combines every page before we select the newest backup. Leave operator backups alone.
managed_snapshots() {
  aws rds describe-db-snapshots --region "$REGION" --snapshot-type manual --output json |
    jq -ce --arg db "$DB" '
      [.DBSnapshots[] | select(.DBInstanceIdentifier == $db and .Status == "available"
        and any(.TagList[]?; .Key == "ManagedBy" and .Value == "flo-flow-deploy"))
        | {id: .DBSnapshotIdentifier, created: .SnapshotCreateTime,
           suffix: (.TagList | map(select(.Key == "BucketSuffix"))[0].Value)}]
      | sort_by(.created)'
}

# A backup from an earlier version of down.sh has no ownership tag. Never guess which manual
# backup belongs here or let the api clean up the old originals against an empty database.
check_empty_media() {
  local suffix bucket exists count
  suffix="${BUCKET_SUFFIX:-$(aws sts get-caller-identity --region "$REGION" --query Account --output text)}"
  bucket="$DB-media-$suffix"
  exists="$(aws s3api list-buckets --region "$REGION" --output json |
    jq -r --arg bucket "$bucket" 'any(.Buckets[]; .Name == $bucket)')"
  if [[ "$exists" == true ]]; then
    count="$(aws s3api list-objects-v2 --bucket "$bucket" --region "$REGION" \
      --page-size 1 --max-items 1 --output json | jq -er '(.Contents // []) | length')"
    if [[ "$count" != 0 ]]; then
      echo "No managed backup for $DB, but $bucket contains files. Choose the matching backup with -var=db_snapshot=<id>." >&2
      exit 1
    fi
  fi
}
