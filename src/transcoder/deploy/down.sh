#!/usr/bin/env bash
# Deletes everything deploy/up.sh made on AWS, so nothing keeps costing money by the hour, except
# the two S3 buckets and a snapshot of the database. The buckets keep the uploaded batches and the
# stored originals (deploy/terraform/storage.tf), and the next deploy/up.sh makes the database from
# the snapshot, so its rows still match those files. S3 and RDS charge for what they hold, by the
# GB-month, until it is deleted; the script prints how at the end.
#
#   deploy/down.sh                  shows what it will delete and asks once, before deleting anything
#   deploy/down.sh -auto-approve    does not ask
#
# Other arguments are passed on to terraform destroy.
#
# Run it in the folder deploy/up.sh ran in: it goes by Terraform's record of what it made
# (deploy/terraform/terraform.tfstate), which exists only there.
#
# Three things are done outside Terraform first, in this order:
#   1. What Kubernetes made in AWS for the apps: the load balancer for the Ingress and the EBS disk
#      for RabbitMQ. Deleting the Kubernetes objects makes EKS delete those. Left behind, they
#      would keep costing money and stop Terraform from deleting the network. This also stops the
#      apps, so nothing writes to the database after step 3 copies it. KEDA's settings and its
#      metrics API go here too, while its pods still run, or deleting the namespace would hang.
#   2. The IAM users scripts/add-distributor-account-aws.sh made for distributors.
#   3. A snapshot of the database. Once it is ready, older snapshots of it are deleted.
#   4. Then terraform destroy deletes the rest.
#
# Messages waiting in RabbitMQ are lost with it, so run this when no upload or transcode is in progress.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
export KUBECONFIG="$HERE/kubeconfig"
ALLOWED_CIDR="$(curl -sSf https://checkip.amazonaws.com)/32"

tf() {
  terraform -chdir="$HERE/terraform" "$@"
}

# Without Terraform's record there is no cluster to clean up and nothing for Terraform to destroy,
# yet step 2 would still delete the distributor accounts of the deployment that does exist.
# terraform output prints nothing and still succeeds when there is no record.
CLUSTER="$(tf output -raw cluster_name 2>/dev/null || true)"
if [[ -z "$CLUSTER" ]]; then
  echo "No deployment is recorded in $HERE/terraform. Run this in the folder deploy/up.sh ran in." >&2
  exit 1
fi
REGION="$(tf output -raw region)"
MEDIA_BUCKET="$(tf output -raw media_bucket)"
INGEST_BUCKET="$(tf output -raw ingest_bucket)"

# Step 1 needs the cluster while its namespace is still there. The cluster's API accepts only the
# address that was allowed in up.sh, so stop now rather than delete the rest and leave the load
# balancer and the disk behind.
APPS=false
if [[ -n "$(tf state list kubernetes_namespace_v1.transcoder)" ]]; then
  aws eks update-kubeconfig --region "$REGION" --name "$CLUSTER" --kubeconfig "$KUBECONFIG" >/dev/null
  if ! kubectl get namespace transcoder >/dev/null; then
    echo "Cannot reach the cluster $CLUSTER. If this computer's address changed since deploy/up.sh" >&2
    echo "ran, run deploy/up.sh again first; it allows the new address." >&2
    exit 1
  fi
  APPS=true
fi

# The one question. Terraform's own question would come only after steps 1 and 2, when answering
# no would leave the apps and the accounts deleted and the rest still costing money.
if [[ " $* " != *" -auto-approve "* ]]; then
  echo "This deletes the transcoder deployment in AWS account $(aws sts get-caller-identity --query Account --output text), region $REGION:"
  echo "the cluster $CLUSTER with RabbitMQ and its messages, the database, and the distributor"
  echo "accounts. None of it can be brought back, except the database: a snapshot of it stays, and"
  echo "the next deploy/up.sh makes the database from it. The S3 buckets $MEDIA_BUCKET and"
  echo "$INGEST_BUCKET stay, with their files."
  read -r -p "Type yes to delete: " answer || true
  if [[ "${answer:-}" != yes ]]; then
    echo "Nothing was deleted."
    exit 1
  fi
