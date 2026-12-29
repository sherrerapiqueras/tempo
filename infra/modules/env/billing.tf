# Monthly GCP billing budget scoped to this environment's numeric project number.
# Threshold rules group all CURRENT_SPEND entries before FORECASTED_SPEND to avoid
# GCP API ordering drift.
resource "google_billing_budget" "monthly" {
  billing_account = var.billing_account_id
  display_name    = "Tempo Backend (${var.env}) Monthly Budget (${var.billing_budget_amount} ${var.billing_budget_currency})"

  budget_filter {
    projects               = ["projects/${data.google_project.this.number}"]
    calendar_period        = "MONTH"
    credit_types_treatment = "INCLUDE_ALL_CREDITS"
  }

  amount {
    specified_amount {
      currency_code = var.billing_budget_currency
      units         = tostring(var.billing_budget_amount)
    }
  }

  threshold_rules {
    threshold_percent = 0.17
    spend_basis       = "CURRENT_SPEND"
  }

  threshold_rules {
    threshold_percent = 0.5
    spend_basis       = "CURRENT_SPEND"
  }

  threshold_rules {
    threshold_percent = 1.0
    spend_basis       = "CURRENT_SPEND"
  }

  threshold_rules {
    threshold_percent = 1.0
    spend_basis       = "FORECASTED_SPEND"
  }

  all_updates_rule {
    monitoring_notification_channels = [google_monitoring_notification_channel.maintainer_email.name]
    disable_default_iam_recipients   = false
    schema_version                   = "1.0"
  }

  depends_on = [
    google_project_service.apis["billingbudgets.googleapis.com"],
    google_monitoring_notification_channel.maintainer_email,
  ]
}
