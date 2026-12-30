# API Contract & DTO Strategy

How Tempo keeps `api/openapi.yaml`, `:backend` (Ktor), and `:app` (Android) in agreement in
milestone 2.0, and the criteria milestone 3.0 inherits when adding iOS (`#6`), Web (`#7`), or a
shared Kotlin Multiplatform (KMP) module. Decided in `#297` (epic `#275`).

---

## Context

- **`api/openapi.yaml`** is a hand-written **OpenAPI 3.1.0** specification (`info.version: 1.0.0`)
  serving as the single source of truth across server and clients (`#31`).
- **Two isolated runtime modules:** `:backend` (plain JVM, JDK 25 LTS) and `:app` (Android, JDK 21)
  must not depend on each other. There is deliberately no shared KMP module in 2.0
  ([`docs/agents/BACKEND.md`](../agents/BACKEND.md)).
- Because DTOs live independently in `:backend` and `:app`, nothing except automated verification
  prevents silent drift during refactors or spec updates.

---

## Decision

**Keep hand-written, idiomatic Kotlin DTOs in `:backend` and `:app`, verified bidirectionally by
automated OpenAPI 3.1 contract tests in CI — do not generate DTOs from OpenAPI in milestone 2.0.**

Contract enforcement is implemented via the shared non-runtime, test-only module
`:contract-test-support` (JVM 21 toolchain, consumed strictly via `testImplementation` by both
`:backend` and `:app`) backed by `com.networknt:json-schema-validator` using the OpenAPI 3.1
dialect (`Dialects.getOpenApi31()`).

---

## Why Hand-Written DTOs Over OpenAPI Code Generation

| Criterion | Hand-written DTOs + contract tests (chosen) | OpenAPI code generation |
|:---|:---|:---|
| **OpenAPI 3.1 & tri-state sparse patches** | Native `patch: JsonObject` distinguishes *omitted key* vs. *explicit `JsonNull`* vs. *value* cleanly with `kotlinx.serialization`. | Most JVM generators handle `type: [T, "null"]`, `discriminator` + `anyOf`, and tri-state patch fields poorly in `kotlinx.serialization`, requiring manual wrappers anyway. |
| **Privacy-redacting `toString()`** | Every DTO overrides `toString()` to redact task titles, descriptions, UIDs, cursors, and tokens ([`privacy-and-data-protection.md`](privacy-and-data-protection.md)). | Generated data classes print all fields verbatim unless patched with custom Mustache templates. |
| **Forward compatibility on clients** | `:app` deliberately types `entityType`, `code`, and `outcome` as `String` so 2.0 clients survive additive 2.1/3.0 enum values without crashing deserialization. | Generated closed enums throw on unknown wire values unless configured with custom fallback serializers. |
| **Static analysis & formatting** | Clean, idiomatic Kotlin conforming directly to `ktlint` and zero-baseline `detekt` (`:backend`). | Generated sources introduce churn, template lock-in, and lint/coverage exclusions. |
| **Drift protection** | Strict `additionalProperties: false`, format assertions, polymorphic narrowing, and header/`Content-Type` checks fail CI with exact field-level diagnostics. | Prevents DTO-vs-spec drift at compile time, but still does not verify HTTP status codes, headers, or `ProblemDetails` wiring without contract tests. |

---

## How Drift Is Caught Automatically

1. **Redocly static linting:** `npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml` verifies OpenAPI 3.1 syntax, `$ref` integrity, unused components, and operation metadata.
2. **Inline example self-validation:** Every `example` and `examples` payload in `api/openapi.yaml` is validated against its declared schema in `:contract-test-support`.
3. **Server contract tests (`:backend`):** In-process Ktor `testApplication` suites verify status codes, headers (`X-Request-Id`, `Cache-Control: no-store`, `Retry-After`, `Content-Disposition`, `X-Content-Type-Options`), `Content-Type`, and JSON payloads across all implemented endpoints and all 12 RFC 9457 `ErrorCode` values (`#287`).
4. **Client contract tests (`:app`):** JVM unit tests (`testDebugUnitTest`) verify real outgoing requests (`SyncPushPlanner`, `SparsePatchBuilder`, `SyncApiClient`, `CloudAccountApiClient`) and decoding of 2xx, RFC 9457 error, and additive future-`entityType` responses.
5. **Cross-stack CI gating:** `scripts/ci/classify-changed-paths.sh` classifies `api/**` and `contract-test-support/**` as **shared**, so any spec or validator change triggers both Android and Backend CI.

---

## Guidance Inherited by Milestone 3.0

- **`api/openapi.yaml` stays the language-neutral single source of truth.**
- **If 3.0 introduces a shared KMP module** for Kotlin targets (e.g. sharing sync/domain logic across `:app`, `:backend`, or Kotlin clients): migrate these hand-written DTOs into the KMP module rather than switching to Kotlin codegen, and keep the contract test suite guarding the wire format against `api/openapi.yaml`.
- **For non-Kotlin 3.0 clients (iOS `#6` / Swift, Web `#7` / TypeScript):** revisit code generation per platform. Thin clients without custom sparse-patch or redaction constraints may generate models from `api/openapi.yaml` while still running contract tests against shared fixtures; clients with complex tri-state patching should prefer hand-written models verified by the same OpenAPI 3.1 schema rules.
- **Changing this decision** requires updating this document and `api/README.md` in the same PR.