fi

if [[ "$APPS" == true ]]; then
  echo "== Kubernetes objects"
  # Waits until EKS has deleted the load balancer (the Ingress's finalizer).
  kubectl -n transcoder delete ingress --all --wait=true
  # KEDA's settings (up.sh) go while KEDA still runs: a ScaledObject is deleted only once KEDA has
  # removed its finalizer.
  if kubectl get crd scaledobjects.keda.sh >/dev/null 2>&1; then
    kubectl -n transcoder delete scaledobject,triggerauthentication --all --wait=true
  fi
  kubectl -n transcoder delete deployment,statefulset,service --all --wait=true
  # A StatefulSet keeps its disks when it is deleted; delete them and wait for the EBS volumes.
  kubectl -n transcoder delete pvc --all --wait=true
  kubectl wait --for=delete pv --all --timeout=5m || true
  # KEDA's metrics API stops answering when the nodes below are gone. Kubernetes asks every API
  # what a namespace holds before it deletes the namespace, so without this one terraform destroy
  # would wait on the namespace "transcoder" until it gives up.
  kubectl delete apiservice v1beta1.external.metrics.k8s.io --ignore-not-found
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

echo "== Database snapshot"
# Taken after step 1 stopped the apps. A snapshot made by hand stays when the database is deleted,
# unlike the daily backups (which are off anyway). Only the newest one is kept: deploy/up.sh uses
# only that one, and each costs by the GB-month.
SNAPSHOT=""
if [[ -n "$(tf state list aws_db_instance.db)" ]]; then
  DB="$(tf output -raw db_instance)"
  SNAPSHOT="$DB-$(date +%Y%m%d%H%M%S)"
  aws rds create-db-snapshot --region "$REGION" --db-instance-identifier "$DB" \
    --db-snapshot-identifier "$SNAPSHOT" >/dev/null
  # Takes a few minutes. If it fails, the script stops here and nothing below is deleted.
  aws rds wait db-snapshot-available --region "$REGION" --db-snapshot-identifier "$SNAPSHOT"
  echo "took $SNAPSHOT"
  for old in $(aws rds describe-db-snapshots --region "$REGION" --snapshot-type manual \
      --query "DBSnapshots[?DBInstanceIdentifier=='$DB' && DBSnapshotIdentifier!='$SNAPSHOT'].DBSnapshotIdentifier" \
      --output text); do
    aws rds delete-db-snapshot --region "$REGION" --db-snapshot-identifier "$old" >/dev/null
    echo "deleted the older snapshot $old"
  done
fi

echo "== Terraform"
# Already asked above (or told not to), so Terraform does not ask again. Other arguments go on to
# terraform destroy.
tf destroy -input=false -auto-approve -var "allowed_cidr=$ALLOWED_CIDR" "$@"

echo "== Left over"
# Anything still tagged as Terraform's (Project) or as the cluster's (EKS tags what Auto Mode makes:
# servers, disks, load balancers). Two empty lines mean nothing is left. A resource deleted in the
# last few minutes can still show up here.
for tag in Project=transcoder eks:eks-cluster-name=transcoder; do
  aws resourcegroupstaggingapi get-resources --region "$REGION" \
    --tag-filters "Key=${tag%%=*},Values=${tag#*=}" \
    --query 'ResourceTagMappingList[].ResourceARN' --output text
done

echo "== Kept"
# The buckets and the snapshot carry no Project tag, so they are not in the list above.
echo "$MEDIA_BUCKET and $INGEST_BUCKET keep their files, and the database snapshot"
echo "${SNAPSHOT:-(none taken)} its rows, for the next deploy/up.sh. They cost by the GB-month until"
echo "they are deleted, which cannot be undone:"
echo "  aws s3 rb --force s3://<bucket>                                       (a bucket and every file in it)"
echo "  aws rds delete-db-snapshot --region $REGION --db-snapshot-identifier <snapshot>"
