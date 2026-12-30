data "google_project" "this" {
  project_id = var.gcp_project_id
}

locals {
  cloud_run_service_name = google_cloud_run_v2_service.backend.name
  uptime_check_host      = var.uptime_check_host != "" ? var.uptime_check_host : trimprefix(google_cloud_run_v2_service.backend.uri, "https://")
  cloud_run_log_filter   = "resource.type=\"cloud_run_revision\" OR resource.type=\"cloud_run_job\""
  metric_base_filter     = "resource.type=\"cloud_run_revision\" AND jsonPayload.event_type=\"metric\""
}

# 14-day rolling retention on the global _Default bucket (#279 privacy policy).
resource "google_logging_project_bucket_config" "default" {
  project        = var.gcp_project_id
  location       = "global"
  bucket_id      = "_Default"
  retention_days = var.log_retention_days

  depends_on = [google_project_service.apis["logging.googleapis.com"]]
}

# Dedicated EU regional log bucket for Cloud Run runtime/job logs (#279 EU residency).
resource "google_logging_project_bucket_config" "eu_logs" {
  project        = var.gcp_project_id
  location       = var.gcp_region
  bucket_id      = "tempo-logs-eu"
  description    = "EU regional log bucket for Tempo backend Cloud Run logs (${var.env})"
  retention_days = var.log_retention_days

  depends_on = [google_project_service.apis["logging.googleapis.com"]]
}

resource "google_logging_project_sink" "cloud_run_eu_logs" {
  project     = var.gcp_project_id
  name        = "tempo-cloud-run-eu-logs"
  description = "Route Cloud Run service and job logs to EU regional bucket tempo-logs-eu"
  destination = "logging.googleapis.com/${google_logging_project_bucket_config.eu_logs.id}"
  filter      = local.cloud_run_log_filter
  # Same-project log bucket sinks return no writerIdentity from GCP; hashicorp/google v8
  # refreshes an absent writerIdentity as unique_writer_identity = true, so keep true
  # here to avoid perpetual true -> false drift on plan.
  unique_writer_identity = true
}

resource "google_logging_project_exclusion" "exclude_cloud_run_from_default" {
  project     = var.gcp_project_id
  name        = "exclude-cloud-run-from-default"
  description = "Exclude Cloud Run logs from global _Default bucket since tempo-cloud-run-eu-logs routes them to tempo-logs-eu"
  filter      = local.cloud_run_log_filter

  depends_on = [google_logging_project_sink.cloud_run_eu_logs]
}

# 5 bucket-scoped Cloud Monitoring log-based metrics matching StructuredLogBackendMetrics.
resource "google_logging_metric" "sync_pushes_accepted" {
  project     = var.gcp_project_id
  name        = "tempo.sync.pushes_accepted"
  description = "Count of accepted sync push batches"
  bucket_name = google_logging_project_bucket_config.eu_logs.id
  filter      = "${local.metric_base_filter} AND jsonPayload.metric_name=\"tempo.sync.pushes_accepted\""

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"
  }
}

resource "google_logging_metric" "sync_conflicts_resolved" {
  project     = var.gcp_project_id
  name        = "tempo.sync.conflicts_resolved"
  description = "Count of server-side sync conflicts resolved, labeled by strategy"
  bucket_name = google_logging_project_bucket_config.eu_logs.id
  filter      = "${local.metric_base_filter} AND jsonPayload.metric_name=\"tempo.sync.conflicts_resolved\""

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"

    labels {
      key         = "strategy"
      value_type  = "STRING"
      description = "Sanitized conflict resolution strategy"
    }
  }

  label_extractors = {
    strategy = "EXTRACT(jsonPayload.strategy)"
  }
}

resource "google_logging_metric" "sync_batches_rejected" {
  project     = var.gcp_project_id
  name        = "tempo.sync.batches_rejected"
  description = "Count of rejected sync batches, labeled by RFC 9457 ErrorCode"
  bucket_name = google_logging_project_bucket_config.eu_logs.id
  filter      = "${local.metric_base_filter} AND jsonPayload.metric_name=\"tempo.sync.batches_rejected\""

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"

    labels {
      key         = "error_code"
      value_type  = "STRING"
      description = "Stable UPPER_SNAKE_CASE ErrorCode"
    }
  }

  label_extractors = {
    error_code = "EXTRACT(jsonPayload.error_code)"
  }
}

resource "google_logging_metric" "db_pool_waiting" {
  project         = var.gcp_project_id
  name            = "tempo.db.pool.waiting"
  description     = "Distribution of threads awaiting a HikariCP database connection"
  bucket_name     = google_logging_project_bucket_config.eu_logs.id
  filter          = "${local.metric_base_filter} AND jsonPayload.metric_name=\"tempo.db.pool.snapshot\""
  value_extractor = "EXTRACT(jsonPayload.pool_waiting)"

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "1"
  }

  bucket_options {
    explicit_buckets {
      bounds = [0, 1, 2, 5, 10, 25]
    }
  }
}

