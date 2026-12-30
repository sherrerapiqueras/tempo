output "gcp_project_id" {
  description = "GCP project ID for this environment."
  value       = var.gcp_project_id
}

output "gcp_region" {
  description = "GCP region for this environment."
  value       = var.gcp_region
}

output "artifact_registry_repo" {
  description = "Artifact Registry Docker repository ID."
  value       = var.create_artifact_registry ? google_artifact_registry_repository.backend[0].repository_id : var.artifact_registry_repo
}

output "cloud_run_service_name" {
  description = "Cloud Run v2 backend service name."
  value       = google_cloud_run_v2_service.backend.name
}

output "cloud_run_service_url" {
  description = "Cloud Run v2 backend service URL."
  value       = google_cloud_run_v2_service.backend.uri
}

output "cloud_run_migrate_job_name" {
  description = "Cloud Run v2 pre-deploy Flyway migration job name."
  value       = google_cloud_run_v2_job.migrate.name
}

output "runtime_service_account_email" {
  description = "Email of the Cloud Run runtime service account."
  value       = google_service_account.runtime.email
}

output "migrator_service_account_email" {
  description = "Email of the Cloud Run migration job service account."
  value       = google_service_account.migrator.email
}

output "deploy_service_account_email" {
  description = "Email of the GitHub Actions backend deploy service account."
  value       = google_service_account.github_deploy.email
}

output "infra_plan_service_account_email" {
  description = "Email of the read-only GitHub Actions OpenTofu planner service account."
  value       = google_service_account.github_infra_plan.email
}

output "infra_apply_service_account_email" {
  description = "Email of the protected GitHub Actions OpenTofu applier service account."
  value       = google_service_account.github_infra_apply.email
}

output "wif_deploy_provider_name" {
  description = "Full resource name of the github-deploy WIF provider."
  value       = google_iam_workload_identity_pool_provider.github_deploy.name
}

output "wif_infra_plan_provider_name" {
  description = "Full resource name of the github-infra-plan WIF provider."
  value       = google_iam_workload_identity_pool_provider.github_infra_plan.name
}

output "wif_infra_apply_provider_name" {
  description = "Full resource name of the github-infra-apply WIF provider."
  value       = google_iam_workload_identity_pool_provider.github_infra_apply.name
}

output "neon_project_id" {
  description = "Neon project ID."
  value       = neon_project.this.id
}

output "neon_branch_id" {
  description = "Neon default branch ID."
  value       = neon_project.this.default_branch_id
}

output "neon_direct_host" {
  description = "Direct (unpooled) Neon Postgres host for Flyway migrations."
  value       = neon_project.this.database_host
}

output "neon_pooler_host" {
  description = "PgBouncer pooled Neon Postgres host for runtime connections."
  value       = neon_project.this.database_host_pooler
}

output "neon_migrator_user" {
  description = "Neon-managed migrator/owner role name."
  value       = neon_project.this.database_user
}

output "neon_migrator_password" {
  description = "Password for the Neon-managed tempo_migrator owner role (bootstrap Secret Manager only)."
  value       = neon_project.this.database_password
  sensitive   = true
}

output "eu_log_bucket_name" {
  description = "Full resource name of the EU regional Cloud Logging bucket."
  value       = google_logging_project_bucket_config.eu_logs.id
}

output "notification_channel_name" {
  description = "Resource name of the maintainer email Cloud Monitoring notification channel."
  value       = google_monitoring_notification_channel.maintainer_email.name
}

output "uptime_check_id" {
  description = "ID of the Cloud Monitoring HTTP uptime check (null when enable_uptime_check is false)."
  value       = var.enable_uptime_check ? google_monitoring_uptime_check_config.backend_health[0].uptime_check_id : null
}

output "billing_budget_name" {
  description = "Resource name of the monthly GCP billing budget (embeds billing account ID)."
  value       = google_billing_budget.monthly.name
  sensitive   = true
}
