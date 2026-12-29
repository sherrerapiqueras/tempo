# Neon Serverless Postgres project in EU (`aws-eu-central-1`, Postgres 17).
#
# RLS invariant:
#   `tempo_migrator` is the Neon-managed default owner role (needed for Flyway
#   migrations, V3's REVOKE TEMPORARY ON DATABASE, and SECURITY DEFINER helpers).
#   `tempo_app` is INTENTIONALLY NOT declared as a `neon_role` resource because
#   Neon API roles receive `neon_superuser` (BYPASSRLS), which would silently
#   bypass FORCE ROW LEVEL SECURITY. Provision `tempo_app` via SQL with
#   `NOBYPASSRLS` during environment bootstrap.

resource "neon_project" "this" {
  name                      = "tempo-${var.env}"
  org_id                    = var.neon_org_id != "" ? var.neon_org_id : null
  region_id                 = var.neon_region_id
  pg_version                = var.neon_pg_version
  history_retention_seconds = var.neon_history_retention_seconds
  store_password            = "yes"

  branch {
    name          = var.env
    database_name = "tempo"
    role_name     = "tempo_migrator"
  }

  primary_compute {
    autoscaling_limit_min_cu = var.neon_min_cu
    autoscaling_limit_max_cu = var.neon_max_cu
    suspend_timeout_seconds  = var.neon_suspend_timeout_seconds
  }
}
