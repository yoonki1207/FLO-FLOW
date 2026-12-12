#!/usr/bin/env bash
# Exercise the deployment scripts against local fixtures. Only Terraform's expression evaluator
# is real, in a directory containing just variables.tf. No AWS, cluster or deployment state needed.
set -euo pipefail
cd "$(dirname "$0")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir "$work/terraform" "$work/bin"
cp ./*.sh "$work/"
cp terraform/variables.tf "$work/terraform/"
export TRACE="$work/calls" REAL_TF="$(command -v terraform)"
cat >"$work/bin/stub" <<'STUB'
#!/usr/bin/env bash
set -eu
echo "${0##*/} $*" >>"$TRACE"
case "${0##*/} $*" in
  curl*) echo 192.0.2.1 ;;
  terraform*)
    dir=$1
    shift
    case "$1" in
      init|destroy) ;;
      console) exec "$REAL_TF" "$dir" "$@" ;;
      apply) exit 77 ;; # Stop before the image build.
      state)
        [[ $CASE != broken ]] || exit 1
        case "$CASE" in restore|fresh|untagged) exit 0 ;; esac
        echo aws_db_instance.db
        if [[ $CASE == legacy ]]; then
          echo aws_s3_bucket.media
          echo aws_s3_bucket.ingest
        fi ;;
      output)
        case "$CASE" in restore|fresh|untagged) echo '{}'; exit 0 ;; esac
        if [[ $2 == -json ]]; then
          echo '{"cluster_name":{"value":"stage"},"region":{"value":"eu-west-1"},"media_bucket":{"value":"stage-media-deadbeef"},"ingest_bucket":{"value":"stage-ingest-deadbeef"}}'
          exit 0
        fi
        case "$3" in
          region) echo eu-west-1 ;;
          cluster_name) echo stage ;;
          media_bucket) echo stage-media-deadbeef ;;
          ingest_bucket) echo stage-ingest-deadbeef ;;
          db_instance) [[ $CASE != legacy ]] && echo stage ;;
        esac ;;
      *) exit 2 ;;
    esac ;;
  'aws sts get-caller-identity'*) echo 123456789012 ;;
  'aws s3api list-buckets'*) echo '{"Buckets":[{"Name":"stage-media-123456789012"}]}' ;;
  'aws s3api list-objects-v2'*)
    if [[ $CASE == fresh ]]; then echo '{}'; else echo '{"Contents":[{"Key":"originals/track.wav"}]}'; fi ;;
  'aws rds describe-db-instances'*) [[ $CASE != missing ]] && echo stage ;;
  'aws rds describe-db-snapshots'*)
    case "$CASE" in
      fresh) echo '{"DBSnapshots":[]}'; exit 0 ;;
      untagged) echo '{"DBSnapshots":[{"DBInstanceIdentifier":"stage","DBSnapshotIdentifier":"stage-20260101000000","Status":"available"}]}'; exit 0 ;;
    esac
    if [[ $CASE == current ]]; then
      id=$(awk '/create-db-snapshot/ {print $9}' "$TRACE")
    else
      id=stage-20260102000000
    fi
    cat <<JSON
{"DBSnapshots":[
  {"DBInstanceIdentifier":"stage","Status":"available","DBSnapshotIdentifier":"$id","SnapshotCreateTime":"2026-01-02","TagList":[{"Key":"ManagedBy","Value":"flo-flow-deploy"},{"Key":"BucketSuffix","Value":"deadbeef"}]},
  {"DBInstanceIdentifier":"stage","Status":"available","DBSnapshotIdentifier":"before-upgrade","SnapshotCreateTime":"2026-02-01"},
  {"DBInstanceIdentifier":"stage","Status":"available","DBSnapshotIdentifier":"stage-20260101000000","SnapshotCreateTime":"2026-01-01","TagList":[{"Key":"ManagedBy","Value":"flo-flow-deploy"},{"Key":"BucketSuffix","Value":"deadbeef"}]},
  {"DBInstanceIdentifier":"other","Status":"available","DBSnapshotIdentifier":"other-backup","SnapshotCreateTime":"2026-02-02","TagList":[{"Key":"ManagedBy","Value":"flo-flow-deploy"}]}
]}
JSON
    ;;
  'aws iam list-users'*|'aws resourcegroupstaggingapi '*|'aws rds '*|kubectl*) ;;
  *) exit 2 ;;
esac
STUB
chmod +x "$work/bin/stub"
for tool in terraform aws curl kubectl; do ln -s stub "$work/bin/$tool"; done
export PATH="$work/bin:$PATH"

run() {
  export CASE="$1"
  local script="$2"
  shift 2
  : >"$TRACE"
  status=0
  bash "$work/$script.sh" "$@" -auto-approve >"$work/log" 2>&1 || status=$?
}
trap 'cat "$work/log" "$TRACE" >&2' ERR
for scenario in 'legacy up' 'legacy down' 'broken down'; do
  run $scenario -var=name=stage -var=region=eu-west-1
  test "$status" = 1
  test -z "$(grep -E ' apply | destroy |delete|aws iam' "$TRACE")"
  if [[ $CASE == legacy ]]; then grep -q -- '--migrate-buckets' "$work/log"; fi
done
for scenario in untagged missing; do
  run "$scenario" up -var=name=stage -var=region=eu-west-1
  test "$status" = 1
  test -z "$(grep ' apply ' "$TRACE")"
done
run fresh up -var=name=stage -var=region=eu-west-1
test "$status" = 77
grep -q ' apply .*db_snapshot= -var bucket_suffix=$' "$TRACE"
run untagged up -var=name=stage -var=region=eu-west-1 -var=db_snapshot=stage-20260101000000
test "$status" = 77
grep -q ' apply .*db_snapshot=stage-20260101000000' "$TRACE"
run legacy up --migrate-buckets -var=name=stage -var=region=eu-west-1
test "$status" = 77
grep -q ' apply .*bucket_suffix=deadbeef' "$TRACE"
run current up -var=name=stage -var=region=eu-west-1
test "$status" = 77
grep -q ' apply .*bucket_suffix=deadbeef' "$TRACE"
echo 'region = "eu-west-1"' >"$work/terraform/stage.tfvars"
run restore up -var name=stage -var-file=stage.tfvars
test "$status" = 77
grep -q 'describe-db-snapshots .*--region eu-west-1' "$TRACE"
grep -q ' apply .*db_snapshot=stage-20260102000000' "$TRACE"
grep -q ' apply .*bucket_suffix=deadbeef' "$TRACE"
run unconfirmed down
test "$status" = 1
test -z "$(grep -E ' destroy |delete-db-snapshot' "$TRACE")"
run current down
test "$status" = 0
grep -q 'create-db-snapshot .*ManagedBy,Value=flo-flow-deploy.*BucketSuffix,Value=deadbeef' "$TRACE"
grep -q 'delete-db-snapshot .*stage-20260101000000' "$TRACE"
test "$(grep -c 'delete-db-snapshot' "$TRACE")" = 1
grep -q ' destroy .*region=eu-west-1.*name=stage' "$TRACE"
echo "Deployment persistence checks passed."
