# Spec Delta

## ADDED Requirements

### Requirement: Blocking OpenAPI 3.1 contract validation in backend CI
The `⚙️ Backend CI` job SHALL validate `api/openapi.yaml` against `api/redocly.yaml` using a pinned `@redocly/cli` version and fail CI (blocking merge via `✅ CI Status`) on any OpenAPI syntax, reference, or lint error.

#### Scenario: Invalid OpenAPI contract fails backend CI
- **WHEN** a pull request modifies `api/openapi.yaml` with an unresolved `$ref`, duplicate `operationId`, or schema error
- **THEN** the `Validate OpenAPI contract` step in `⚙️ Backend CI` fails and blocks merge via `✅ CI Status`
