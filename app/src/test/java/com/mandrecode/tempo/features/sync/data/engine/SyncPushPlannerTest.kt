package com.mandrecode.tempo.features.sync.data.engine

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.entity.TombstoneEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sync.data.diff.CategorySnapshot
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import org.junit.Test

class SyncPushPlannerTest {
    private val planner = SyncPushPlanner()
    private val inbox = CategoryEntity(id = 1, name = "Inbox", isDefault = true, uid = DEFAULT_INBOX_UID, rank = "a0")
    private val localCat = CategoryEntity(id = 2, name = "Private", uid = "cat-local", rank = "a1")
    private val ownerCat =
        CategoryEntity(id = 3, name = "Shared", uid = "cat-owner", rank = "a2", createdAt = 10, updatedAt = 20)
    private val viewerCat =
        CategoryEntity(id = 4, name = "ReadOnly", uid = "cat-viewer", rank = "a3", createdAt = 10, updatedAt = 20)

    private fun pending(
        seq: Long,
        uid: String,
        table: String,
        op: String = "upsert",
        at: Long = 1L,
    ) = PendingChangeEntity(seq = seq, uid = uid, entityType = table, operation = op, changedAt = at)

    private fun task(
        id: Long,
        uid: String,
        categoryId: Long,
        parentId: Long? = null,
        sectionId: Long? = null,
        updatedAt: Long = 20L,
    ) = TaskEntity(
        id = id,
        title = uid,
        description = "",
        categoryId = categoryId,
        parentTaskId = parentId,
        sectionId = sectionId,
        uid = uid,
        rank = "a0",
        createdAt = 10L,
        updatedAt = updatedAt,
    )

    private fun member(
        uid: String,
        role: String = "OWNER",
    ) = SyncedCategoryMembershipEntity(uid, role, "2026-01-01T00:00:00Z")

    @Test
    fun givenMixedPendingChanges_whenPlanned_thenFiltersNonV2InboxUnsharedAndViewer() {
        val state =
            PushPlanningState(
                pendingChanges =
                    listOf(
                        pending(1, "hab-1", "habits"),
                        pending(2, DEFAULT_INBOX_UID, "categories"),
                        pending(3, "cat-local", "categories"),
                        pending(4, "task-local", "tasks"),
                        pending(5, "task-inbox", "tasks"),
                        pending(6, "task-viewer", "tasks"),
                        pending(7, "task-shared", "tasks"),
                        pending(8, "unsynced-gone", "tasks", op = "delete"),
                    ),
                memberships = listOf(member("cat-owner"), member("cat-viewer", "VIEWER")),
                syncedRecords = emptyList(),
                tombstones = emptyList(),
                categories = listOf(inbox, localCat, ownerCat, viewerCat),
                sections = emptyList(),
                tasks =
                    listOf(
                        task(10, "task-shared", 3),
                        task(11, "task-local", 2),
                        task(12, "task-inbox", 1),
                        task(13, "task-viewer", 4),
                    ),
            )

        val plan = planner.plan(state)

        assertThat(plan.mutations.map { it.mutation.uid }).containsExactly("task-shared")
        assertThat(
            plan.mutations
                .single()
                .mutation.baseVersion,
        ).isEqualTo(0L)
        assertThat(plan.skippedEntries.map { it.uid }).containsExactly(
            "hab-1",
            DEFAULT_INBOX_UID,
            "cat-local",
            "task-local",
            "task-inbox",
            "task-viewer",
            "unsynced-gone",
        )
    }

