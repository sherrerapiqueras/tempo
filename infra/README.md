# Tempo Cloud Infrastructure (OpenTofu)

OpenTofu (HCL, MPL 2.0) provisions Tempo's EU-pinned cloud infrastructure (`GCP europe-west1` +
`Neon aws-eu-central-1`) separately from application CD (`.github/workflows/deploy-backend.yml`).

## Layout

```text
infra/
├── modules/
│   └── env/                  # Reusable environment module (APIs, AR, IAM, WIF, secrets, Cloud Run shells, Neon)
└── environments/
    └── testing/              # Live testing root (encrypted GCS remote state, prefix env/testing)
```

## Ownership Boundary

- **OpenTofu (`infra/`)** owns structural and cost resources: GCP APIs, Artifact Registry + cleanup
  policies, least-privilege service accounts, WIF OIDC providers, EU Secret Manager containers (no
  secret values in state), Cloud Run v2 service/job shells, EU Cloud Logging retention/residency
  (`tempo-logs-eu` + `_Default` at 14 days), the 5 log-based metrics, uptime/5xx alerts, the monthly
  GCP billing budget, and the Neon project (`tempo_migrator` owner role only).
- **CD (`.github/workflows/deploy-backend.yml`)** owns immutable `@sha256:...` container images, env
  vars/secret mounts, migration job args, and Cloud Run traffic shifts (`ignore_changes` in HCL so
  rollouts and instant rollbacks never drift against `tfstate`).
- **Bootstrap SQL** creates the restricted `tempo_app` runtime role (`NOBYPASSRLS`) directly in
  Postgres — never via `neon_role`, which grants `neon_superuser` (`BYPASSRLS`).
- **Neon Console billing/quota alerts** are configured manually because `kislerdm/neon` does not
  expose an alert resource. See [`docs/operations/backend-observability-runbook.md`](../docs/operations/backend-observability-runbook.md).

## State Encryption

State and plan files are stored in a versioned EU GCS bucket (`europe-west1`) with OpenTofu native
client-side encryption (`key_provider "pbkdf2"` + `aes_gcm`, `enforced = true`). Pass sensitive
inputs via environment variables (and GitHub Secrets in CI):
- `TF_VAR_state_passphrase`
- `NEON_API_KEY`
- `TF_VAR_alert_email` (`ALERT_EMAIL` secret in CI)
- `TF_VAR_billing_account_id` (`GCP_BILLING_ACCOUNT_ID` secret in CI)

Never commit `*.tfvars`, `backend.hcl`, or state files.

## Local Validation

```bash
tofu fmt -check -recursive infra
TF_VAR_state_passphrase="ci-validate-only-not-for-state-0000" \
  tofu -chdir=infra/environments/testing init -backend=false
TF_VAR_state_passphrase="ci-validate-only-not-for-state-0000" \
  tofu -chdir=infra/environments/testing validate
```

## Bootstrap & CI Workflow

1. **One-time Billing Account IAM (out-of-band):** Because project-level IAM cannot grant billing
   account roles, grant these once on your Billing Account:
   ```bash
   gcloud billing accounts add-iam-policy-binding <BILLING_ACCOUNT_ID> \
     --member="serviceAccount:github-infra-plan@<PROJECT_ID>.iam.gserviceaccount.com" \
     --role="roles/billing.viewer"
   gcloud billing accounts add-iam-policy-binding <BILLING_ACCOUNT_ID> \
     --member="serviceAccount:github-infra-apply@<PROJECT_ID>.iam.gserviceaccount.com" \
     --role="roles/billing.costsManager"
   ```
2. **One-time bootstrap apply #1 (local):** Create the GCP project and EU GCS state bucket, set
   `TF_VAR_state_passphrase`, `NEON_API_KEY`, `TF_VAR_alert_email`, and `TF_VAR_billing_account_id`,
   then run:
   ```bash
   tofu -chdir=infra/environments/testing init -backend-config=backend.hcl
   tofu -chdir=infra/environments/testing plan
   tofu -chdir=infra/environments/testing apply
   ```
3. **Ongoing changes (CI):** `.github/workflows/infra.yml` runs `fmt` + `validate` on every PR
   touching `infra/**` or `infra.yml`, read-only `tofu plan -lock=false` on same-repo PRs, and
   `workflow_dispatch` `tofu apply` inside the protected `infra-testing` GitHub Environment.
   See [`docs/operations/backend-deployment.md`](../docs/operations/backend-deployment.md) for the
   full operational runbook.
