package com.mandrecode.tempo.backend.features.sync.dto

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOperation
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class SyncDtosTest {
    private val json = AppDependencies.defaultJson()

    @Test
    fun `SyncPushRequest decodes OpenAPI discriminated UPSERT and DELETE mutations`() {
        val raw =
            """
            {
              "idempotencyKey": "0195f3c2-7b41-7000-8000-000000000099",
              "cursor": "eyJ2IjoxfQ.sig",
              "mutations": [
                {
                  "uid": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
                  "entityType": "TASK",
                  "operation": "UPSERT",
                  "baseVersion": 2,
                  "clientUpdatedAt": 1784628280000,
                  "patch": {
                    "title": "Buy oat milk",
                    "sectionUid": null
                  }
                },
                {
                  "uid": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
                  "entityType": "TASK_SECTION",
                  "operation": "DELETE",
                  "clientUpdatedAt": 1784628290000
                }
              ]
            }
            """.trimIndent()

        val decoded = json.decodeFromString(SyncPushRequestDto.serializer(), raw)
        assertThat(decoded.idempotencyKey).isEqualTo("0195f3c2-7b41-7000-8000-000000000099")
        assertThat(decoded.mutations).hasSize(2)

        val upsert = decoded.mutations[0]
        assertThat(upsert.entityType).isEqualTo(SyncEntityType.TASK)
        assertThat(upsert.operation).isEqualTo(SyncPushOperation.UPSERT)
        assertThat(upsert.baseVersion).isEqualTo(2L)
        assertThat(
            upsert.patch
                ?.get("title")
                ?.jsonPrimitive
                ?.content,
        ).isEqualTo("Buy oat milk")
        assertThat(upsert.patch?.containsKey("sectionUid")).isTrue()
        assertThat(upsert.patch?.get("sectionUid")).isEqualTo(JsonNull)

        val delete = decoded.mutations[1]
        assertThat(delete.entityType).isEqualTo(SyncEntityType.TASK_SECTION)
        assertThat(delete.operation).isEqualTo(SyncPushOperation.DELETE)
        assertThat(delete.baseVersion).isNull()
        assertThat(delete.patch).isNull()
    }

    @Test
    fun `SyncPullResponse serializes default tombstoneRetentionDays`() {
        val response =
            SyncPullResponseDto(
                cursor = "cur.sig",
                hasMore = false,
                serverTime = "2026-07-21T10:05:00Z",
                changes = emptyList(),
                memberships = emptyList(),
            )
        val encoded = json.encodeToString(SyncPullResponseDto.serializer(), response)
        assertThat(encoded).contains("\"tombstoneRetentionDays\":180")
        assertThat(encoded).contains("\"hasMore\":false")
    }
}
