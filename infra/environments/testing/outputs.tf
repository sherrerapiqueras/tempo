output "gcp_project_id" {
  value = module.env.gcp_project_id
}

output "gcp_region" {
  value = module.env.gcp_region
}

output "artifact_registry_repo" {
  value = module.env.artifact_registry_repo
}

output "cloud_run_service_name" {
  value = module.env.cloud_run_service_name
}

output "cloud_run_service_url" {
  value = module.env.cloud_run_service_url
}

output "cloud_run_migrate_job_name" {
  value = module.env.cloud_run_migrate_job_name
}

output "runtime_service_account_email" {
  value = module.env.runtime_service_account_email
}

output "migrator_service_account_email" {
  value = module.env.migrator_service_account_email
}

output "deploy_service_account_email" {
  value = module.env.deploy_service_account_email
}

output "infra_plan_service_account_email" {
  value = module.env.infra_plan_service_account_email
}

output "infra_apply_service_account_email" {
  value = module.env.infra_apply_service_account_email
}

output "wif_deploy_provider_name" {
  value = module.env.wif_deploy_provider_name
}

output "wif_infra_plan_provider_name" {
  value = module.env.wif_infra_plan_provider_name
}

output "wif_infra_apply_provider_name" {
  value = module.env.wif_infra_apply_provider_name
}

output "neon_project_id" {
  value = module.env.neon_project_id
}

output "neon_branch_id" {
  value = module.env.neon_branch_id
}

output "neon_direct_host" {
  value = module.env.neon_direct_host
}

output "neon_pooler_host" {
  value = module.env.neon_pooler_host
}

output "neon_migrator_user" {
  value = module.env.neon_migrator_user
}

output "neon_migrator_password" {
  value     = module.env.neon_migrator_password
  sensitive = true
}

output "eu_log_bucket_name" {
  value = module.env.eu_log_bucket_name
}

output "notification_channel_name" {
  value = module.env.notification_channel_name
}

output "uptime_check_id" {
  value = module.env.uptime_check_id
}

output "billing_budget_name" {
  value     = module.env.billing_budget_name
  sensitive = true
}
