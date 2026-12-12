# MySQL for the api, as RDS: AWS runs the server. Only the api connects to it.
resource "random_password" "db" {
  length = 32
  # Letters and digits only, so the password needs no escaping anywhere it is passed.
  special = false
}

resource "aws_db_subnet_group" "db" {
  name       = var.name
  subnet_ids = module.vpc.private_subnets
}

resource "aws_security_group" "db" {
  name        = "${var.name}-db"
  description = "MySQL from inside the network"
  vpc_id      = module.vpc.vpc_id

  ingress {
    description = "MySQL from the network, where the pods are"
    from_port   = 3306
    to_port     = 3306
    protocol    = "tcp"
    cidr_blocks = [module.vpc.vpc_cidr_block]
  }
}

resource "aws_db_instance" "db" {
  identifier     = var.name
  engine         = "mysql"
  engine_version = "8.4"
  instance_class = "db.t4g.micro"

  allocated_storage = 20
  storage_type      = "gp3"

  db_name  = "transcoder"
  username = "transcoder"
  password = random_password.db.result

  db_subnet_group_name   = aws_db_subnet_group.db.name
  vpc_security_group_ids = [aws_security_group.db.id]
  publicly_accessible    = false

  # Made from the snapshot deploy/down.sh took, when there is one. The S3 buckets outlive the
  # deployment (storage.tf), and the rows that point at their files must come back with them: the
  # api knows a distributor's folder only by its row, and deletes stored originals no row points to.
  # A snapshot keeps its own database name and user. AWS sets the password above after making it.
  snapshot_identifier = var.db_snapshot == "" ? null : var.db_snapshot

  # A test database: no daily backups. deploy/down.sh takes the one snapshot itself, so Terraform
  # does not take a final one.
  backup_retention_period = 0
  skip_final_snapshot     = true
  deletion_protection     = false
  apply_immediately       = true

  lifecycle {
    # A newer snapshot passed to an existing database would make Terraform replace the database
    # and lose the rows written since.
    ignore_changes = [snapshot_identifier]
  }
}
