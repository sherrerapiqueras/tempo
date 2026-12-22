# Design

## Context

See `proposal.md` for motivation and scope. `:backend` is currently a plain-JVM JDK 25 LTS Ktor 3.6.3 modular monolith with `Application.kt`, `AppDependencies.kt`, `core/http/Plugins.kt`, `features/health/` (`/health/live`), and a basic console `logback.xml`. It enforces zero Android dependencies, manual constructor wiring (no runtime DI), ktlint plain-JVM rules, and zero-baseline detekt.

## Goals / Non-Goals

**Goals:**
- Provide a pure-Kotlin, zero-reflection configuration loader (`core/config/`) that fails fast with all invalid/missing keys reported together and protects secrets by type.
- Standardize request correlation (`X-Request-Id` + SLF4J MDC `correlationId`), Cloud Logging-compatible JSON vs local pretty logging, and privacy-safe call logging (`core/observability/` + `logback.xml`).
- Add timeout-bounded readiness probing (`GET /health/ready`) via an injected `ReadinessCheck` functional interface ready for `#286` PostgreSQL `SELECT 1`.
- Standardize all HTTP error responses on RFC 9457 `application/problem+json` with a stable `ErrorCode` catalog (`core/http/`).

**Non-Goals:**
- Real PostgreSQL pool/readiness wiring (owned by #286; default `ReadinessCheck` returns `true` until #286 wires Postgres).
- Authentication/rate-limiting middleware (#290) or OpenAPI spec generation (#31) — only the shared `ErrorCode` entries are defined here.
- CI workflows (#285) or Docker Compose (#286).

## Decisions

### 1. Typed Configuration & Secret Protection (`core/config/`)
- **Choice:** `AppConfig`, `AppEnvironment`, `LogFormat`, `SecretValue`, and `AppConfigException` in `com.mandrecode.tempo.backend.core.config`.
  - `SecretValue(val value: String)` overrides `toString()` to return `"[REDACTED]"` while implementing value equality (`equals`/`hashCode`) for clean testing. It is intentionally NOT a `data class` so the compiler cannot synthesize a `toString()` that prints `value`.
  - `AppConfig.fromEnv(env: Map<String, String>)` parses all keys independently into an accumulated `List<String>` of validation errors, throwing `AppConfigException(errors)` if non-empty.
  - `TEMPO_ENV` defaults fail-safe to `PRODUCTION` when absent or blank (never silently defaults to `LOCAL`), parses `local`/`testing`/`production` case-insensitively, and fails fast on any unknown value.
  - `DATABASE_URL` defaults to `jdbc:postgresql://localhost:5432/tempo` only in `LOCAL`; in `TESTING`/`PRODUCTION` (and when `TEMPO_ENV` is unset) it is strictly required and non-blank. Validation messages never echo raw `DATABASE_URL` values.
  - `LOG_FORMAT` defaults to `PRETTY` in `LOCAL` and `JSON` in `TESTING`/`PRODUCTION` (and when `TEMPO_ENV` is unset), and accepts explicit `PRETTY` or `JSON` (case-insensitive).
  - `PORT` defaults to `8080`, range `1..65535`.
  - `READINESS_TIMEOUT_MS` defaults to `2000`, positive `Int` (`>= 1`).
  - `AppConfig.toString()` delegates to `toSafeSummary()` so accidental logging of `AppConfig` never exposes secrets.
- **Alternatives considered:** HOCON (`application.conf`) or Hoplite/dotenv reflection loaders. Rejected because plain Kotlin `Map<String, String>` parsing is explicit, zero-dependency, trivially unit-testable without mutating process env, and guarantees multi-error accumulation.

### 2. Structured Logging & Correlation IDs (`core/observability/` + `logback.xml`)
- **Choice:**
  - Use Ktor's `CallId` plugin (`ktor-server-call-id`) + `CallLogging` (`ktor-server-call-logging`) + `logstash-logback-encoder` (`9.0`, Jackson 3, Java 17+, Logback 1.5/1.6 compatible).
  - `CorrelationId.kt` defines `CORRELATION_ID_HEADER = "X-Request-Id"`, `CORRELATION_ID_MDC_KEY = "correlationId"`, and `isValidCorrelationId(value)` enforcing non-blank, length `1..128`, and safe charset `[A-Za-z0-9._-]` (blocking CR/LF, spaces, quotes, and control characters to prevent log injection).
  - `CallId` extracts `X-Request-Id`, validates via `verify { isValidCorrelationId(it) }`, generates `UUID.randomUUID().toString()` when absent or rejected, and replies with `X-Request-Id`.
  - `CallLogging` uses `callIdMdc(CORRELATION_ID_MDC_KEY)` and formats messages using `call.request.httpMethod.value`, `call.request.path()` (never `uri` / query string), `call.response.status()?.value`, `call.processingTimeMillis()`, and `call.callId`.
  - `logback.xml` switches between `JSON` (`LoggingEventCompositeJsonEncoder` outputting `timestamp`, `severity` mapped from level, `message`, `logger`, `correlationId` from MDC, and `stack_trace` on exceptions) and `PRETTY` (`PatternLayoutEncoder` with `%X{correlationId}`) using a Logback `<if>` / property-driven or custom/Janino-free mechanism.
  - **Important Janino-free detail:** Standard Logback `<if>` requires `org.codehaus.janino` on the classpath! Instead of pulling Janino, we can either use Logback's built-in `logback.xml` with `LOG_FORMAT` selecting the appender via a lightweight custom `TurboFilter` / programmatic Logback configurator OR two encoders/appenders — wait: even cleaner and zero extra dependencies: a tiny `LogFormatAppender` or `LogbackConfigurator` (or `ConsoleAppender` with a delegating `EncoderBase` / `System.setProperty("LOG_FORMAT", config.logFormat.name)` before server start, or reading `LOG_FORMAT` env var with `PRETTY`/`JSON` default in `LogFormatEncoder`!). Let's check: a 25-line custom `EncoderBase<ILoggingEvent>` (or `CompositeJsonEncoder` vs `PatternLayoutEncoder` selector in `core/observability/LogFormatEncoder.kt`) requires ZERO Janino, works deterministically both when `LOG_FORMAT` is set via env var (`System.getenv`) AND when `AppConfig` configures it via system property, and is directly unit-testable with Logback's `ListAppender` / `ByteArrayOutputStream`!
- **Alternatives considered:** Adding Janino for `<if>` in `logback.xml`. Rejected to avoid extra runtime compiler dependency and keep startup fast on Cloud Run.

### 3. Readiness Probe (`features/health/`)
- **Choice:**
  - `fun interface ReadinessCheck { suspend fun isReady(): Boolean }` in `features/health/domain/ReadinessCheck.kt` (or `features/health/ReadinessCheck.kt`).
  - Wired into `AppDependencies(config: AppConfig, json: Json, readinessCheck: ReadinessCheck)` with default `ReadinessCheck { true }` so local startup and existing tests work cleanly until `#286` injects Postgres `SELECT 1`.
  - `GET /health/ready` runs `withTimeoutOrNull(config.readinessTimeoutMs.toLong()) { readinessCheck.isReady() }` inside a `try/catch` (re-throwing `CancellationException` only when the parent coroutine was cancelled, not on timeout — `withTimeoutOrNull` cleanly returns `null` on timeout and cancels the check coroutine!).
  - Returns `200 OK` `HealthResponse(status = "ready")` when `true`; throws `ApiException(ErrorCode.SERVICE_UNAVAILABLE, detail = ...)` when `false`, timed out, or throwing an exception (logging the failure server-side with `correlationId`, never leaking internal DB error strings to the caller).
- **Alternatives considered:** Writing `ProblemDetails` inline inside `/health/ready`. Throwing `ApiException(ErrorCode.SERVICE_UNAVAILABLE)` routes through `StatusPages` so `Content-Type: application/problem+json`, `instance`, and `correlationId` are guaranteed identical across the entire service.

### 4. RFC 9457 Error Contract (`core/http/`)
- **Choice:**
  - `ErrorCode` enum with properties `httpStatus: HttpStatusCode`, `slug: String`, `title: String`, `retryable: Boolean`, and computed `type: String = "https://tempo.mandrecode.com/errors/$slug"`.
  - Full initial catalog: `INVALID_REQUEST` (400), `VALIDATION_FAILED` (422), `UNAUTHORIZED` (401), `FORBIDDEN` (403), `NOT_FOUND` (404), `CONFLICT` (409), `SYNC_CURSOR_EXPIRED` (410), `INBOX_NOT_SHAREABLE` (422), `RATE_LIMITED` (429, retryable=true), `INTERNAL_ERROR` (500, retryable=true), `SERVICE_UNAVAILABLE` (503, retryable=true).
  - `FieldError(val field: String, val message: String)` and `ProblemDetails` (`@Serializable`) with `type`, `title`, `status`, `detail`, `instance`, `code`, `retryable`, `correlationId`, and `errors: List<FieldError>? = null`.
  - `ApiException` open/sealed class carrying `errorCode: ErrorCode`, `detail: String`, `retryable: Boolean = errorCode.retryable`, `errors: List<FieldError>? = null`, `cause: Throwable? = null`.
  - `StatusPages` plugin installs handlers for:
    - `ApiException` -> responds with `errorCode.httpStatus`, `ContentType.Application.ProblemJson`, and `ProblemDetails`.
    - `BadRequestException` / `ContentTransformationException` -> `400` `INVALID_REQUEST` with safe detail (no internal parser stack/class names).
    - `Throwable` -> logs full exception via SLF4J (with `correlationId` in MDC), responds with `500` `INTERNAL_ERROR` (`retryable = true`) and generic safe detail `"An unexpected internal error occurred."`.
    - `status(HttpStatusCode.NotFound)` -> `404` `NOT_FOUND`.
    - `status(HttpStatusCode.MethodNotAllowed)` -> `405` `INVALID_REQUEST` (with `status = 405`, `title = "Method Not Allowed"`).
  - Helper `ApplicationCall.respondProblem(...)` serializes with `ContentType.Application.ProblemJson` (`application/problem+json`) using the shared `Json` instance (so `ContentNegotiation` or `respondText(..., ContentType.Application.ProblemJson)` always emits the exact media type even when `ContentNegotiation` is configured for `application/json`). Using `call.respondText(json.encodeToString(problem), ContentType.Application.ProblemJson, status)` guarantees `Content-Type: application/problem+json` unambiguously in Ktor without needing a second content-negotiation registration.

## Risks / Trade-offs

- **[`StatusPages` `status(NotFound)` vs explicit `ApiException(NOT_FOUND)`]** → In Ktor `StatusPages`, `status(HttpStatusCode.NotFound)` fires whenever a response has status 404 and has not yet been handled by an exception handler (or if not guarded). Guarding or letting `exception<ApiException>` respond directly works cleanly in Ktor 3 because `status(...)` only triggers when a route returns a status code without an already-sent body or via `OutgoingContent` without content. We will explicitly verify both an unmatched route (`404`) and a route throwing `ApiException(ErrorCode.NOT_FOUND, "Task not found")` in unit tests so custom `detail` is preserved!
- **[`CallId` rejection behavior in Ktor]** → In Ktor's `CallId` plugin, if `verify` returns `false`, Ktor throws `RejectedCallIdException` by default unless `retrieve` itself validates and returns `null` (which triggers `generate`)! To ensure invalid/malicious `X-Request-Id` headers cleanly fall back to a generated UUID instead of failing the request with 400, we will validate inside `retrieve { call -> call.request.headers[CORRELATION_ID_HEADER]?.takeIf(::isValidCorrelationId) }` and still set `verify(::isValidCorrelationId)` as defense-in-depth.
- **[`Json` serialization of `ProblemDetails` with `encodeDefaults = true`]** → Because `AppDependencies.default()` uses `encodeDefaults = true`, `errors: List<FieldError>? = null` would serialize `"errors": null` unless we configure `explicitNulls = false` on the `Json` instance (or on problem serialization). Setting `explicitNulls = false` (or omitting null `errors`) keeps `ProblemDetails` clean when `errors` is absent while still encoding non-null defaults like `retryable = false`. We will check `explicitNulls = false` in tests!
- **[`kotlinx-datetime` rule]** → Zero `java.time` imports anywhere in `:backend`; use `kotlin.time` / `kotlinx.datetime` as required.
