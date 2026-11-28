# ═══════════════════════════════════════════════════════════════════════════════
# Terraform IaC — ChargeSphere EV Charging Platform
# Provisions EC2 instance, Security Group, and Key Pair on AWS
# ═══════════════════════════════════════════════════════════════════════════════
#
# Usage:
#   cd terraform/
#   terraform init
#   terraform plan
#   terraform apply
#
# Outputs the public IP and SSH command after apply.
# ═══════════════════════════════════════════════════════════════════════════════

terraform {
  required_version = ">= 1.5.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.0"
    }
  }
}

# ─── Provider ─────────────────────────────────────────────────────────────────
provider "aws" {
  region = var.aws_region
}

# ─── Variables ────────────────────────────────────────────────────────────────
variable "aws_region" {
  description = "AWS region for all resources"
  type        = string
  default     = "us-east-1"
}

variable "instance_type" {
  description = "EC2 instance type (t3.large recommended for 8 Docker containers)"
  type        = string
  default     = "t3.large"
}

variable "key_pair_name" {
  description = "Name of the existing AWS key pair for SSH access"
  type        = string
  default     = "charge-sphere-key"
}

variable "ami_id" {
  description = "Ubuntu 22.04 LTS AMI ID (default: us-east-1 Ubuntu 22.04)"
  type        = string
  default     = "ami-0c7217cdde317cfec" # Ubuntu 22.04 LTS us-east-1
}

variable "docker_hub_username" {
  description = "Docker Hub username for pulling pre-built images"
  type        = string
  default     = "sriharsha8076"
}

variable "db_password" {
  description = "PostgreSQL database password"
  type        = string
  sensitive   = true
  default     = "123456"
}

variable "jwt_secret" {
  description = "JWT signing secret shared across all microservices"
  type        = string
  sensitive   = true
  default     = "ev_charging_soa_secret_key_super_secure_32_bytes_long_12345"
}

variable "smtp_email" {
  description = "Gmail address for SMTP OTP emails"
  type        = string
  default     = "sriharsha8076@gmail.com"
}

variable "smtp_app_password" {
  description = "Gmail App Password (16-char) for SMTP authentication"
  type        = string
  sensitive   = true
  default     = ""
}

# ─── Security Group ───────────────────────────────────────────────────────────
resource "aws_security_group" "charge_sphere_sg" {
  name        = "charge-sphere-sg"
  description = "Security group for ChargeSphere EV Charging Platform"

  # SSH Access
  ingress {
    description = "SSH access"
    from_port   = 22
    to_port     = 22
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  # HTTP (Frontend via Nginx)
  ingress {
    description = "HTTP - Frontend UI"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  # API Gateway
  ingress {
    description = "API Gateway"
    from_port   = 8080
    to_port     = 8080
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  # Eureka Service Registry (admin monitoring)
  ingress {
    description = "Eureka Dashboard"
    from_port   = 8761
    to_port     = 8761
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  # Allow all outbound traffic
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = {
    Name    = "charge-sphere-sg"
    Project = "ChargeSphere"
    Course  = "SOA-EV-Charging"
  }
}

# ─── EC2 Instance ─────────────────────────────────────────────────────────────
resource "aws_instance" "charge_sphere" {
  ami                    = var.ami_id
  instance_type          = var.instance_type
  key_name               = var.key_pair_name
  vpc_security_group_ids = [aws_security_group.charge_sphere_sg.id]

  # 30 GB root volume for Docker images and containers
  root_block_device {
    volume_size           = 30
    volume_type           = "gp3"
    delete_on_termination = true
  }

  # Cloud-init user data: install Docker, Docker Compose, clone repo, and start
  user_data = <<-USERDATA
    #!/bin/bash
    set -euo pipefail

    # ── Install Docker ─────────────────────────────────────────────────────
    apt-get update -y
    apt-get install -y ca-certificates curl gnupg lsb-release git
    install -m 0755 -d /etc/apt/keyrings
    curl -fsSL https://download.docker.com/linux/ubuntu/gpg | \
      gpg --dearmor -o /etc/apt/keyrings/docker.gpg
    echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] \
      https://download.docker.com/linux/ubuntu $(lsb_release -cs) stable" | \
      tee /etc/apt/sources.list.d/docker.list > /dev/null
    apt-get update -y
    apt-get install -y docker-ce docker-ce-cli containerd.io docker-compose-plugin
    usermod -aG docker ubuntu
    systemctl enable docker
    systemctl start docker

    # ── Clone repository ───────────────────────────────────────────────────
    cd /home/ubuntu
    git clone https://github.com/sriharsha8076/Charge-Sphere-.git charge-sphere
    chown -R ubuntu:ubuntu charge-sphere
    cd charge-sphere

    # ── Create .env file ───────────────────────────────────────────────────
    cat > .env <<EOF
    DOCKER_HUB_USERNAME=${var.docker_hub_username}
    DB_PASSWORD=${var.db_password}
    JWT_SECRET=${var.jwt_secret}
    SPRING_MAIL_USERNAME=${var.smtp_email}
    SPRING_MAIL_PASSWORD=${var.smtp_app_password}
    EOF
    chown ubuntu:ubuntu .env

    # ── Start all containers ───────────────────────────────────────────────
    docker compose -f docker-compose.prod.yml up -d
  USERDATA

  tags = {
    Name    = "charge-sphere-server"
    Project = "ChargeSphere"
    Course  = "SOA-EV-Charging"
  }
}

# ─── Outputs ──────────────────────────────────────────────────────────────────
output "instance_id" {
  description = "EC2 instance ID"
  value       = aws_instance.charge_sphere.id
}

output "public_ip" {
  description = "Public IP address of the ChargeSphere server"
  value       = aws_instance.charge_sphere.public_ip
}

output "frontend_url" {
  description = "ChargeSphere Frontend URL"
  value       = "http://${aws_instance.charge_sphere.public_ip}"
}

output "api_gateway_url" {
  description = "API Gateway URL"
  value       = "http://${aws_instance.charge_sphere.public_ip}:8080"
}

output "eureka_url" {
  description = "Eureka Service Registry Dashboard"
  value       = "http://${aws_instance.charge_sphere.public_ip}:8761"
}

output "ssh_command" {
  description = "SSH command to connect to the instance"
  value       = "ssh -i charge-sphere-key.pem ubuntu@${aws_instance.charge_sphere.public_ip}"
}
