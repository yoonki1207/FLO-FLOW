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
# deletes everything again.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
TRANSCODER="$HERE/.."
FRONTEND="$TRANSCODER/../frontend"
# The cluster's address and how to sign in to it. It holds no password: kubectl asks the AWS CLI
# for a short-lived token each time.
export KUBECONFIG="$HERE/kubeconfig"

# The address this computer reaches the internet from. Only it may reach the cluster's API and the
# load balancer.
ALLOWED_CIDR="$(curl -sSf https://checkip.amazonaws.com)/32"
export ALLOWED_CIDR
echo "== Terraform (allowing $ALLOWED_CIDR)"
terraform -chdir="$HERE/terraform" init -input=false >/dev/null
terraform -chdir="$HERE/terraform" apply -input=false -var "allowed_cidr=$ALLOWED_CIDR" "$@"

output() {
  terraform -chdir="$HERE/terraform" output -raw "$1"
}
REGION="$(output region)"
CLUSTER="$(output cluster_name)"
REGISTRY="$(output ecr_registry)"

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
kubectl apply -f "$HERE/k8s/rabbitmq.yaml"
envsubst '$API_IMAGE $WORKER_IMAGE $TRANSCODE_WORKER_IMAGE $FRONTEND_IMAGE' <"$HERE/k8s/apps.yaml" | kubectl apply -f -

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
