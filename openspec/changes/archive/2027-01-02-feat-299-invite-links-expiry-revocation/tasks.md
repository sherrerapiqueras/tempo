# Tasks

## 1. Backend Configuration

- [x] 1.1 Extend `backend/src/main/kotlin/com/mandrecode/tempo/backend/core/config/AppConfig.kt` with fail-fast parsing, validation, and `toSafeSummary()` entries for `INVITE_BASE_URL`, `ANDROID_APP_LINKS_PACKAGE`, `ANDROID_APP_LINKS_SHA256_FINGERPRINTS`, and `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS`, and add optional pass-through for those variables in `.github/workflows/deploy-backend.yml` when GitHub `vars` are non-empty; verify with `AppConfigTest` cases covering local/testing/production defaults, HTTPS-only and no-userinfo/query/fragment enforcement, SHA-256 fingerprint validation, and secret redaction.

## 2. Database Migration (`V7`)

- [x] 2.1 Add `backend/src/main/resources/db/migration/V7__create_category_invites.sql` creating `category_invites` (Inbox CHECK, unique 64-char hex `token_hash`, `role IN ('EDITOR', 'VIEWER')`, nullable `created_by` FK `ON DELETE SET NULL`, `max_uses` `1..1000`, `use_count`, `revoked_at`, partial active index), owner-only `ENABLE` + `FORCE ROW LEVEL SECURITY`, and `tempo_app` DML grants; verify Flyway validates and migrates cleanly in PostgreSQL 17.
- [x] 2.2 Add narrow `SECURITY DEFINER` helpers in `V7__create_category_invites.sql` (`create_category_invite`, `list_category_invites`, `revoke_category_invite`, `preview_category_invite`, `redeem_category_invite`) pinned to `SET search_path = pg_catalog, public, pg_temp`, advisory-locked per `category_uid`, `REVOKE ALL FROM PUBLIC`, granted solely to `tempo_app`, and update `unshare_category_purge` and `cleanup_shared_categories_for_deleting_account` to purge `category_invites` on unshare/sole-member deletion and revoke departing owner active invites on ownership transfer; verify via `InvitePostgresIntegrationTest` against `postgres:17-alpine` as `NOBYPASSRLS` `tempo_app`.

## 3. Backend Invite Slice & Web Routes

- [x] 3.1 Add invite domain models, `InviteTokenCodec` (32-byte `SecureRandom` unpadded base64url + domain-separated HMAC-SHA256 keyed with `authTokenPepper`, redacted `toString()`), `InviteRepository`, and `InviteDtos` inside `backend/src/main/kotlin/com/mandrecode/tempo/backend/features/sharing/`; verify with `InviteTokenCodecTest` (entropy/length, domain separation, redaction, syntax validation).
- [x] 3.2 Implement `PostgresInviteRepository`, `InviteRateLimiters` (salted IP for `preview` and `GET /invite`, dual `accountId` + salted IP for `redeem`, `accountId` for owner `read`/`write`), and `InviteService` enforcing active device checks, anti-enumeration ordering, `Cache-Control: no-store`, and `inSystemTransaction` for preview; verify with `InviteServiceTest`.
- [x] 3.3 Implement `InviteRoutes` (`POST`/`GET` `/v1/categories/{categoryUid}/invites`, `DELETE /v1/categories/{categoryUid}/invites/{inviteId}`, `POST /v1/invites/preview`, `POST /v1/invites/redeem`) and `InviteWebRoutes` (`GET /invite` strict CSP/nonce fragment fallback HTML + `GET /.well-known/assetlinks.json`), and wire them in `AppDependencies.kt` and `core/http/Plugins.kt`; verify with `InviteRoutesTest` and `InviteWebRoutesTest` (headers, CSP, fragment JS, rate limits, `400`/`401`/`403`/`404`/`409`/`422`/`429` responses).

## 4. Backend Contract & Integration Tests

