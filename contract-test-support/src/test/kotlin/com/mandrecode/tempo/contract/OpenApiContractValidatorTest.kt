package com.mandrecode.tempo.contract

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class OpenApiContractValidatorTest {
    private val validator = OpenApiContractValidator.loadDefault()

    private val validPullBody =
        """
        {
          "cursor": "eyJ2IjoxLCJzZXEiOjF9",
          "hasMore": false,
          "serverTime": "2026-07-21T10:05:00Z",
          "tombstoneRetentionDays": 180,
          "changes": [
            {
              "uid": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
              "entityType": "TASK",
              "version": 1,
              "deleted": false,
              "deletedAt": null,
              "updatedAt": 1784628280000,
              "payload": {
                "title": "Buy milk",
                "description": "",
                "isCompleted": false,
                "categoryUid": "550e8400-e29b-41d4-a716-446655440000",
                "periodicityInterval": 1,
                "rank": "a0",
                "spawnEpoch": 0,
                "createdAt": 1784628000000,
                "updatedAt": 1784628280000
              }
            }
          ],
          "memberships": []
        }
        """.trimIndent()

    @Test
    fun `renamed field fails naming the exact field path`() {
        val mutated = validPullBody.replace("\"tombstoneRetentionDays\"", "\"retentionDays\"")
        val result =
            validator.validateResponse(
                pathTemplate = "/v1/sync/pull",
                method = "GET",
                response =
                    HttpResponseSnapshot(
                        status = 200,
                        headers = mapOf("X-Request-Id" to "req-1", "Cache-Control" to "no-store"),
                        contentType = "application/json",
                        body = mutated,
                    ),
            )
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("tombstoneRetentionDays")
        assertThat(result.formatMessage()).contains("retentionDays")
    }

    @Test
    fun `missing required field inside narrowed TaskRecord fails pointing at payload field`() {
        val mutated = validPullBody.replace(""""rank": "a0",""", "")
        val result = validator.validateSchema("SyncPullResponse", mutated)
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("$.changes[0].payload.rank")
        assertThat(result.formatMessage()).contains("TaskRecord")
    }

    @Test
    fun `unexpected extra field isDefault in CategoryRecord is rejected`() {
        val categoryJson =
            """
            {
              "name": "Groceries",
              "sectionsEnabled": true,
              "rank": "a0",
              "isDefault": true,
              "createdAt": 1784628000000,
              "updatedAt": 1784628000000
            }
            """.trimIndent()
        val result = validator.validateSchema("CategoryRecord", categoryJson)
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("$.isDefault")
    }

    @Test
    fun `DELETE mutation carrying unexpected patch fails naming mutations patch`() {
        val pushJson =
            """
            {
              "idempotencyKey": "0195f3c2-7b41-7000-8000-000000000099",
              "mutations": [
                {
                  "uid": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
                  "entityType": "TASK_SECTION",
                  "operation": "DELETE",
                  "clientUpdatedAt": 1784628290000,
                  "patch": {}
                }
              ]
            }
            """.trimIndent()
        val result = validator.validateSchema("SyncPushRequest", pushJson)
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("$.mutations[0].patch")
    }

    @Test
    fun `wrong type and invalid enum in narrowed TaskPatch report exact paths`() {
        val pushJson =
            """
            {
              "idempotencyKey": "0195f3c2-7b41-7000-8000-000000000099",
              "mutations": [
                {
                  "uid": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
                  "entityType": "TASK",
                  "operation": "UPSERT",
                  "baseVersion": 1,
                  "clientUpdatedAt": 1784628290000,
                  "patch": {
                    "spawnEpoch": "zero",
                    "priority": "URGENT"
                  }
                }
              ]
            }
            """.trimIndent()
        val result = validator.validateSchema("SyncPushRequest", pushJson)
        assertThat(result.isValid).isFalse()
        val msg = result.formatMessage()
        assertThat(msg).contains("$.mutations[0].patch.spawnEpoch")
        assertThat(msg).contains("$.mutations[0].patch.priority")
    }

    @Test
    fun `missing Cache-Control and Retry-After headers fail naming each header`() {
        val pullMissingCache =
            validator.validateResponse(
                pathTemplate = "/v1/sync/pull",
                method = "GET",
                response =
                    HttpResponseSnapshot(
                        status = 200,
                        headers = mapOf("X-Request-Id" to "req-1"),
                        contentType = "application/json",
                        body = validPullBody,
                    ),
            )
        assertThat(pullMissingCache.isValid).isFalse()
        assertThat(pullMissingCache.formatMessage()).contains("header:Cache-Control")

        val rateLimitedBody =
            """
            {
              "type": "https://tempo.mandrecode.com/errors/rate-limited",
              "title": "Rate Limited",
              "status": 429,
              "detail": "Too many requests.",
              "instance": "/v1/sync/pull",
              "code": "RATE_LIMITED",
              "retryable": true,
              "correlationId": "req-429"
            }
            """.trimIndent()
        val missingRetryAfter =
            validator.validateResponse(
                pathTemplate = "/v1/sync/pull",
                method = "GET",
                response =
                    HttpResponseSnapshot(
                        status = 429,
                        headers = mapOf("X-Request-Id" to "req-429"),
                        contentType = "application/problem+json",
                        body = rateLimitedBody,
                    ),
            )
        assertThat(missingRetryAfter.isValid).isFalse()
        assertThat(missingRetryAfter.formatMessage()).contains("header:Retry-After")
    }

    @Test
    fun `ProblemDetails invariants catch wrong Content-Type, correlationId mismatch, and query string`() {
        val badProblem =
            """
            {
              "type": "https://tempo.mandrecode.com/errors/invalid-request",
              "title": "Invalid Request",
              "status": 400,
              "detail": "Bad query.",
              "instance": "/v1/sync/pull?secret=1",
              "code": "INVALID_REQUEST",
              "retryable": false,
              "correlationId": "other-id"
            }
            """.trimIndent()
        val result =
            validator.validateResponse(
                pathTemplate = "/v1/sync/pull",
                method = "GET",
                response =
                    HttpResponseSnapshot(
                        status = 400,
                        headers = mapOf("X-Request-Id" to "expected-id"),
                        contentType = "application/json",
                        body = badProblem,
                    ),
            )
        assertThat(result.isValid).isFalse()
        val msg = result.formatMessage()
        assertThat(msg).contains("header:Content-Type")
        assertThat(msg).contains("$.instance")
        assertThat(msg).contains("$.correlationId")
    }

    @Test
    fun `undeclared requestBody on POST v1 accounts is rejected`() {
        val result =
            validator.validateRequest(
                pathTemplate = "/v1/accounts",
                request =
                    HttpRequestSnapshot(
                        method = "POST",
                        path = "/v1/accounts",
                        contentType = "application/json",
                        body = "{}",
                    ),
            )
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("no requestBody")
    }

    @Test
    fun `invalid format values are rejected when format assertions are enabled`() {
        val badPull = validPullBody.replace("\"2026-07-21T10:05:00Z\"", "\"not-a-timestamp\"")
        val result = validator.validateSchema("SyncPullResponse", badPull)
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("$.serverTime")
    }
}
