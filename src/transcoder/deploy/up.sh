#!/usr/bin/env bash
# Builds the transcoder and runs it on AWS: creates or updates the AWS resources with Terraform,
# builds the four images and pushes them to ECR, and applies the Kubernetes files to the cluster.
#
#   deploy/up.sh                  asks before Terraform changes anything
#   deploy/up.sh -auto-approve    does not ask (passed on to terraform apply)
#   deploy/up.sh --migrate-buckets    keep the two buckets from an older deployment in place
#
# Needs terraform, the AWS CLI signed in (aws login), docker, kubectl, envsubst, jq and curl. Running
# it again after a change builds new images and rolls them out; Terraform changes only what changed.
#
# From the moment Terraform has created the resources, AWS charges for them by the hour. deploy/down.sh
# deletes everything again but the two S3 buckets, which keep their files for the next run, and a
# snapshot of the database, which this script makes the next database from.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
source "$HERE/persistence.sh"
MIGRATE=""
if [[ "${1:-}" == --migrate-buckets ]]; then
  MIGRATE="$1"
  shift
fi
TRANSCODER="$HERE/.."
FRONTEND="$TRANSCODER/../frontend"
# The KEDA release installed into the cluster. 2.21 is tested with Kubernetes 1.34 to 1.36; the
# cluster runs 1.37 (terraform/eks.tf), on which it was tried on 2026-12-12.
KEDA_VERSION=2.21.1
# The cluster's address and how to sign in to it. It holds no password: kubectl asks the AWS CLI
# for a short-lived token each time.
export KUBECONFIG="$HERE/kubeconfig"

# The address this computer reaches the internet from. Only it may reach the cluster's API and the
# load balancer.
ALLOWED_CIDR="$(curl -sSf https://checkip.amazonaws.com)/32"
export ALLOWED_CIDR
echo "== Terraform (allowing $ALLOWED_CIDR)"
tf init -input=false >/dev/null

# Ask Terraform for the same variables apply will use. Pass variable flags in order and omit
# apply-only flags such as -auto-approve, which console does not accept.
settings() {
  local args=(-var "allowed_cidr=$ALLOWED_CIDR")
  while (( $# )); do
    case "$1" in
      -var|--var|-var-file|--var-file) args+=("$1" "$2"); shift ;;
      -var=*|--var=*|-var-file=*|--var-file=*) args+=("$1") ;;
    esac
    shift
  done
  tf console "${args[@]}" <<<'jsonencode([var.name, var.region, var.db_snapshot, var.bucket_suffix])' |
    jq -er 'fromjson | join("|")'
}
SETTINGS="$(settings "$@")"
IFS='|' read -r DB REGION DB_SNAPSHOT BUCKET_SUFFIX <<<"$SETTINGS"

# An empty worktree has no state file and 'state list' would fail. Once deployed, the bucket
# names in the outputs must survive both the migration and any subsequent apply.
STATE=""
HAS_OUTPUTS="$(tf output -json | jq 'length')"
if [[ -f "$HERE/terraform/terraform.tfstate" || "$HAS_OUTPUTS" != 0 ]]; then
  check_state "$MIGRATE"
fi
if [[ "$STATE" == *aws_s3_bucket.* || "$STATE" == *aws_db_instance.db* ]]; then
  read_buckets
  PREVIOUS_REGION="$(tf output -raw region)"
  if [[ "$PREVIOUS_REGION" != "$REGION" ]]; then
    echo "This deployment is in $PREVIOUS_REGION. Check the region before applying." >&2
    exit 1
  fi
elif [[ -n "$MIGRATE" ]]; then
  echo "No existing deployment to migrate. Run this in the original deployment folder." >&2
  exit 1
fi

if [[ "$STATE" == *aws_db_instance.db* && -z "$DB_SNAPSHOT" ]]; then
  # A database missing outside Terraform would be recreated empty during apply.
  aws rds describe-db-instances --region "$REGION" --db-instance-identifier "$DB" >/dev/null
  echo "Keeping database $DB"
elif [[ -z "$DB_SNAPSHOT" ]]; then
  SNAPSHOTS="$(managed_snapshots)"
  DB_SNAPSHOT="$(jq -r 'last.id // empty' <<<"$SNAPSHOTS")"
  if [[ -n "$DB_SNAPSHOT" ]]; then
    BUCKET_SUFFIX="$(jq -er 'last.suffix | select(length > 0)' <<<"$SNAPSHOTS")"
  else
    check_empty_media
    echo "Creating an empty database"
  fi
fi
if [[ -n "$DB_SNAPSHOT" ]]; then
  echo "Database snapshot: $DB_SNAPSHOT"
