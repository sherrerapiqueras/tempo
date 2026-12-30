#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLASSIFIER="$SCRIPT_DIR/classify-changed-paths.sh"

PASS_COUNT=0
FAIL_COUNT=0

assert_classification() {
  local name="$1"
  local expected_android="$2"
  local expected_backend="$3"
  local input="$4"

  local output actual_android actual_backend
  output="$(printf '%b' "$input" | bash "$CLASSIFIER")"
  actual_android="$(printf '%s\n' "$output" | awk -F= '$1=="run-android"{print $2}')"
  actual_backend="$(printf '%s\n' "$output" | awk -F= '$1=="run-backend"{print $2}')"

  if [[ "$actual_android" == "$expected_android" && "$actual_backend" == "$expected_backend" ]]; then
    PASS_COUNT=$((PASS_COUNT + 1))
  else
    echo "FAIL [$name]: expected run-android=$expected_android run-backend=$expected_backend, got run-android=$actual_android run-backend=$actual_backend" >&2
    FAIL_COUNT=$((FAIL_COUNT + 1))
  fi
}

# Backend-only paths
assert_classification "backend kotlin source" "false" "true" "backend/src/main/kotlin/com/mandrecode/tempo/backend/Application.kt\n"
assert_classification "backend gradle build" "false" "true" "backend/build.gradle.kts\n"
assert_classification "backend detekt config" "false" "true" "backend/detekt.yml\n"
assert_classification "backend Dockerfile" "false" "true" "backend/Dockerfile\n"
assert_classification "root dockerignore" "false" "true" ".dockerignore\n"
assert_classification "backend deploy workflow" "false" "true" ".github/workflows/deploy-backend.yml\n"
assert_classification "docker-compose root file" "false" "true" "docker-compose.yml\n"
assert_classification "docker-compose override file" "false" "true" "docker-compose.override.yml\n"
assert_classification "docker-compose hyphenated file" "false" "true" "docker-compose-ci.yml\n"
assert_classification "openapi spec under api/" "true" "true" "api/openapi.yaml\n"
assert_classification "contract test support module" "true" "true" "contract-test-support/src/main/kotlin/OpenApiContractValidator.kt\n"
assert_classification "backend plus docs and openspec" "false" "true" "backend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt\ndocs/agents/BACKEND.md\nopenspec/specs/backend-ci-pipeline/spec.md\n"

# Android-only paths
assert_classification "android app source" "true" "false" "app/src/main/java/com/mandrecode/tempo/MainActivity.kt\n"
assert_classification "root android detekt config" "true" "false" "detekt.yml\n"
assert_classification "benchmark module" "true" "false" "benchmark/src/main/java/com/mandrecode/tempo/benchmark/StartupBenchmark.kt\n"
assert_classification "version.txt" "true" "false" "version.txt\n"
assert_classification "distribution metadata" "true" "false" "distribution/whatsnew/whatsnew-en-US\n"
assert_classification "android instrumented test runner script" "true" "false" "scripts/ci/run-instrumented-tests.sh\n"
assert_classification "android helper script under scripts/" "true" "false" "scripts/generate-whatsnew.sh\n"
assert_classification "android plus markdown and release-please" "true" "false" "app/build.gradle.kts\nAGENTS.md\nrelease-please-config.json\n"

# Docs and metadata-only paths
assert_classification "docs directory" "false" "false" "docs/agents/BACKEND.md\ndocs/design/sync-boundary.md\n"
assert_classification "openspec directory" "false" "false" "openspec/changes/chore-285/tasks.md\nopenspec/config.yaml\n"
assert_classification "root and nested markdown" "false" "false" "README.md\nAGENTS.md\nbackend/README.md\napp/README.md\n"
assert_classification "repo metadata files" "false" "false" "LICENSE\n.gitignore\n.agents/skills/openspec-propose/SKILL.md\n.claude/settings.json\n"
assert_classification "release-please and github metadata" "false" "false" "release-please-config.json\n.release-please-manifest.json\n.github/dependabot.yml\n.github/ISSUE_TEMPLATE/bug_report.yml\n.github/workflows/publish.yml\n"
assert_classification "infra OpenTofu module" "false" "false" "infra/modules/env/main.tf\n"
assert_classification "infra testing environment" "false" "false" "infra/environments/testing/backend.tf\n"
assert_classification "infra workflow" "false" "false" ".github/workflows/infra.yml\n"
assert_classification "infra plus backend triggers backend only" "false" "true" "infra/modules/env/cloud_run.tf\nbackend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt\n"
assert_classification "empty diff" "false" "false" ""

# Shared build, lint, workflow, and classifier paths -> BOTH
assert_classification "version catalog" "true" "true" "gradle/libs.versions.toml\n"
assert_classification "root build.gradle.kts" "true" "true" "build.gradle.kts\n"
assert_classification "settings.gradle.kts" "true" "true" "settings.gradle.kts\n"
assert_classification "gradle.properties" "true" "true" "gradle.properties\n"
assert_classification "gradlew" "true" "true" "gradlew\n"
assert_classification "gradlew.bat" "true" "true" "gradlew.bat\n"
assert_classification ".editorconfig" "true" "true" ".editorconfig\n"
assert_classification "ci workflow" "true" "true" ".github/workflows/ci.yml\n"
assert_classification "classifier script itself" "true" "true" "scripts/ci/classify-changed-paths.sh\n"
assert_classification "classifier test script" "true" "true" "scripts/ci/test-classify-changed-paths.sh\n"
assert_classification "future unknown scripts/ci file" "true" "true" "scripts/ci/new-shared-check.sh\n"
assert_classification "unknown root file" "true" "true" "unknown-root-file.txt\n"
assert_classification "unknown github workflow" "true" "true" ".github/workflows/unknown-workflow.yml\n"
assert_classification "backend plus shared file" "true" "true" "backend/build.gradle.kts\ngradle/libs.versions.toml\n"

# Mixed Android + backend paths -> BOTH
assert_classification "both android and backend" "true" "true" "app/src/main/java/Foo.kt\nbackend/src/main/kotlin/Bar.kt\n"

# Formatting edge cases: CRLF, leading ./, no trailing newline, blank lines
assert_classification "CRLF and leading dot-slash backend" "false" "true" "\r\n./backend/src/main/kotlin/Main.kt\r\n"
assert_classification "no trailing newline android" "true" "false" "app/src/main/java/Main.kt"

echo "Passed: $PASS_COUNT, Failed: $FAIL_COUNT"
if [[ "$FAIL_COUNT" -ne 0 ]]; then
  exit 1
fi
