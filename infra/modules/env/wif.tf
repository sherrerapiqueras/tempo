resource "google_iam_workload_identity_pool" "github" {
  project                   = var.gcp_project_id
  workload_identity_pool_id = "github-pool"
  display_name              = "GitHub Actions Pool"

  depends_on = [
    google_project_service.apis["iam.googleapis.com"],
    google_project_service.apis["iamcredentials.googleapis.com"],
  ]
}

# Provider 1: Backend CD deploy (.github/workflows/deploy-backend.yml on main only).
# Deliberately omits assertion.environment mapping so tokens without an environment
# claim still map cleanly; distinct attribute.tempo_principal isolates IAM bindings.
resource "google_iam_workload_identity_pool_provider" "github_deploy" {
  project                            = var.gcp_project_id
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-deploy"
  display_name                       = "GitHub Actions Backend Deploy"

  attribute_mapping = {
    "google.subject"             = "assertion.sub"
    "attribute.actor"            = "assertion.actor"
    "attribute.repository"       = "assertion.repository"
    "attribute.ref"              = "assertion.ref"
    "attribute.job_workflow_ref" = "assertion.job_workflow_ref"
    "attribute.tempo_principal"  = "assertion.repository + ':deploy'"
  }

  attribute_condition = "assertion.repository == '${var.github_repo}' && assertion.ref == 'refs/heads/main' && assertion.job_workflow_ref == '${var.github_repo}/.github/workflows/deploy-backend.yml@refs/heads/main'"

  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

resource "google_service_account_iam_member" "wif_github_deploy" {
  service_account_id = google_service_account.github_deploy.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.tempo_principal/${var.github_repo}:deploy"
}

# Provider 2: Read-only OpenTofu PR/push planner (.github/workflows/infra.yml).
# Deliberately omits assertion.environment mapping; PR plan SA holds zero write perms.
resource "google_iam_workload_identity_pool_provider" "github_infra_plan" {
  project                            = var.gcp_project_id
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-infra-plan"
  display_name                       = "GitHub Actions OpenTofu Plan"

  attribute_mapping = {
    "google.subject"             = "assertion.sub"
    "attribute.actor"            = "assertion.actor"
    "attribute.repository"       = "assertion.repository"
    "attribute.ref"              = "assertion.ref"
    "attribute.job_workflow_ref" = "assertion.job_workflow_ref"
    "attribute.tempo_principal"  = "assertion.repository + ':infra-plan'"
  }

  attribute_condition = "assertion.repository == '${var.github_repo}' && assertion.job_workflow_ref.startsWith('${var.github_repo}/.github/workflows/infra.yml@')"

  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

resource "google_service_account_iam_member" "wif_github_infra_plan" {
  service_account_id = google_service_account.github_infra_plan.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.tempo_principal/${var.github_repo}:infra-plan"
}

# Provider 3: Protected OpenTofu applier (infra.yml on main inside infra-<env> Environment).
resource "google_iam_workload_identity_pool_provider" "github_infra_apply" {
  project                            = var.gcp_project_id
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-infra-apply"
  display_name                       = "GitHub Actions OpenTofu Apply"

  attribute_mapping = {
    "google.subject"             = "assertion.sub"
    "attribute.actor"            = "assertion.actor"
    "attribute.repository"       = "assertion.repository"
    "attribute.ref"              = "assertion.ref"
    "attribute.environment"      = "assertion.environment"
    "attribute.job_workflow_ref" = "assertion.job_workflow_ref"
    "attribute.tempo_principal"  = "assertion.repository + ':infra-apply'"
  }

  attribute_condition = "assertion.repository == '${var.github_repo}' && assertion.ref == 'refs/heads/main' && assertion.environment == '${var.github_infra_environment}' && assertion.job_workflow_ref == '${var.github_repo}/.github/workflows/infra.yml@refs/heads/main'"

  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

resource "google_service_account_iam_member" "wif_github_infra_apply" {
  service_account_id = google_service_account.github_infra_apply.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.tempo_principal/${var.github_repo}:infra-apply"
}
