locals {
  env_upper = upper(var.env)

  runtime_secret_ids = toset([
    "DATABASE_URL_${local.env_upper}",
    "AUTH_JWT_SECRET_${local.env_upper}",
    "AUTH_TOKEN_PEPPER_${local.env_upper}",
  ])

  migrator_secret_ids = toset([
    "DATABASE_MIGRATION_URL_${local.env_upper}",
  ])

  all_secret_ids = setunion(local.runtime_secret_ids, local.migrator_secret_ids)
}

# Secret containers ONLY — never manage google_secret_manager_secret_version in
# OpenTofu so secret values never enter tfstate.
resource "google_secret_manager_secret" "this" {
  for_each = local.all_secret_ids

  project   = var.gcp_project_id
  secret_id = each.value

  replication {
    user_managed {
      replicas {
        location = var.gcp_region
      }
    }
  }

  depends_on = [
    google_project_service.apis["secretmanager.googleapis.com"],
  ]
}
