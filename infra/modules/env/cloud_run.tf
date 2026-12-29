# Cloud Run v2 shells initialized with a public placeholder image and zero secret
# mounts so initial bootstrap succeeds before secret versions are populated.
# `.github/workflows/deploy-backend.yml` is the sole owner of image digests, env,
# args, and traffic shifts (instant rollbacks never fight tfstate).

resource "google_cloud_run_v2_service" "backend" {
  project             = var.gcp_project_id
  name                = "tempo-backend-${var.env}"
  location            = var.gcp_region
  ingress             = "INGRESS_TRAFFIC_ALL"
  deletion_protection = var.cloud_run_deletion_protection

  template {
    service_account                  = google_service_account.runtime.email
    max_instance_request_concurrency = var.cloud_run_concurrency
    timeout                          = "${var.cloud_run_timeout_seconds}s"

    scaling {
      min_instance_count = var.cloud_run_min_instances
      max_instance_count = var.cloud_run_max_instances
    }

    containers {
      image = "us-docker.pkg.dev/cloudrun/container/hello"

      ports {
        container_port = 8080
      }

      resources {
        limits = {
          cpu    = var.cloud_run_cpu
          memory = var.cloud_run_memory
        }
        startup_cpu_boost = true
        cpu_idle          = true
      }
    }
  }

  lifecycle {
    ignore_changes = [
      template[0].containers[0].image,
      template[0].containers[0].env,
      template[0].containers[0].args,
      traffic,
      client,
      client_version,
    ]
  }

  depends_on = [
    google_project_service.apis["run.googleapis.com"],
  ]
}

resource "google_cloud_run_v2_service_iam_member" "public_invoker" {
  project  = var.gcp_project_id
  location = google_cloud_run_v2_service.backend.location
  name     = google_cloud_run_v2_service.backend.name
  role     = "roles/run.invoker"
  member   = "allUsers"
}

resource "google_cloud_run_v2_job" "migrate" {
  project             = var.gcp_project_id
  name                = "tempo-backend-${var.env}-migrate"
  location            = var.gcp_region
  deletion_protection = var.cloud_run_deletion_protection

  template {
    template {
      service_account = google_service_account.migrator.email
      max_retries     = 0
      timeout         = "300s"

      containers {
        image = "us-docker.pkg.dev/cloudrun/container/hello"

        resources {
          limits = {
            cpu    = var.cloud_run_cpu
            memory = var.cloud_run_memory
          }
        }
      }
    }
  }

  lifecycle {
    ignore_changes = [
      template[0].template[0].containers[0].image,
      template[0].template[0].containers[0].env,
      template[0].template[0].containers[0].args,
      client,
      client_version,
    ]
  }

  depends_on = [
    google_project_service.apis["run.googleapis.com"],
  ]
}
