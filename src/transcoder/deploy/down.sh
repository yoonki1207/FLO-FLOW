#!/usr/bin/env bash
# Deletes everything deploy/up.sh made on AWS, so nothing keeps costing money.
#
#   deploy/down.sh                  asks before Terraform deletes anything
#   deploy/down.sh -auto-approve    does not ask (passed on to terraform destroy)
#
# Three things exist outside Terraform's records, so they go first, in this order:
#   1. What Kubernetes made in AWS for the apps: the load balancer for the Ingress and the EBS disk
#      for RabbitMQ. Deleting the Kubernetes objects makes EKS delete those. Left behind, they
#      would keep costing money and stop Terraform from deleting the network.
#   2. The IAM users scripts/add-distributor-account-aws.sh made for distributors.
#   3. Then terraform destroy deletes the rest.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
export KUBECONFIG="$HERE/kubeconfig"
# The cluster's API accepts only the address that was allowed in up.sh. If this computer's address
# changed since, run up.sh first, or the kubectl steps below cannot reach the cluster.
ALLOWED_CIDR="$(curl -sSf https://checkip.amazonaws.com)/32"

output() {
  terraform -chdir="$HERE/terraform" output -raw "$1" 2>/dev/null
}
REGION="$(output region || echo ap-northeast-2)"

if [[ -f "$KUBECONFIG" ]] && kubectl get namespace transcoder >/dev/null 2>&1; then
  echo "== Kubernetes objects"
  # Waits until EKS has deleted the load balancer (the Ingress's finalizer).
  kubectl -n transcoder delete ingress --all --wait=true
  kubectl -n transcoder delete deployment,statefulset,service --all --wait=true
  # A StatefulSet keeps its disks when it is deleted; delete them and wait for the EBS volumes.
  kubectl -n transcoder delete pvc --all --wait=true
  kubectl wait --for=delete pv --all --timeout=5m || true
  kubectl delete nodepool apps --wait=true --ignore-not-found
fi

echo "== Distributor accounts"
for user in $(aws iam list-users --path-prefix /transcoder/distributors/ --query 'Users[].UserName' --output text); do
  for key in $(aws iam list-access-keys --user-name "$user" --query 'AccessKeyMetadata[].AccessKeyId' --output text); do
    aws iam delete-access-key --user-name "$user" --access-key-id "$key"
  done
  for policy in $(aws iam list-user-policies --user-name "$user" --query 'PolicyNames[]' --output text); do
    aws iam delete-user-policy --user-name "$user" --policy-name "$policy"
  done
  aws iam delete-user --user-name "$user"
  echo "deleted $user"
done

echo "== Terraform"
terraform -chdir="$HERE/terraform" destroy -input=false -var "allowed_cidr=$ALLOWED_CIDR" "$@"

echo "== Left over"
# Anything still tagged as Terraform's (Project) or as the cluster's (EKS tags what Auto Mode makes:
# servers, disks, load balancers). Two empty lines mean nothing is left. A resource deleted in the
# last few minutes can still show up here.
for tag in Project=transcoder eks:eks-cluster-name=transcoder; do
  aws resourcegroupstaggingapi get-resources --region "$REGION" \
    --tag-filters "Key=${tag%%=*},Values=${tag#*=}" \
    --query 'ResourceTagMappingList[].ResourceARN' --output text
done
