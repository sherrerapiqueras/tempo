package com.mandrecode.tempo.core.data.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity.Companion.OPERATION_DELETE
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity.Companion.OPERATION_UPSERT
import com.mandrecode.tempo.features.tasks.data.repository.CategoryRepositoryImpl
import com.mandrecode.tempo.features.tasks.data.repository.TaskRepositoryImpl
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The pending-changes journal (#546), through the real repositories and triggers. */
@RunWith(AndroidJUnit4::class)
class MutationJournalTest {
    @get:Rule
    val databaseRule = InMemoryTempoDatabaseRule()

    private val database get() = databaseRule.database
    private val journal get() = database.pendingChangeDao()
    private lateinit var tasks: TaskRepositoryImpl
    private lateinit var categories: CategoryRepositoryImpl

    @Before
    fun setUp() {
        tasks = TaskRepositoryImpl(database.taskDao(), database, Dispatchers.IO)
        categories =
            CategoryRepositoryImpl(
                database.categoryDao(),
                database.taskDao(),
                database.taskSectionDao(),
                database,
                Dispatchers.IO,
            )
    }

    private suspend fun pendingFor(uid: String) = journal.getAll().filter { it.uid == uid }

    @Test
    fun creatingAndEditingARecordLeavesOneCoalescedUpsert() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val id = tasks.insertTask(Task(title = "Draft", description = "", categoryId = categoryId))
            repeat(5) { n -> tasks.updateTask(tasks.getTaskById(id)!!.copy(title = "Draft $n")) }
            val uid = tasks.getTaskById(id)!!.uid

            val pending = pendingFor(uid)

            assertThat(pending).hasSize(1)
            assertThat(pending.single().operation).isEqualTo(OPERATION_UPSERT)
            assertThat(pending.single().entityType).isEqualTo("tasks")
        }

    @Test
    fun deletingTurnsTheChangeIntoADelete_andUndoBackIntoAnUpsert() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val id = tasks.insertTask(Task(title = "Gone", description = "", categoryId = categoryId))
            val uid = tasks.getTaskById(id)!!.uid

            val snapshot = tasks.deleteTaskWithSnapshot(id)
            assertThat(pendingFor(uid).single().operation).isEqualTo(OPERATION_DELETE)

            tasks.restoreDeletedTasks(snapshot)
            assertThat(pendingFor(uid).single().operation).isEqualTo(OPERATION_UPSERT)
        }

    @Test
    fun deletingACategoryJournalsADeleteForItAndEachOfItsTasks() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val taskUids =
                List(2) {
                    val id = tasks.insertTask(Task(title = "T$it", description = "", categoryId = categoryId))
                    tasks.getTaskById(id)!!.uid
                }
            val category = categories.getCategoryById(categoryId)!!

            categories.deleteCategoryWithSnapshot(category)

            val deletes = journal.getAll().filter { it.operation == OPERATION_DELETE }.map { it.uid }
            assertThat(deletes).containsExactlyElementsIn(taskUids + category.uid)
        }

    @Test
    fun changesAreReadInTheOrderTheRecordsLastChanged() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val a = tasks.insertTask(Task(title = "A", description = "", categoryId = categoryId))
            val b = tasks.insertTask(Task(title = "B", description = "", categoryId = categoryId))
            tasks.updateTask(tasks.getTaskById(a)!!.copy(title = "A2"))

            val order = journal.getAll().filter { it.entityType == "tasks" }.map { it.uid }

            assertThat(order).containsExactly(tasks.getTaskById(b)!!.uid, tasks.getTaskById(a)!!.uid).inOrder()
        }

    @Test
    fun acknowledgingRemovesTheChange_unlessTheRecordChangedAgainSinceItWasRead() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val quiet = tasks.insertTask(Task(title = "Quiet", description = "", categoryId = categoryId))
            val busy = tasks.insertTask(Task(title = "Busy", description = "", categoryId = categoryId))
            val quietUid = tasks.getTaskById(quiet)!!.uid
            val busyUid = tasks.getTaskById(busy)!!.uid
            val read = journal.getAll().associateBy { it.uid }

            // Edited while the read changes were "being uploaded".
            tasks.updateTask(tasks.getTaskById(busy)!!.copy(title = "Busy again"))

            assertThat(journal.acknowledge(quietUid, "tasks", read.getValue(quietUid).seq)).isEqualTo(1)
            assertThat(journal.acknowledge(busyUid, "tasks", read.getValue(busyUid).seq)).isEqualTo(0)
            assertThat(pendingFor(quietUid)).isEmpty()
            assertThat(pendingFor(busyUid)).hasSize(1)
        }

    @Test
    fun acknowledgingWithDifferentEntityTypeLeavesOtherRowPending() =
        runTest {
            val db = database.openHelper.writableDatabase
            val uid = "0195a1b2-c3d4-7e5f-8a6b-0000000000cc"
            db.execSQL("INSERT INTO categories (id, name, isDefault, rank, uid) VALUES (51, 'C', 0, 'a0', '$uid')")
            db.execSQL("INSERT INTO task_sections (id, categoryId, name, rank, uid) VALUES (61, 51, 'S', 'a0', '$uid')")
            val byType = pendingFor(uid).associateBy { it.entityType }

            assertThat(journal.acknowledge(uid, "categories", byType.getValue("task_sections").seq)).isEqualTo(0)
            assertThat(journal.acknowledge(uid, "task_sections", byType.getValue("task_sections").seq)).isEqualTo(1)
            assertThat(pendingFor(uid).map { it.entityType }).containsExactly("categories")
        }

    @Test
    fun syncApplyGuardSuppressesJournalWritesUntilDisabled() =
        runTest {
            val guardDao = database.syncApplyGuardDao()
            guardDao.enable()
            val categoryId = categories.insertCategory(Category(name = "Remote"))
            val taskId = tasks.insertTask(Task(title = "Pulled", description = "", categoryId = categoryId))
            assertThat(journal.getAll()).isEmpty()

            tasks.updateTask(tasks.getTaskById(taskId)!!.copy(title = "Merged"))
            assertThat(journal.getAll()).isEmpty()

            guardDao.disable()
            tasks.updateTask(tasks.getTaskById(taskId)!!.copy(title = "Local edit"))
            assertThat(journal.getAll().map { it.operation }).containsExactly(OPERATION_UPSERT)
        }

    @Test
    fun aUidSharedByTwoKindsKeepsOnePendingChangePerKind() =
        runTest {
            val db = database.openHelper.writableDatabase
            val uid = "0195a1b2-c3d4-7e5f-8a6b-0000000000bb"
            db.execSQL("INSERT INTO categories (id, name, isDefault, rank, uid) VALUES (50, 'C', 0, 'a0', '$uid')")
            db.execSQL("INSERT INTO task_sections (id, categoryId, name, rank, uid) VALUES (60, 50, 'S', 'a0', '$uid')")
            db.execSQL("DELETE FROM task_sections WHERE id = 60")

            val pending = pendingFor(uid).associate { it.entityType to it.operation }

            assertThat(pending).containsExactly("categories", OPERATION_UPSERT, "task_sections", OPERATION_DELETE)
        }

    @Test
    fun oneEditTakesOneSequenceNumber() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val id = tasks.insertTask(Task(title = "Draft", description = "", categoryId = categoryId))
            val uid = tasks.getTaskById(id)!!.uid
            val before = pendingFor(uid).single().seq

            tasks.updateTask(tasks.getTaskById(id)!!.copy(title = "Edited"))

            // Without the guard the stamp trigger's nested update journals the edit a second time.
            assertThat(pendingFor(uid).single().seq).isEqualTo(before + 1)
        }

    /** A minimal row for each identity table, and a column to edit on it. */
    private val rowsByTable =
        mapOf(
            "categories" to ("INSERT INTO categories (id, name, isDefault, rank) VALUES (900, 'C', 0, 'a0')" to "name = 'C2'"),
            "tasks" to (
                "INSERT INTO tasks (id, title, description, isCompleted, categoryId, periodicityInterval, rank) " +
                    "VALUES (900, 'T', '', 0, 900, 1, 'a0')" to "title = 'T2'"
            ),
            "task_sections" to ("INSERT INTO task_sections (id, categoryId, name, rank) VALUES (900, 900, 'S', 'a0')" to "name = 'S2'"),
            "habits" to (
                "INSERT INTO habits (id, title, description, isCompleted, habitType, createdDate, completionHistory) " +
                    "VALUES (900, 'H', '', 0, 'BUILD', '2026-01-01T08:00', '')" to "title = 'H2'"
            ),
            "habit_chains" to (
                "INSERT INTO habit_chains (id, title, description, createdDate, completionHistory) " +
                    "VALUES (900, 'Ch', '', '2026-01-01T08:00', '')" to "title = 'Ch2'"
            ),
            "task_attachments" to (
                "INSERT INTO task_attachments (id, taskId, displayName, mimeType, sizeBytes, storedName) " +
                    "VALUES (900, 900, 'a.pdf', NULL, 1, 's900')" to "displayName = 'b.pdf'"
            ),
            "focus_sessions" to (
                "INSERT INTO focus_sessions (id, title, focusMinutes, breakMinutes, rounds, lastUsedAt) " +
                    "VALUES (900, 'F', 25, 5, 1, 0)" to "title = 'F2'"
            ),
        )

    private fun uidOf(table: String): String =
        database.openHelper.writableDatabase.query("SELECT uid FROM `$table` WHERE id = 900").use {
            it.moveToFirst()
            it.getString(0)
        }

    @Test
    fun everyIdentityTableJournalsInsertUpdateAndDelete() =
        runTest {
            assertThat(rowsByTable.keys).containsExactlyElementsIn(EntityIdentitySchema.TABLES)
            val db = database.openHelper.writableDatabase
            rowsByTable.forEach { (table, sql) ->
                val (insert, edit) = sql
                db.execSQL(insert)
                val uid = uidOf(table)
                assertThat(pendingFor(uid).map { it.entityType to it.operation })
                    .containsExactly(table to OPERATION_UPSERT)

                val afterInsert = pendingFor(uid).single().seq
                db.execSQL("UPDATE `$table` SET $edit WHERE id = 900")
                assertThat(pendingFor(uid).single().seq).isGreaterThan(afterInsert)

                db.execSQL("DELETE FROM `$table` WHERE id = 900")
                assertThat(pendingFor(uid).map { it.entityType to it.operation })
                    .containsExactly(table to OPERATION_DELETE)
            }
        }

    @Test
    fun bulkQueryUpdatesJournalEveryRowTheyTouch() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val ids = List(3) { tasks.insertTask(Task(title = "T$it", description = "", categoryId = categoryId)) }
            val before = ids.associate { tasks.getTaskById(it)!!.uid to pendingFor(tasks.getTaskById(it)!!.uid).single().seq }

            database.openHelper.writableDatabase.execSQL("UPDATE tasks SET rank = rank || 'z'")

            before.forEach { (uid, seq) -> assertThat(pendingFor(uid).single().seq).isGreaterThan(seq) }
        }

    @Test
    fun singleRowRankUpdateJournalsOnlyTheMovedTask() =
        runTest {
            val categoryId = categories.insertCategory(Category(name = "Work"))
            val idA = tasks.insertTask(Task(title = "A", description = "", categoryId = categoryId, rank = "a0"))
            val idB = tasks.insertTask(Task(title = "B", description = "", categoryId = categoryId, rank = "a1"))
            val idC = tasks.insertTask(Task(title = "C", description = "", categoryId = categoryId, rank = "a2"))
            val uidA = tasks.getTaskById(idA)!!.uid
            val uidB = tasks.getTaskById(idB)!!.uid
            val uidC = tasks.getTaskById(idC)!!.uid
            val seqBefore = listOf(uidA, uidB, uidC).associateWith { pendingFor(it).single().seq }

            database.taskDao().updateTaskRank(idC, "a0V")

            val changed =
                listOf(uidA, uidB, uidC).filter { uid ->
                    pendingFor(uid).single().seq > seqBefore.getValue(uid)
                }
            assertThat(changed).containsExactly(uidC)
        }

    @Test
    fun cleanupPathsJournalTheirDeletes() =
        runTest {
            val db = database.openHelper.writableDatabase
            // An attachment whose task is gone is swept when the database opens.
            db.execSQL(rowsByTable.getValue("task_attachments").first)
            val attachmentUid = uidOf("task_attachments")
            TempoDatabase.OrphanedAttachmentRowsCallback.onOpen(db)
            assertThat(pendingFor(attachmentUid).single().operation).isEqualTo(OPERATION_DELETE)

            // Saved sessions past the recent few are trimmed.
            db.execSQL(rowsByTable.getValue("focus_sessions").first)
            val sessionUid = uidOf("focus_sessions")
            database.savedSessionDao().trimTo(0)
            assertThat(pendingFor(sessionUid).single().operation).isEqualTo(OPERATION_DELETE)
        }
}
