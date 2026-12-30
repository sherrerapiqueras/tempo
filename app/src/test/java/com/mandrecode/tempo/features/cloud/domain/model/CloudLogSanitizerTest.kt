package com.mandrecode.tempo.features.cloud.domain.model

import com.google.common.truth.Truth.assertThat
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import kotlin.time.Instant

class CloudLogSanitizerTest {
    @Test
    fun givenPathWithQueryUuidAndDeviceId_whenSanitized_thenStripsAndRedacts() {
        assertThat(CloudLogSanitizer.sanitizePath("/v1/sync/pull?cursor=abc&limit=50"))
            .isEqualTo("/v1/sync/pull")
        assertThat(CloudLogSanitizer.sanitizePath("/v1/account/devices/99999999-8888-7777-6666-555555555555"))
            .isEqualTo("/v1/account/devices/{id}")
        assertThat(CloudLogSanitizer.sanitizePath("v1/account#frag"))
            .isEqualTo("/v1/account")
    }

    @Test
    fun givenSensitiveMessage_whenSanitized_thenRedactsTokensEmailsAndSecrets() {
        val raw =
            "fail\nAuthorization: Bearer super_secret_token " +
                "jwt=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcDEF123 " +
                "email user@example.com token=myTok123"
        val clean = CloudLogSanitizer.sanitizeLogMessage(raw)

        assertThat(clean).doesNotContain("\n")
        assertThat(clean).doesNotContain("super_secret_token")
        assertThat(clean).doesNotContain("eyJhbGciOiJIUzI1NiJ9")
        assertThat(clean).doesNotContain("user@example.com")
        assertThat(clean).doesNotContain("myTok123")
        assertThat(clean).contains("[REDACTED]")
        assertThat(clean).contains("[REDACTED_EMAIL]")
    }

    @Test
    fun givenKnownEndpoints_whenClassified_thenMapsOperationAndDirection() {
        assertThat(CloudLogSanitizer.classifyOperation("POST", "/v1/accounts"))
            .isEqualTo(CloudOperationType.CREATE_ACCOUNT to CloudActivityDirection.OUTBOUND)
        assertThat(CloudLogSanitizer.classifyOperation("GET", "/v1/sync/pull"))
            .isEqualTo(CloudOperationType.SYNC_PULL to CloudActivityDirection.INBOUND)
        assertThat(CloudLogSanitizer.classifyOperation("POST", "/v1/sync/push"))
            .isEqualTo(CloudOperationType.SYNC_PUSH to CloudActivityDirection.OUTBOUND)
        assertThat(CloudLogSanitizer.classifyOperation("DELETE", "/v1/account/devices/{id}"))
            .isEqualTo(CloudOperationType.REVOKE_DEVICE to CloudActivityDirection.OUTBOUND)
        assertThat(CloudLogSanitizer.classifyOperation("GET", "/v1/unknown"))
            .isEqualTo(CloudOperationType.OTHER to CloudActivityDirection.INBOUND)
    }

    @Test
    fun givenCorrelationId_whenSanitized_thenEnforcesSafeAllowlist() {
        assertThat(CloudLogSanitizer.sanitizeCorrelationId("req_123.abc-9")).isEqualTo("req_123.abc-9")
        assertThat(CloudLogSanitizer.sanitizeCorrelationId("bad\nheader")).isNull()
        assertThat(CloudLogSanitizer.sanitizeCorrelationId("a".repeat(65))).isNull()
    }

    @Test
    fun givenSnapshot_whenFormattedForExport_thenOutputsChronologicalSanitizedLines() {
        val t1 = Instant.parse("2026-12-30T10:00:00Z")
        val t2 = Instant.parse("2026-12-30T10:01:00Z")
        val snapshot =
            CloudActivitySnapshot(
                networkEntries =
                    persistentListOf(
                        CloudNetworkActivityEntry(
                            id = "n1",
                            timestamp = t2,
                            operation = CloudOperationType.SYNC_PULL,
                            direction = CloudActivityDirection.INBOUND,
                            method = "GET",
                            sanitizedPath = "/v1/sync/pull",
                            statusCode = 200,
                            outcome = CloudRequestOutcome.SUCCESS,
                            durationMs = 45,
                            requestBytes = null,
                            responseBytes = 128,
                            correlationId = "cid-1",
                            errorSummary = null,
                        ),
                    ),
                appLogs =
                    persistentListOf(
                        CloudAppLogEntry(
                            id = "a1",
                            timestamp = t1,
                            level = CloudLogLevel.INFO,
                            tag = "SyncEngine",
                            message = "Sync started",
                        ),
                    ),
            )

        val exported = CloudLogSanitizer.formatRawLogExport(snapshot)
        assertThat(exported.lines()).hasSize(2)
        assertThat(exported.lines()[0]).contains("[APP/INFO] SyncEngine: Sync started")
        assertThat(exported.lines()[1]).contains("[HTTP] GET /v1/sync/pull -> 200 (45ms) res=128B cid=cid-1")
    }

    @Test
    fun givenQuotedAndSnakeCaseSecretsBasicAuthAndUuids_whenSanitized_thenRedactsAll() {
        val raw =
            """{"access_token":"accSec99","refresh_token":"refSec88","api_key":"keySec77"} """ +
                "Basic dXNlcjpwYXNz account=99999999-8888-7777-6666-555555555555"
        val clean = CloudLogSanitizer.sanitizeLogMessage(raw)

        assertThat(clean).doesNotContain("accSec99")
        assertThat(clean).doesNotContain("refSec88")
        assertThat(clean).doesNotContain("keySec77")
        assertThat(clean).doesNotContain("dXNlcjpwYXNz")
        assertThat(clean).doesNotContain("99999999-8888-7777-6666-555555555555")
        assertThat(clean).contains("Basic [REDACTED]")
        assertThat(clean).contains("[REDACTED_ID]")
        assertThat(CloudLogSanitizer.sanitizePath("/v1/account/devices/abc-123/sessions"))
            .isEqualTo("/v1/account/devices/{id}/sessions")
    }

    @Test
    fun givenNetworkAndAppEntries_whenFormattedIndividually_thenMatchesRawExportFormat() {
        val t = Instant.parse("2026-12-30T10:00:00Z")
        val net =
            CloudNetworkActivityEntry(
                id = "n1",
                timestamp = t,
                operation = CloudOperationType.SYNC_PUSH,
                direction = CloudActivityDirection.OUTBOUND,
                method = "POST",
                sanitizedPath = "/v1/sync/push",
                statusCode = 200,
                outcome = CloudRequestOutcome.SUCCESS,
                durationMs = 30,
                requestBytes = 64,
                responseBytes = 32,
                correlationId = "cid-2",
                errorSummary = null,
            )
        val app =
            CloudAppLogEntry(
                id = "a1",
                timestamp = t,
                level = CloudLogLevel.WARN,
                tag = "SyncEngine",
                message = "Retry scheduled",
            )

        assertThat(CloudLogSanitizer.formatNetworkEntryLine(net))
            .isEqualTo("2026-12-30T10:00:00Z [HTTP] POST /v1/sync/push -> 200 (30ms) req=64B res=32B cid=cid-2")
        assertThat(CloudLogSanitizer.formatAppLogLine(app))
            .isEqualTo("2026-12-30T10:00:00Z [APP/WARN] SyncEngine: Retry scheduled")
    }
}
