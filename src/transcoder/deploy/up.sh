#!/usr/bin/env bash
# Builds the transcoder and runs it on AWS: creates or updates the AWS resources with Terraform,
# builds the four images and pushes them to ECR, and applies the Kubernetes files to the cluster.
#
#   deploy/up.sh                  asks before Terraform changes anything
#   deploy/up.sh -auto-approve    does not ask (passed on to terraform apply)
#
# Needs terraform, the AWS CLI signed in (aws login), docker, kubectl, envsubst, and curl. Running
# it again after a change builds new images and rolls them out; Terraform changes only what changed.
#
# From the moment Terraform has created the resources, AWS charges for them by the hour. deploy/down.sh
# deletes everything again but the two S3 buckets, which keep their files for the next run, and a
# snapshot of the database, which this script makes the next database from.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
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
terraform -chdir="$HERE/terraform" init -input=false >/dev/null

# The newest snapshot deploy/down.sh took of the database, if any. A new database is made from it,
# so its rows still match the files kept in the S3 buckets; a database that exists stays as it is.
# The region and the database's name come from Terraform's settings, since on a first run nothing
# exists yet to ask.
setting() {
  terraform -chdir="$HERE/terraform" console -var "allowed_cidr=$ALLOWED_CIDR" <<<"$1" | tr -d '"'
}
DB_SNAPSHOT="$(aws rds describe-db-snapshots --region "$(setting var.region)" --snapshot-type manual \
  --query "reverse(sort_by(DBSnapshots[?DBInstanceIdentifier=='$(setting var.name)' && Status=='available'], &SnapshotCreateTime))[0].DBSnapshotIdentifier" \
  --output text)"
if [[ "$DB_SNAPSHOT" == None ]]; then
  DB_SNAPSHOT=""
fi
echo "Database snapshot: ${DB_SNAPSHOT:-none (a new database starts empty)}"
terraform -chdir="$HERE/terraform" apply -input=false -var "allowed_cidr=$ALLOWED_CIDR" \
  -var "db_snapshot=$DB_SNAPSHOT" "$@"

output() {
  terraform -chdir="$HERE/terraform" output -raw "$1"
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
