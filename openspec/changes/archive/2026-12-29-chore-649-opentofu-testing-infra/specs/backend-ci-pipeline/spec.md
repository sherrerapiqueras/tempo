## ADDED Requirements

### Requirement: Path-filtered isolation for OpenTofu infrastructure changes
The CI path classifier SHALL classify `infra/**` and `.github/workflows/infra.yml` so infrastructure-only changes skip Android CI and Gradle backend CI, while `.github/workflows/infra.yml` independently validates OpenTofu formatting, config validity, and same-repo plans.

#### Scenario: Infrastructure-only change skips Android and Gradle backend CI
- **WHEN** a pull request modifies only files under `infra/` or `.github/workflows/infra.yml`
- **THEN** `scripts/ci/classify-changed-paths.sh` outputs `run-android=false` and `run-backend=false`, `✅ CI Status` succeeds without running Gradle builds, and `.github/workflows/infra.yml` runs `tofu fmt -check` and `tofu validate`

#### Scenario: Mixed infrastructure and backend change triggers backend CI
- **WHEN** a pull request modifies files under both `infra/` and `backend/`
- **THEN** `scripts/ci/classify-changed-paths.sh` outputs `run-android=false` and `run-backend=true` so both OpenTofu checks and backend Gradle CI execute

#### Scenario: Fork PR skips cloud plan credentials
- **WHEN** a pull request from a fork modifies files under `infra/`
- **THEN** `.github/workflows/infra.yml` runs `tofu fmt -check` and `tofu validate` with `-backend=false` and skips the WIF-authenticated `tofu plan` job
