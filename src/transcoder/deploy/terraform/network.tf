# A network of its own, over two availability zones: EKS and RDS both want subnets in at least two.
#
# Public subnets hold the load balancer and the NAT gateway. Private subnets hold the nodes and the
# database, which the internet cannot reach. The nodes reach out (to ECR, S3, SQS) through the one
# NAT gateway. One gateway instead of one per zone keeps the cost down; if its zone fails the nodes
# lose the internet, which a test environment can live with.
data "aws_availability_zones" "available" {
  state = "available"
}

module "vpc" {
  source  = "terraform-aws-modules/vpc/aws"
  version = "~> 6.9"

  name = var.name
  cidr = "10.0.0.0/16"
  azs  = slice(data.aws_availability_zones.available.names, 0, 2)

  private_subnets = ["10.0.0.0/19", "10.0.32.0/19"]
  public_subnets  = ["10.0.128.0/24", "10.0.129.0/24"]

  enable_nat_gateway = true
  single_nat_gateway = true

  # EKS Auto Mode puts an internet-facing load balancer in the subnets with the first tag.
  public_subnet_tags = {
    "kubernetes.io/role/elb" = 1
  }
  private_subnet_tags = {
    "kubernetes.io/role/internal-elb" = 1
  }
}

# A way from the private subnets to S3 that does not pass the NAT gateway. The NAT gateway charges
# for every GB it carries ($0.059 in Seoul), and the workers move each original through it twice
# (worker and transcode-worker download it) plus the HLS files once. This endpoint costs nothing.
# It adds a route for S3's addresses in this region to the private subnets' route table, so the
# apps need no change.
resource "aws_vpc_endpoint" "s3" {
  vpc_id            = module.vpc.vpc_id
  service_name      = "com.amazonaws.${var.region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = module.vpc.private_route_table_ids
}
