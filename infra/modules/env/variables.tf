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
    condition     = can(regex("^(aws|azure)-eu-", var.neon_region_id))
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

variable "alert_email" {
  description = "Maintainer email address for Cloud Monitoring and billing budget alert notifications."
  type        = string
  sensitive   = true

  validation {
    condition     = length(trimspace(var.alert_email)) > 0 && can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.alert_email))
    error_message = "alert_email must be a valid non-empty email address."
  }
}

variable "billing_account_id" {
  description = "GCP Billing Account ID owning this environment's project."
  type        = string
  sensitive   = true

  validation {
    condition     = length(trimspace(var.billing_account_id)) > 0
    error_message = "billing_account_id must be non-empty."
  }
}

variable "log_retention_days" {
  description = "Cloud Logging rolling retention period in days (7-14 days per #279 privacy policy)."
  type        = number
  default     = 14

  validation {
    condition     = var.log_retention_days >= 7 && var.log_retention_days <= 14
    error_message = "log_retention_days must be between 7 and 14 days to satisfy #279 retention guardrails."
  }
}

variable "enable_uptime_check" {
  description = "Whether to provision the multi-region Cloud Monitoring uptime check and paired service-down alert policy (disable on on-demand environments so Cloud Run and Neon scale to zero)."
  type        = bool
  default     = true
}

variable "uptime_check_host" {
  description = "Optional hostname (without scheme) for the uptime check; defaults to the Cloud Run service hostname."
  type        = string
  default     = ""

  validation {
    condition     = var.uptime_check_host == "" || (!startswith(var.uptime_check_host, "http://") && !startswith(var.uptime_check_host, "https://") && !strcontains(var.uptime_check_host, "/") && !can(regex("\\s", var.uptime_check_host)))
    error_message = "uptime_check_host must be a bare hostname without scheme, path, or whitespace."
  }
}

variable "uptime_check_path" {
  description = "HTTP path probed by the multi-region uptime check."
  type        = string
  default     = "/health/ready"

  validation {
    condition     = startswith(var.uptime_check_path, "/")
    error_message = "uptime_check_path must start with '/'."
  }
}

variable "uptime_check_period" {
  description = "How often Cloud Monitoring runs the uptime check (60s, 300s, 600s, or 900s)."
  type        = string
  default     = "60s"

  validation {
    condition     = contains(["60s", "300s", "600s", "900s"], var.uptime_check_period)
    error_message = "uptime_check_period must be one of 60s, 300s, 600s, or 900s."
  }
}

variable "uptime_check_timeout" {
  description = "Timeout for each HTTP uptime check probe."
  type        = string
  default     = "10s"

  validation {
    condition     = can(regex("^[1-9][0-9]*s$", var.uptime_check_timeout)) && tonumber(trimsuffix(var.uptime_check_timeout, "s")) <= 60
    error_message = "uptime_check_timeout must be a duration in seconds (e.g. \"10s\") between 1s and 60s."
  }
}

variable "uptime_check_alignment_period" {
  description = "Alignment period for the service-down uptime check alert condition."
  type        = string
  default     = "60s"

  validation {
    condition     = can(regex("^[1-9][0-9]*s$", var.uptime_check_alignment_period)) && tonumber(trimsuffix(var.uptime_check_alignment_period, "s")) >= 60
    error_message = "uptime_check_alignment_period must be a duration in seconds of at least 60s (e.g. \"60s\", \"1200s\")."
  }
}

variable "uptime_check_alert_duration" {
  description = "Continuous failure duration required before firing the service-down alert."
  type        = string
  default     = "180s"

  validation {
    condition     = can(regex("^[0-9]+s$", var.uptime_check_alert_duration))
    error_message = "uptime_check_alert_duration must be a duration in seconds (e.g. \"180s\", \"1800s\")."
  }
}

variable "billing_budget_amount" {
  description = "Monthly GCP billing budget cap (integer units in billing_budget_currency)."
  type        = number
  default     = 30

  validation {
    condition     = var.billing_budget_amount > 0 && floor(var.billing_budget_amount) == var.billing_budget_amount
    error_message = "billing_budget_amount must be a positive whole number."
  }
}

variable "billing_budget_currency" {
  description = "ISO currency code matching the GCP Billing Account currency (EUR or USD)."
  type        = string
  default     = "EUR"

  validation {
    condition     = contains(["EUR", "USD"], var.billing_budget_currency)
    error_message = "billing_budget_currency must be either EUR or USD."
  }
}