resource "google_logging_metric" "db_query_duration_ms" {
  project         = var.gcp_project_id
  name            = "tempo.db.query.duration_ms"
  description     = "Distribution of PostgreSQL query durations in milliseconds"
  bucket_name     = google_logging_project_bucket_config.eu_logs.id
  filter          = "${local.metric_base_filter} AND jsonPayload.metric_name=\"tempo.db.query.duration_ms\""
  value_extractor = "EXTRACT(jsonPayload.duration_ms)"

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "ms"

    labels {
      key         = "operation"
      value_type  = "STRING"
      description = "Sanitized database operation label"
    }

    labels {
      key         = "success"
      value_type  = "STRING"
      description = "Whether the query completed without error (true/false)"
    }
  }

  label_extractors = {
    operation = "EXTRACT(jsonPayload.operation)"
    success   = "EXTRACT(jsonPayload.success)"
  }

  bucket_options {
    exponential_buckets {
      num_finite_buckets = 12
      growth_factor      = 2
      scale              = 5
    }
  }
}

resource "google_monitoring_notification_channel" "maintainer_email" {
  project      = var.gcp_project_id
  display_name = "Tempo Maintainer Email (${var.env})"
  type         = "email"

  labels = {
    email_address = var.alert_email
  }

  depends_on = [google_project_service.apis["monitoring.googleapis.com"]]
}

resource "google_monitoring_uptime_check_config" "backend_health" {
  count            = var.enable_uptime_check ? 1 : 0
  project          = var.gcp_project_id
  display_name     = "tempo-backend-${var.env}-health"
  period           = var.uptime_check_period
  timeout          = var.uptime_check_timeout
  selected_regions = ["EUROPE", "USA_VIRGINIA", "ASIA_PACIFIC"]

  http_check {
    path           = var.uptime_check_path
    port           = 443
    request_method = "GET"
    use_ssl        = true
    validate_ssl   = true

    accepted_response_status_codes {
      status_value = 200
    }
  }

  monitored_resource {
    type = "uptime_url"
    labels = {
      project_id = var.gcp_project_id
      host       = local.uptime_check_host
    }
  }

  depends_on = [
    google_project_service.apis["monitoring.googleapis.com"],
    google_cloud_run_v2_service.backend,
  ]
}

resource "google_monitoring_alert_policy" "service_down" {
  count        = var.enable_uptime_check ? 1 : 0
  project      = var.gcp_project_id
  display_name = "Tempo Backend (${var.env}) — Service Down (${var.uptime_check_path})"
  combiner     = "OR"
  severity     = "CRITICAL"

  conditions {
    display_name = "Uptime check failed in >= 2 regions"

    condition_threshold {
      filter = "resource.type = \"uptime_url\" AND metric.type = \"monitoring.googleapis.com/uptime_check/check_passed\" AND metric.labels.check_id = \"${google_monitoring_uptime_check_config.backend_health[0].uptime_check_id}\""

      aggregations {
        alignment_period     = var.uptime_check_alignment_period
        per_series_aligner   = "ALIGN_NEXT_OLDER"
        cross_series_reducer = "REDUCE_COUNT_FALSE"
        group_by_fields      = ["resource.label.host"]
      }

      comparison      = "COMPARISON_GT"
      threshold_value = 1
      duration        = var.uptime_check_alert_duration

      trigger {
        count = 1
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "GET ${var.uptime_check_path} failed from 2+ regions continuously. Follow docs/operations/backend-observability-runbook.md Section 6."
  }

  notification_channels = [google_monitoring_notification_channel.maintainer_email.name]
}

resource "google_monitoring_alert_policy" "high_error_rate" {
  project      = var.gcp_project_id
  display_name = "Tempo Backend (${var.env}) — High 5xx Error Rate (>5% for 5m)"
  combiner     = "OR"
  severity     = "ERROR"

  conditions {
    display_name = "5xx ratio > 5% with >= 10 requests over 5m"

    condition_prometheus_query_language {
      query                     = "(sum by (service_name) (rate(run_googleapis_com:request_count{monitored_resource=\"cloud_run_revision\",service_name=\"${local.cloud_run_service_name}\",response_code_class=\"5xx\"}[5m])) / sum by (service_name) (rate(run_googleapis_com:request_count{monitored_resource=\"cloud_run_revision\",service_name=\"${local.cloud_run_service_name}\"}[5m]))) > 0.05 and sum by (service_name) (increase(run_googleapis_com:request_count{monitored_resource=\"cloud_run_revision\",service_name=\"${local.cloud_run_service_name}\"}[5m])) >= 10"
      duration                  = "300s"
      evaluation_interval       = "60s"
      disable_metric_validation = true
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "Cloud Run 5xx error ratio exceeded 5% for 5 consecutive minutes (with >=10 requests/5m). Check Cloud Logging with severity>=ERROR and follow docs/operations/backend-observability-runbook.md Section 6."
  }

  notification_channels = [google_monitoring_notification_channel.maintainer_email.name]
}
