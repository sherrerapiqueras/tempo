#!/usr/bin/env bash
set -euo pipefail

# Classifies repo-relative file paths read from stdin (one per line, e.g. from
# `git diff --name-only`) and prints:
#   run-android=<true|false>
#   run-backend=<true|false>
#
# Conservative by design: any shared build/workflow/config file or unrecognized
# path triggers BOTH Android and backend CI so new root files can never silently
# skip verification.

run_android="false"
run_backend="false"

while IFS= read -r raw_path || [[ -n "$raw_path" ]]; do
  # Strip trailing CR (Windows compatibility) and optional leading ./
  path="${raw_path%$'\r'}"
  path="${path#./}"

  # Ignore blank lines
  if [[ -z "$path" ]]; then
    continue
  fi

  case "$path" in
    # Explicit shared CI / build / repository config -> run BOTH
    scripts/ci/classify-changed-paths.sh | \
    scripts/ci/test-classify-changed-paths.sh | \
    .github/workflows/ci.yml | \
    api/* | \
    contract-test-support/* | \
    gradle/* | \
    build.gradle.kts | \
    settings.gradle.kts | \
    gradle.properties | \
    gradlew | \
    gradlew.bat | \
    .editorconfig)
      run_android="true"
      run_backend="true"
      ;;

    # Docs, repository metadata, and OpenTofu infra (validated by infra.yml) -> trigger neither
    docs/* | \
    openspec/* | \
    infra/* | \
    *.md | \
    LICENSE | \
    .gitignore | \
    .agents/* | \
    .claude/* | \
    release-please-config.json | \
    .release-please-manifest.json | \
    .github/dependabot.yml | \
    .github/ISSUE_TEMPLATE/* | \
    .github/workflows/publish.yml | \
    .github/workflows/infra.yml)
      ;;

    # Backend-only paths -> run backend
    backend/* | \
    .dockerignore | \
    .github/workflows/deploy-backend.yml | \
    docker-compose.yml | \
    docker-compose.*.yml | \
    docker-compose-*.yml)
      run_backend="true"
      ;;

    # Android-only CI script -> run Android
    scripts/ci/run-instrumented-tests.sh)
      run_android="true"
      ;;

    # Any other scripts/ci/* file -> conservative shared fallback -> run BOTH
    scripts/ci/*)
      run_android="true"
      run_backend="true"
      ;;

    # Android-only paths and non-CI Android helper scripts -> run Android
    app/* | \
    benchmark/* | \
    detekt.yml | \
    version.txt | \
    distribution/* | \
    scripts/*)
      run_android="true"
      ;;

    # Conservative fallback for any unknown root or uncategorized path -> run BOTH
    *)
      run_android="true"
      run_backend="true"
      ;;
  esac
done

echo "run-android=$run_android"
echo "run-backend=$run_backend"
