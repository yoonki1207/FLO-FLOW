# The EKS cluster, in Auto Mode: AWS starts and stops the nodes (EC2 servers) as pods need them,
# and runs the load balancer and disk drivers itself. The node pool the apps run on is defined in
# deploy/k8s/cluster.yaml.
module "eks" {
  source  = "terraform-aws-modules/eks/aws"
  version = "~> 21.30"

  name               = var.name
  kubernetes_version = "1.37"

  # kubectl and Terraform on this computer reach the cluster's API over the internet, from
  # allowed_cidr only. The nodes reach it inside the network.
  endpoint_public_access       = true
  endpoint_public_access_cidrs = [var.allowed_cidr]
  # Whoever runs Terraform becomes the cluster's administrator.
  enable_cluster_creator_admin_permissions = true

  compute_config = {
    enabled = true
    # The built-in "system" pool only holds pods of EKS add-ons, and starts a node only for them.
    # It is kept because EKS makes the "default" node settings only while a built-in pool is on.
    # The apps' own pool is in deploy/k8s/cluster.yaml.
    node_pools = ["system"]
  }

  vpc_id     = module.vpc.vpc_id
  subnet_ids = module.vpc.private_subnets

  # Left out to keep a test cluster cheap: an encryption key of its own (EKS still encrypts
  # Secrets with an AWS-owned key) and control plane logs in CloudWatch.
  create_kms_key              = false
  encryption_config           = null
  enabled_log_types           = []
  create_cloudwatch_log_group = false
}
