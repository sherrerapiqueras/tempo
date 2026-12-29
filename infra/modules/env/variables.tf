variable "env" {
  description = "Environment name (testing or prod)."
  type        = string

  validation {
    condition     = contains(["testing", "prod"], var.env)
    error_message = "env must be either \"testing\" or \"prod\"."
  }
}

variable "gcp_project_id" {
  description = "Dedicated GCP project ID for this environment."
  type        = string

  validation {
    condition     = length(trimspace(var.gcp_project_id)) > 0
    error_message = "gcp_project_id must be non-empty."
  }
}

variable "gcp_region" {
  description = "EU GCP region for Cloud Run, Artifact Registry, and Secret Manager replication."
  type        = string
  default     = "europe-west1"

  validation {
    condition     = startswith(var.gcp_region, "europe-")
    error_message = "gcp_region must be an EU region (europe-*) to satisfy Tempo data residency constraints."
  }
}

variable "state_bucket_name" {
  description = "Name of the EU GCS bucket storing encrypted OpenTofu remote state for this environment."
  type        = string

  validation {
    condition     = length(trimspace(var.state_bucket_name)) > 0
    error_message = "state_bucket_name must be non-empty."
  }
}

variable "github_repo" {
  description = "GitHub repository allowed to authenticate via Workload Identity Federation (owner/name)."
  type        = string
  default     = "sherrerapiqueras/tempo"
}

variable "github_infra_environment" {
  description = "Protected GitHub Environment required by the github-infra-apply WIF provider."
  type        = string

  validation {
    condition     = length(trimspace(var.github_infra_environment)) > 0
    error_message = "github_infra_environment must be non-empty."
  }
}

variable "artifact_registry_repo" {
  description = "Artifact Registry Docker repository ID."
  type        = string
  default     = "tempo-backend"
}

variable "create_artifact_registry" {
  description = "Whether to create the Artifact Registry repository in this project."
  type        = bool
  default     = true
}

variable "cloud_run_min_instances" {
  description = "Minimum Cloud Run instances (0 for scale-to-zero)."
  type        = number
  default     = 0
}

variable "cloud_run_max_instances" {
  description = "Maximum Cloud Run instances ceiling for cost protection."
  type        = number
  default     = 3
}

variable "cloud_run_cpu" {
  description = "CPU limit for the Cloud Run service and migration job containers."
  type        = string
  default     = "1"
}

variable "cloud_run_memory" {
  description = "Memory limit for the Cloud Run service and migration job containers."
  type        = string
  default     = "512Mi"
}

variable "cloud_run_concurrency" {
  description = "Maximum concurrent requests per Cloud Run instance."
  type        = number
  default     = 80
}

variable "cloud_run_timeout_seconds" {
  description = "Request timeout in seconds for the Cloud Run service."
  type        = number
  default     = 60
}

variable "cloud_run_deletion_protection" {
  description = "Whether Cloud Run service/job deletion protection is enabled."
  type        = bool
  default     = false
}

variable "neon_org_id" {
  description = "Optional Neon organization ID. Leave empty to use the API key's default organization."
  type        = string
  default     = ""
}

variable "neon_region_id" {
  description = "EU Neon deployment region ID."
  type        = string
  default     = "aws-eu-central-1"

  validation {
    condition     = can(regex("^(aws|azure)-eu-", var.neon_region_id)) || startswith(var.neon_region_id, "aws-eu-")
    error_message = "neon_region_id must be an EU region (aws-eu-* or azure-eu-*) to satisfy Tempo data residency constraints."
  }
}

variable "neon_pg_version" {
  description = "PostgreSQL major version for the Neon project."
  type        = number
  default     = 17
}

variable "neon_min_cu" {
  description = "Minimum Neon compute units for autoscaling."
  type        = number
  default     = 0.25
}

variable "neon_max_cu" {
  description = "Maximum Neon compute units cap for cost protection."
  type        = number
  default     = 0.5
}

variable "neon_suspend_timeout_seconds" {
  description = "Idle duration in seconds before Neon auto-suspends compute. Leave null on Free/Launch plans (fixed 300s/5-min auto-suspend; explicit override returns HTTP 412)."
  type        = number
  default     = null
}

variable "neon_history_retention_seconds" {
  description = "PITR backup history retention in seconds (21600 = 6h for Free/testing; 604800 = 7d for Launch/prod)."
  type        = number
  default     = 21600
}