- [x] 4.1 Add `backend/src/test/kotlin/com/mandrecode/tempo/backend/contract/InviteRoutesContractTest.kt` validating all 5 invite endpoints and response/error DTOs against `api/openapi.yaml` using `BackendContractValidator`; verify `./gradlew :backend:test --tests '*InviteRoutesContractTest'` passes.
- [x] 4.2 Add `backend/src/test/kotlin/com/mandrecode/tempo/backend/features/sharing/InvitePostgresIntegrationTest.kt` covering `NOBYPASSRLS` isolation on `category_invites`, concurrent `maxUses = 1` redemption race, expiry, immediate revocation, tombstoned category invalidation, `409` without `use_count` increment (and `404` precedence over `409`), unshare invite purge, account-deletion sole-member purge, ownership-transfer invite revocation, and `sync/pull` visibility after redeem; verify `./gradlew :backend:test --tests '*InvitePostgresIntegrationTest'` passes.

## 5. Android Invite Domain & Data Layer

- [x] 5.1 Add pure-Kotlin invite domain models (`CategoryInviteModels.kt` with redacted token/`inviteUrl` `toString()`), `InviteLinkParser.kt` (fragment-only `https://`, debug `http://`, and `tempo://invite#<token>` parsing), `CategoryInviteRepository.kt`, and `CategoryInviteUseCases.kt` (default `EDITOR` / `604_800`s / `maxUses = 1` and local Inbox guard) under `app/src/main/java/com/mandrecode/tempo/features/sharing/domain/`; verify zero `android.*` imports and passing unit tests in `InviteLinkParserTest` and `CategoryInviteUseCasesTest`.
- [x] 5.2 Add `InviteDtos.kt`, `InviteApiClient.kt` (HTTPS enforcement in non-debug, blank `baseUrl` returns `Disabled`, unauthenticated `preview`, `BearerAuth` on the other 4 endpoints), and `CategoryInviteRepositoryImpl.kt` (gating by `FeatureFlag.CLOUD_ACCOUNT`, triggering `syncScheduler.requestImmediateSync()` post-redeem outside any Room transaction), and bind `CategoryInviteRepository` in `core/di/RepositoryModule.kt`; verify with `InviteClientContractTest` and `CategoryInviteRepositoryImplTest`.

## 6. Android Deep-Link Manifest & Handoff

- [x] 6.1 Configure `manifestPlaceholders["inviteLinkHost"]` and `BuildConfig.INVITE_LINK_HOST` in `app/build.gradle.kts`, and add the verified App Links (`https://${inviteLinkHost}/invite`, `android:autoVerify="true"`) and custom scheme (`tempo://invite`) intent filters on `MainActivity` in `app/src/main/AndroidManifest.xml`; verify manifest merge succeeds via `./gradlew :app:processDebugManifest`.
- [x] 6.2 Add in-memory-only `pendingInviteToken: StateFlow<String?>` (`setPendingInviteToken` / `consumePendingInviteToken`, never persisted in `SavedStateHandle`) to `app/src/main/java/com/mandrecode/tempo/core/ui/MainViewModel.kt`, and wire `MainActivity.handleIntent` to parse `ACTION_VIEW` invite URIs gated by `FeatureFlag.CLOUD_ACCOUNT`, clearing `intent.data` without logging tokens; verify with `MainViewModelInviteTest` confirming in-memory handoff, consumption, and absence from `SavedStateHandle`.

## 7. Cross-Stack Verification & Quality Gates

- [x] 7.1 Run `openspec validate feat-299-invite-links-expiry-revocation` and `npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml` and confirm zero errors.
- [x] 7.2 Run `./gradlew :backend:ktlintFormat && ./gradlew :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify` and confirm zero baseline violations, all tests green, and Kover coverage thresholds met.
- [x] 7.3 Run `./gradlew :app:ktlintFormat && ./gradlew :app:ktlintCheck :app:detekt :app:testDebugUnitTest :app:lintDebug` and confirm all checks and unit tests pass.

## Workflow follow-up

- Run the PR Review Loop against `main`, fix any findings, and push updates to `feat/299-invite-links-expiry-revocation`.
- Once implementation and verification pass, update this checklist and archive the change via `openspec-archive-change` in the same PR before the final CI run.