    @Test
    fun givenSyncedTaskMovedToUnsharedCategory_whenPlanned_thenEmitsDeletesForTaskAndSyncedSubtask() {
        val parent = task(20, "t-parent", 2, updatedAt = 50L)
        val child = task(21, "t-child", 2, parentId = 20, updatedAt = 40L)
        val unsyncedChild = task(22, "t-local-sub", 2, parentId = 20, updatedAt = 40L)
        val snap = TaskSnapshot.fromEntity(parent, "cat-owner", null, null, null)
        val snapJson = SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), snap)
        val plan =
            planner.plan(
                PushPlanningState(
                    pendingChanges = listOf(pending(1, "t-parent", "tasks", at = 50L)),
                    memberships = listOf(member("cat-owner")),
                    syncedRecords =
                        listOf(
                            SyncedRecordEntity("t-parent", "tasks", 3L, snapJson, 10L),
                            SyncedRecordEntity("t-child", "tasks", 2L, snapJson, 10L),
                        ),
                    tombstones = emptyList(),
                    categories = listOf(inbox, localCat, ownerCat),
                    sections = emptyList(),
                    tasks = listOf(parent, child, unsyncedChild),
                ),
            )

        assertThat(plan.mutations.map { it.mutation.uid to it.mutation.operation }).containsExactly(
            "t-parent" to SyncPushOperationDto.DELETE,
            "t-child" to SyncPushOperationDto.DELETE,
        )
    }

    @Test
    fun givenSyncedDeleteAndDependencyHierarchy_whenPlanned_thenOrdersCategorySectionParentChildDelete() {
        val section =
            TaskSectionEntity(
                id = 30,
                categoryId = 3,
                name = "Now",
                uid = "sec-1",
                rank = "a0",
                createdAt = 1,
                updatedAt = 2,
            )
        val catSnap =
            SyncJson.SNAPSHOT.encodeToString(
                CategorySnapshot.serializer(),
                CategorySnapshot.fromEntity(ownerCat.copy(name = "Old")),
            )
        val plan =
            planner.plan(
                PushPlanningState(
                    pendingChanges =
                        listOf(
                            pending(1, "t-gone", "tasks", op = "delete", at = 10),
                            pending(2, "t-child", "tasks", at = 11),
                            pending(3, "t-parent", "tasks", at = 12),
                            pending(4, "sec-1", "task_sections", at = 13),
                            pending(5, "cat-owner", "categories", at = 14),
                        ),
                    memberships = listOf(member("cat-owner")),
                    syncedRecords =
                        listOf(
                            SyncedRecordEntity("cat-owner", "categories", 5L, catSnap, 1L),
                            SyncedRecordEntity("t-gone", "tasks", 2L, "{}", 1L),
                        ),
                    tombstones = listOf(TombstoneEntity("t-gone", "tasks", deletedAt = 999L)),
                    categories = listOf(inbox, ownerCat),
                    sections = listOf(section),
                    tasks = listOf(task(31, "t-parent", 3, sectionId = 30), task(32, "t-child", 3, parentId = 31)),
                ),
            )

        assertThat(plan.mutations.map { it.mutation.uid })
            .containsExactly("cat-owner", "sec-1", "t-parent", "t-child", "t-gone")
            .inOrder()
        assertThat(
            plan.mutations
                .last()
                .mutation.clientUpdatedAt,
        ).isEqualTo(999L)
    }

    @Test
    fun givenUnchangedSyncedCategory_whenPlanned_thenSkipsZeroDiff() {
        val catSnap =
            SyncJson.SNAPSHOT.encodeToString(
                CategorySnapshot.serializer(),
                CategorySnapshot.fromEntity(ownerCat),
            )
        val plan =
            planner.plan(
                PushPlanningState(
                    pendingChanges = listOf(pending(1, "cat-owner", "categories")),
                    memberships = listOf(member("cat-owner")),
                    syncedRecords = listOf(SyncedRecordEntity("cat-owner", "categories", 5L, catSnap, 1L)),
                    tombstones = emptyList(),
                    categories = listOf(ownerCat),
                    sections = emptyList(),
                    tasks = emptyList(),
                ),
            )

        assertThat(plan.mutations).isEmpty()
        assertThat(plan.skippedEntries.map { it.uid }).containsExactly("cat-owner")
    }

    @Test
    fun givenSectionScenarios_whenPlanned_thenHandlesCreateViewerAndScopeRemoval() {
        val ownerSec = TaskSectionEntity(id = 40, categoryId = 3, name = "S1", uid = "sec-own", rank = "a0")
        val viewerSec = TaskSectionEntity(id = 41, categoryId = 4, name = "S2", uid = "sec-view", rank = "a0")
        val privSynced = TaskSectionEntity(id = 42, categoryId = 2, name = "S3", uid = "sec-priv-s", rank = "a0")
        val privLocal = TaskSectionEntity(id = 43, categoryId = 2, name = "S4", uid = "sec-priv-l", rank = "a0")
        val state =
            PushPlanningState(
                pendingChanges =
                    listOf(
                        pending(1, "sec-own", "task_sections"),
                        pending(2, "sec-view", "task_sections"),
                        pending(3, "sec-priv-s", "task_sections"),
                        pending(4, "sec-priv-l", "task_sections"),
                        pending(5, "cat-gone", "categories"),
                        pending(6, "t-no-tomb", "tasks", op = "delete", at = 77L),
                        pending(7, "t-weird", "tasks", op = "unknown"),
                    ),
                memberships = listOf(member("cat-owner"), member("cat-viewer", "VIEWER")),
                syncedRecords =
                    listOf(
                        SyncedRecordEntity("sec-priv-s", "task_sections", 2L, "{}", 1L),
                        SyncedRecordEntity("t-no-tomb", "tasks", 4L, "{}", 1L),
                    ),
                tombstones = emptyList(),
                categories = listOf(inbox, localCat, ownerCat, viewerCat),
                sections = listOf(ownerSec, viewerSec, privSynced, privLocal),
                tasks = emptyList(),
            )

        val plan = planner.plan(state)

        assertThat(plan.mutations.map { it.mutation.uid to it.mutation.operation })
            .containsExactly(
                "sec-own" to SyncPushOperationDto.UPSERT,
                "sec-priv-s" to SyncPushOperationDto.DELETE,
                "t-no-tomb" to SyncPushOperationDto.DELETE,
            )
        assertThat(
            plan.mutations
                .last()
                .mutation.clientUpdatedAt,
        ).isEqualTo(77L)
        assertThat(plan.skippedEntries.map { it.uid })
            .containsExactly("cat-gone", "sec-view", "sec-priv-l", "t-weird")
    }

    @Test
    fun givenPendingSubtaskUpsertAndParentMovedPrivate_whenPlannedInEitherOrder_thenDeletesBoth() {
        val parent = task(20, "t-parent", 2, updatedAt = 50L)
        val childStillShared = task(21, "t-child", 3, parentId = 20, updatedAt = 40L)
        val sharedSnap =
            SyncJson.SNAPSHOT.encodeToString(
                TaskSnapshot.serializer(),
                TaskSnapshot.fromEntity(parent, "cat-owner", null, null, null),
            )
        val synced =
            listOf(
                SyncedRecordEntity("t-parent", "tasks", 3L, sharedSnap, 10L),
                SyncedRecordEntity("t-child", "tasks", 2L, sharedSnap, 10L),
            )
        val orders =
            listOf(
                listOf(pending(1, "t-child", "tasks"), pending(2, "t-parent", "tasks")),
                listOf(pending(1, "t-parent", "tasks"), pending(2, "t-child", "tasks")),
            )

        orders.forEach { pendingList ->
            val plan =
                planner.plan(
                    PushPlanningState(
                        pendingChanges = pendingList,
                        memberships = listOf(member("cat-owner")),
                        syncedRecords = synced,
                        tombstones = emptyList(),
                        categories = listOf(inbox, localCat, ownerCat),
                        sections = emptyList(),
                        tasks = listOf(parent, childStillShared),
                    ),
                )
            assertThat(plan.mutations.map { it.mutation.uid to it.mutation.operation }).containsExactly(
                "t-parent" to SyncPushOperationDto.DELETE,
                "t-child" to SyncPushOperationDto.DELETE,
            )
        }
    }

    @Test
    fun givenOrphanUpsertAndViewerDelete_whenPlanned_thenDeletesSyncedOrphanAndSkipsViewerDelete() {
        val viewerTask = task(50, "t-view", 4, updatedAt = 30L)
        val viewerSnap =
            SyncJson.SNAPSHOT.encodeToString(
                TaskSnapshot.serializer(),
                TaskSnapshot.fromEntity(viewerTask, "cat-viewer", null, null, null),
            )
        val plan =
            planner.plan(
                PushPlanningState(
                    pendingChanges =
                        listOf(
                            pending(1, "t-orphan-synced", "tasks", op = "upsert", at = 80L),
                            pending(2, "t-orphan-local", "tasks", op = "upsert", at = 81L),
                            pending(3, "t-view", "tasks", op = "delete", at = 82L),
                        ),
                    memberships = listOf(member("cat-viewer", "VIEWER")),
                    syncedRecords =
                        listOf(
                            SyncedRecordEntity("t-orphan-synced", "tasks", 3L, "{}", 10L),
                            SyncedRecordEntity("t-view", "tasks", 2L, viewerSnap, 10L),
                        ),
                    tombstones = emptyList(),
                    categories = listOf(inbox, viewerCat),
                    sections = emptyList(),
                    tasks = emptyList(),
                ),
            )

        assertThat(plan.mutations.map { it.mutation.uid to it.mutation.operation })
            .containsExactly("t-orphan-synced" to SyncPushOperationDto.DELETE)
        assertThat(plan.skippedEntries.map { it.uid }).containsExactly("t-orphan-local", "t-view")
    }
}
