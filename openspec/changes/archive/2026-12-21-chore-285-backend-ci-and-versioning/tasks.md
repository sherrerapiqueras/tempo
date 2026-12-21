# Tasks

## 1. Backend Kover Coverage & Entrypoint Split

- [x] 1.1 Extract `fun main()` and `DEFAULT_HOST` from `backend/src/main/kotlin/com/mandrecode/tempo/backend/Application.kt` into `backend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt`, keeping `resolvePort` and `Application.module` in `Application.kt`; update `application.mainClass` in `backend/build.gradle.kts` to `com.mandrecode.tempo.backend.MainKt` and verify `./gradlew :backend:build` succeeds
- [x] 1.2 Apply `alias(libs.plugins.kover)` in `backend/build.gradle.kts` excluding only `com.mandrecode.tempo.backend.MainKt` with blocking 80% `LINE` and 70% `BRANCH` verify bounds, and verify `./gradlew :backend:koverHtmlReport :backend:koverXmlReport :backend:koverVerify` passes

## 2. Path-Filtered CI Classifier & Workflow

- [x] 2.1 Create `scripts/ci/classify-changed-paths.sh` implementing conservative path classification (`run-android`, `run-backend`) for backend-only, Android-only, docs/metadata-only, and shared/unknown paths, plus `scripts/ci/test-classify-changed-paths.sh` covering all classification rules and edge cases; verify `bash scripts/ci/test-classify-changed-paths.sh` passes
- [x] 2.2 Update `.github/workflows/ci.yml` `check-context` to resolve changed paths (with `fetch-depth: 0`, `workflow_dispatch`/unresolvable-base fallbacks, and `skip-checks` fast-path), gate Android jobs on `run-android == 'true'` (scoping `static-analysis` ktlint to `:app:ktlintCheck :benchmark:ktlintCheck`), add blocking `⚙️ Backend CI` (`backend-check`) on JDK 25 with zero-baseline guard, ktlint, detekt, build, Kover summary/verification, and artifact uploads, and update `ci-status` (`✅ CI Status`) to enforce every selected half; verify YAML syntax and classifier integration

## 3. Decoupled Versioning & Documentation

- [x] 3.1 Update `release-please-config.json` under `packages["."]` to add `"exclude-paths": ["backend", "docker-compose.yml", "docs", "openspec", "api"]` and verify valid JSON formatting
- [x] 3.2 Update `docs/agents/BACKEND.md` and `AGENTS.md` to document the `Main.kt` entrypoint, Kover commands/thresholds, CI path filtering and `⚙️ Backend CI` quality gate, and the three-track versioning model (Android `release-please` SemVer, backend continuous deployment by git SHA/digest, OpenAPI manual `info.version`); verify all referenced commands and file paths match the repository

## 4. End-to-End Verification

- [x] 4.1 Run `./gradlew ktlintFormat`, `./gradlew :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify`, `bash scripts/ci/test-classify-changed-paths.sh`, and `openspec validate chore-285-backend-ci-and-versioning --strict` and verify all checks exit 0 with zero backend detekt baseline

## Workflow follow-up

- Sync the `backend-ci-pipeline` delta spec to `openspec/specs/backend-ci-pipeline/spec.md`, archive `chore-285-backend-ci-and-versioning`, and verify with `openspec validate --specs`.
- Commit locally on the working branch with the repository author identity and hand off to `@verifier`.
