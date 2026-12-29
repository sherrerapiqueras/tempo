locals {
  infra_apply_project_roles = toset([
    "roles/serviceusage.serviceUsageAdmin",
    "roles/serviceusage.serviceUsageConsumer",
    "roles/iam.serviceAccountAdmin",
    "roles/iam.workloadIdentityPoolAdmin",
    "roles/resourcemanager.projectIamAdmin",
    "roles/artifactregistry.admin",
    "roles/run.admin",
    "roles/iam.roleAdmin",
    "roles/logging.configWriter",
    "roles/monitoring.admin",
  ])

  infra_plan_project_roles = toset([
    "roles/viewer",
    "roles/iam.securityReviewer",
    "roles/secretmanager.viewer",
    "roles/serviceusage.serviceUsageConsumer",
  ])
}

resource "google_service_account" "runtime" {
  project      = var.gcp_project_id
  account_id   = "tempo-backend-${var.env}-runtime"
  display_name = "Tempo Backend ${title(var.env)} Runtime"

  depends_on = [google_project_service.apis["iam.googleapis.com"]]
}

resource "google_service_account" "migrator" {
  project      = var.gcp_project_id
  account_id   = "tempo-backend-${var.env}-migrator"
  display_name = "Tempo Backend ${title(var.env)} Migrator"

  depends_on = [google_project_service.apis["iam.googleapis.com"]]
}

resource "google_service_account" "github_deploy" {
  project      = var.gcp_project_id
  account_id   = "github-deploy"
  display_name = "GitHub Actions Backend Deployer (${var.env})"

  depends_on = [google_project_service.apis["iam.googleapis.com"]]
}

resource "google_service_account" "github_infra_plan" {
  project      = var.gcp_project_id
  account_id   = "github-infra-plan"
  display_name = "GitHub Actions OpenTofu Planner (${var.env})"

  depends_on = [google_project_service.apis["iam.googleapis.com"]]
}

resource "google_service_account" "github_infra_apply" {
  project      = var.gcp_project_id
  account_id   = "github-infra-apply"
  display_name = "GitHub Actions OpenTofu Applier (${var.env})"

  depends_on = [google_project_service.apis["iam.googleapis.com"]]
}

# Custom Secret Manager role allowing container + IAM management WITHOUT
# secretmanager.versions.access, so github-infra-apply can never read payloads.
resource "google_project_iam_custom_role" "infra_secret_admin" {
  project     = var.gcp_project_id
  role_id     = "tempoInfraSecretAdmin"
  title       = "Tempo Infra Secret Container Admin"
  description = "Manage Secret Manager secret containers and IAM bindings without secret payload read access."
  permissions = [
    "secretmanager.secrets.create",
    "secretmanager.secrets.delete",
    "secretmanager.secrets.get",
    "secretmanager.secrets.getIamPolicy",
    "secretmanager.secrets.list",
    "secretmanager.secrets.setIamPolicy",
    "secretmanager.secrets.update",
  ]

  depends_on = [google_project_service.apis["iam.googleapis.com"]]
}

# Runtime SA reads ONLY runtime secrets (DATABASE_URL, AUTH_JWT_SECRET, AUTH_TOKEN_PEPPER).
resource "google_secret_manager_secret_iam_member" "runtime_secret_access" {
  for_each = local.runtime_secret_ids

  project   = var.gcp_project_id
  secret_id = google_secret_manager_secret.this[each.value].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.runtime.email}"
}

# Migrator SA reads ONLY DATABASE_MIGRATION_URL.
resource "google_secret_manager_secret_iam_member" "migrator_secret_access" {
  for_each = local.migrator_secret_ids

  project   = var.gcp_project_id
  secret_id = google_secret_manager_secret.this[each.value].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.migrator.email}"
}

# github-deploy IAM: push images, deploy Cloud Run service/job, actAs runtime/migrator.
resource "google_artifact_registry_repository_iam_member" "deploy_ar_writer" {
  count = var.create_artifact_registry ? 1 : 0

  project    = var.gcp_project_id
  location   = var.gcp_region
  repository = google_artifact_registry_repository.backend[0].repository_id
  role       = "roles/artifactregistry.writer"
  member     = "serviceAccount:${google_service_account.github_deploy.email}"
}

resource "google_project_iam_member" "deploy_run_developer" {
  project = var.gcp_project_id
  role    = "roles/run.developer"
  member  = "serviceAccount:${google_service_account.github_deploy.email}"
}

resource "google_service_account_iam_member" "deploy_act_as_runtime" {
  service_account_id = google_service_account.runtime.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.github_deploy.email}"
}

resource "google_service_account_iam_member" "deploy_act_as_migrator" {
  service_account_id = google_service_account.migrator.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.github_deploy.email}"
}

# github-infra-plan IAM: strictly read-only across project and state bucket.
resource "google_project_iam_member" "infra_plan_roles" {
  for_each = local.infra_plan_project_roles

  project = var.gcp_project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.github_infra_plan.email}"
}

resource "google_storage_bucket_iam_member" "infra_plan_state_viewer" {
  bucket = var.state_bucket_name
  role   = "roles/storage.objectViewer"
  member = "serviceAccount:${google_service_account.github_infra_plan.email}"
}

# github-infra-apply IAM: scoped admin roles (never roles/owner, never secret payload access).
resource "google_project_iam_member" "infra_apply_roles" {
  for_each = local.infra_apply_project_roles

  project = var.gcp_project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.github_infra_apply.email}"
}

resource "google_project_iam_member" "infra_apply_secret_container_admin" {
  project = var.gcp_project_id
  role    = google_project_iam_custom_role.infra_secret_admin.id
  member  = "serviceAccount:${google_service_account.github_infra_apply.email}"
}

resource "google_service_account_iam_member" "infra_apply_act_as_runtime" {
  service_account_id = google_service_account.runtime.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.github_infra_apply.email}"
}

resource "google_service_account_iam_member" "infra_apply_act_as_migrator" {
  service_account_id = google_service_account.migrator.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.github_infra_apply.email}"
}

# Bucket-scoped admin strictly on the OpenTofu state bucket so CI apply can manage
# both state objects and bucket-level IAM bindings without project-wide storage.admin.
# Note: Billing Account IAM (roles/billing.viewer for github-infra-plan and
# roles/billing.costsManager for github-infra-apply) must be granted once out-of-band
# at the billing account scope (project-level IAM cannot grant billing account roles).
resource "google_storage_bucket_iam_member" "infra_apply_state_admin" {
  bucket = var.state_bucket_name
  role   = "roles/storage.admin"
  member = "serviceAccount:${google_service_account.github_infra_apply.email}"
}
