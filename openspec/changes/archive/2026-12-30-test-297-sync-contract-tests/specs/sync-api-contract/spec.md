# sync-api-contract Delta Specification

## ADDED Requirements

### Requirement: Hand-written idiomatic DTOs verified by contract tests
The repository SHALL keep **hand-written, idiomatic Kotlin DTOs** in `:backend` and `:app` verified by automated OpenAPI 3.1 contract tests, rather than generating DTO models from `api/openapi.yaml` in milestone 2.0. This decision SHALL be recorded in `docs/design/api-contract-strategy.md` and referenced from `api/README.md` and `docs/agents/BACKEND.md` so milestone 3.0 inherits the rationale explicitly when evaluating shared KMP or multi-platform client generation (iOS, Web).

#### Scenario: Contract strategy ADR documents trade-offs and 3.0 guidance
- **WHEN** a contributor consults `docs/design/api-contract-strategy.md` or `api/README.md`
- **THEN** the document states why hand-written DTOs verified by contract tests were chosen over OpenAPI code generation for 2.0 (idiomatic privacy-redacting `toString()`, forward-compatible string `entityType` on clients, explicit `JsonNull` sparse-patch handling, zero codegen churn) and defines the criteria for revisiting generation or KMP in 3.0
