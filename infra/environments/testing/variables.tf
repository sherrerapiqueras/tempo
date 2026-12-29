variable "state_passphrase" {
  description = "Passphrase used by OpenTofu PBKDF2 + AES-GCM client-side state/plan encryption."
  type        = string
  sensitive   = true

  validation {
    condition     = length(var.state_passphrase) >= 16
    error_message = "state_passphrase must be at least 16 characters long."
  }
}

variable "gcp_project_id" {
  description = "Dedicated GCP project ID for the testing environment (e.g. tempo-backend-testing)."
  type        = string
}

variable "state_bucket_name" {
  description = "EU GCS bucket name storing encrypted OpenTofu remote state for testing."
  type        = string
}

variable "gcp_region" {
  description = "EU GCP region for testing infrastructure."
  type        = string
  default     = "europe-west1"
}

variable "neon_org_id" {
  description = "Optional Neon organization ID. Leave empty to use the API key's default organization."
  type        = string
  default     = ""
}

variable "neon_region_id" {
  description = "EU Neon region ID for the testing project."
  type        = string
  default     = "aws-eu-central-1"
}

variable "artifact_registry_repo" {
  description = "Artifact Registry Docker repository ID."
  type        = string
  default     = "tempo-backend"
}

variable "cloud_run_max_instances" {
  description = "Maximum Cloud Run instances ceiling for testing."
  type        = number
  default     = 3
}

variable "neon_max_cu" {
  description = "Maximum Neon compute units cap for testing."
  type        = number
  default     = 0.5
}

variable "alert_email" {
  description = "Maintainer email address for Cloud Monitoring and billing budget alerts."
  type        = string
  sensitive   = true
}

variable "billing_account_id" {
  description = "GCP Billing Account ID owning the testing project."
  type        = string
  sensitive   = true
}
