provider "google" {
  project               = var.gcp_project_id
  region                = var.gcp_region
  user_project_override = true
  billing_project       = var.gcp_project_id
}

# Reads NEON_API_KEY from the environment.
provider "neon" {}

module "env" {
  source = "../../modules/env"

  env                            = "testing"
  gcp_project_id                 = var.gcp_project_id
  gcp_region                     = var.gcp_region
  state_bucket_name              = var.state_bucket_name
  github_infra_environment       = "infra-testing"
  artifact_registry_repo         = var.artifact_registry_repo
  create_artifact_registry       = true
  cloud_run_min_instances        = 0
  cloud_run_max_instances        = var.cloud_run_max_instances
  cloud_run_deletion_protection  = false
  neon_org_id                    = var.neon_org_id
  neon_region_id                 = var.neon_region_id
  neon_pg_version                = 17
  neon_min_cu                    = 0.25
  neon_max_cu                    = var.neon_max_cu
  neon_suspend_timeout_seconds   = null
  neon_history_retention_seconds = 21600
  alert_email                    = var.alert_email
  billing_account_id             = var.billing_account_id
  log_retention_days             = 14
  # Testing is used on demand: disable periodic uptime probes so Cloud Run and Neon Free
  # scale to zero when idle. Production (#651) keeps enable_uptime_check = true on /health/ready.
  enable_uptime_check     = false
  billing_budget_amount   = 30
  billing_budget_currency = "EUR"
}