fi
tf apply -input=false -var "allowed_cidr=$ALLOWED_CIDR" "$@" \
  -var "db_snapshot=$DB_SNAPSHOT" -var "bucket_suffix=$BUCKET_SUFFIX"

output() {
  tf output -raw "$1"
}
REGION="$(output region)"
CLUSTER="$(output cluster_name)"
REGISTRY="$(output ecr_registry)"

echo "== Buckets"
# The buckets are not Terraform's and outlive the deployment (deploy/terraform/storage.tf), so only
# the first run makes them. They must exist before the apps start: the api checks at its start.
for bucket in "$(output media_bucket)" "$(output ingest_bucket)"; do
  if aws s3api head-bucket --bucket "$bucket" >/dev/null 2>&1; then
    echo "$bucket (kept from before)"
  else
    aws s3api create-bucket --bucket "$bucket" --region "$REGION" \
      --create-bucket-configuration "LocationConstraint=$REGION" >/dev/null
    echo "$bucket (new)"
  fi
done

echo "== kubectl"
aws eks update-kubeconfig --region "$REGION" --name "$CLUSTER" --kubeconfig "$KUBECONFIG" >/dev/null

echo "== Images"
# A new tag on every run, so Kubernetes sees a change and replaces the pods.
TAG="$(date +%Y%m%d%H%M%S)"
aws ecr get-login-password --region "$REGION" | docker login --username AWS --password-stdin "$REGISTRY" >/dev/null
(cd "$TRANSCODER" && ./gradlew -q :api:bootJar :worker:bootJar :transcode-worker:bootJar)
build_and_push() {
  local name="$1" context="$2"
  local image="$REGISTRY/$CLUSTER/$name:$TAG"
  # The nodes are arm64 (deploy/k8s/cluster.yaml), like this Mac.
  docker build -q --platform linux/arm64 -t "$image" "$context" >/dev/null
  docker push -q "$image" >/dev/null
  echo "$image"
}
API_IMAGE="$(build_and_push api "$TRANSCODER/api")"
WORKER_IMAGE="$(build_and_push worker "$TRANSCODER/worker")"
TRANSCODE_WORKER_IMAGE="$(build_and_push transcode-worker "$TRANSCODER/transcode-worker")"
FRONTEND_IMAGE="$(build_and_push frontend "$FRONTEND")"
export API_IMAGE WORKER_IMAGE TRANSCODE_WORKER_IMAGE FRONTEND_IMAGE
printf '%s\n' "$API_IMAGE" "$WORKER_IMAGE" "$TRANSCODE_WORKER_IMAGE" "$FRONTEND_IMAGE"

echo "== Kubernetes"
# Only the named variables are filled in, so no other "$" in the files is touched.
envsubst '$ALLOWED_CIDR' <"$HERE/k8s/cluster.yaml" | kubectl apply -f -
# KEDA, which sets how many transcode-workers run (k8s/autoscaling.yaml). Server-side, because its
# definitions are too large for the annotation a client-side apply keeps.
kubectl apply --server-side -f "https://github.com/kedacore/keda/releases/download/v$KEDA_VERSION/keda-$KEDA_VERSION.yaml" >/dev/null
kubectl apply -f "$HERE/k8s/rabbitmq.yaml"
envsubst '$API_IMAGE $WORKER_IMAGE $TRANSCODE_WORKER_IMAGE $FRONTEND_IMAGE' <"$HERE/k8s/apps.yaml" | kubectl apply -f -
# KEDA must be running before it is given its settings: their check (an admission webhook) and
# the metrics the HorizontalPodAutoscaler reads both come from its pods. On a first run they wait
# for the first node, like the apps.
for deployment in keda-operator keda-metrics-apiserver keda-admission; do
  kubectl -n keda rollout status "deployment/$deployment" --timeout=15m
done
kubectl apply -f "$HERE/k8s/autoscaling.yaml"

# The first run waits for EC2 servers to start, so it takes a few minutes.
kubectl -n transcoder rollout status statefulset/rabbitmq --timeout=15m
for app in api worker transcode-worker frontend; do
  kubectl -n transcoder rollout status "deployment/$app" --timeout=15m
done

echo "== Load balancer"
for attempt in $(seq 1 60); do
  ADDRESS="$(kubectl -n transcoder get ingress transcoder -o jsonpath='{.status.loadBalancer.ingress[0].hostname}')"
  [[ -n "$ADDRESS" ]] && break
  sleep 5
done
echo "Web client: http://$ADDRESS/"
echo "api:        http://$ADDRESS/api/v1/uploads"
echo "A new load balancer needs a few more minutes before its address answers."
