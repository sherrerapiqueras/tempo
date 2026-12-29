package com.mandrecode.tempo.core.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.util.FractionalRank
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    companion object {
        private const val DB_NAME = "tempo_migration_test"
        private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[47][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"
    }

    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            TempoDatabase::class.java,
        )

    @Test
    fun migrate1To2_addsCompletedAtColumn() {
        helper.createDatabase(DB_NAME, 1).use { db ->
            db.execSQL(
                """
                INSERT INTO tasks (title, description, isCompleted, categoryId, priority, sortOrder)
                VALUES ('Test task', 'desc', 0, 0, 1, 0)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                2,
                true,
                TempoDatabase.MIGRATION_1_2,
            ).use { db ->
                db.query("SELECT completedAt FROM tasks WHERE title = 'Test task'").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.isNull(0)).isTrue()
                }
            }
    }

    @Test
    fun migrateAll_fromVersion1ToLatest() {
        helper.createDatabase(DB_NAME, 1).use { it.close() }
        // Succeeding without exception validates the full upgrade path
        helper.runMigrationsAndValidate(
            DB_NAME,
            9,
            true,
            *TempoDatabase.MIGRATIONS,
        )
    }

    @Test
    fun migrate5To6_addsRecurrenceColumns() {
        helper.createDatabase(DB_NAME, 5).use { db ->
            db.execSQL(
                """
                INSERT INTO tasks (title, description, isCompleted, categoryId, priority,
                    periodicity, parentTaskId, sortOrder, completedAt)
                VALUES ('Recurring task', 'desc', 0, -1, 1, 'DAILY', NULL, 0, NULL)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                6,
                true,
                TempoDatabase.MIGRATION_5_6,
            ).use { db ->
                db
                    .query("SELECT periodicityInterval, repeatDays, monthDayOption FROM tasks WHERE title = 'Recurring task'")
                    .use { cursor ->
                        assertThat(cursor.moveToFirst()).isTrue()
                        assertThat(cursor.getInt(0)).isEqualTo(1)
                        assertThat(cursor.isNull(1)).isTrue()
                        assertThat(cursor.isNull(2)).isTrue()
                    }
            }
    }

    @Test
    fun migrate4To5_setsInboxIconOnDefaultCategory() {
        helper.createDatabase(DB_NAME, 4).use { db ->
            db.execSQL(
                """
                INSERT OR REPLACE INTO categories (id, name, color, icon, isDefault, sortOrder)
                VALUES (-1, 'Inbox', NULL, NULL, 1, -1)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                5,
                true,
                TempoDatabase.MIGRATION_4_5,
            ).use { db ->
                db.query("SELECT icon FROM categories WHERE id = -1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("inbox")
                }
            }
    }

    @Test
    fun migrate4To5_preservesCustomIconOnDefaultCategory() {
        helper.createDatabase(DB_NAME, 4).use { db ->
            db.execSQL(
                """
                INSERT OR REPLACE INTO categories (id, name, color, icon, isDefault, sortOrder)
                VALUES (-1, 'Inbox', NULL, 'star', 1, -1)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                5,
                true,
                TempoDatabase.MIGRATION_4_5,
            ).use { db ->
                db.query("SELECT icon FROM categories WHERE id = -1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("star")
                }
            }
    }

    @Test
    fun migrate6To7_replacesIsInvertedWithHabitType() {
        helper.createDatabase(DB_NAME, 6).use { db ->
            // Insert a normal habit (isInverted = 0)
            db.execSQL(
                """
                INSERT INTO habits (title, description, isCompleted, isInverted, createdDate, completionHistory)
                VALUES ('Exercise', 'Daily run', 0, 0, '2025-01-01T00:00', '')
                """.trimIndent(),
            )
            // Insert an inverted habit (isInverted = 1) — should become QUIT
            db.execSQL(
                """
                INSERT INTO habits (title, description, isCompleted, isInverted, createdDate, completionHistory)
                VALUES ('No smoking', 'Stay clean', 0, 1, '2025-01-01T00:00', '')
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                7,
                true,
                TempoDatabase.MIGRATION_6_7,
            ).use { db ->
                db
                    .query("SELECT title, habitType FROM habits ORDER BY id")
                    .use { cursor ->
                        assertThat(cursor.moveToFirst()).isTrue()
                        assertThat(cursor.getString(0)).isEqualTo("Exercise")
                        assertThat(cursor.getString(1)).isEqualTo("BUILD")

                        assertThat(cursor.moveToNext()).isTrue()
                        assertThat(cursor.getString(0)).isEqualTo("No smoking")
                        assertThat(cursor.getString(1)).isEqualTo("QUIT")
                    }
            }
    }

    @Test
    fun migrate6To7_purgesQuitHabitChainMembershipsAndPrunesEmptyChains() {
        helper.createDatabase(DB_NAME, 6).use { db ->
            // Three habits: one BUILD (id=1), one QUIT (id=2), one BUILD (id=3).
            db.execSQL(
                """
                INSERT INTO habits (id, title, description, isCompleted, isInverted, createdDate, completionHistory)
                VALUES (1, 'Read', '', 0, 0, '2025-01-01T00:00', '')
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habits (id, title, description, isCompleted, isInverted, createdDate, completionHistory)
                VALUES (2, 'No smoking', '', 0, 1, '2025-01-01T00:00', '')
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habits (id, title, description, isCompleted, isInverted, createdDate, completionHistory)
                VALUES (3, 'Stretch', '', 0, 0, '2025-01-01T00:00', '')
                """.trimIndent(),
            )

            // Two chains:
            //  - Chain 100: contains only the QUIT habit (id=2) → must be pruned.
            //  - Chain 200: mixes BUILD (id=1) + QUIT (id=2) + BUILD (id=3) → only the
            //    QUIT membership must be removed; the chain itself survives with
            //    BUILD-only members.
            db.execSQL(
                """
                INSERT INTO habit_chains (id, title, description, createdDate, completionHistory)
                VALUES (100, 'Quit only', '', '2025-01-01T00:00', '')
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habit_chains (id, title, description, createdDate, completionHistory)
                VALUES (200, 'Mixed chain', '', '2025-01-01T00:00', '')
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habit_chain_members (chainId, habitId, sortOrder)
                VALUES (100, 2, 0)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habit_chain_members (chainId, habitId, sortOrder)
                VALUES (200, 1, 0)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habit_chain_members (chainId, habitId, sortOrder)
                VALUES (200, 2, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habit_chain_members (chainId, habitId, sortOrder)
                VALUES (200, 3, 2)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                7,
                true,
                TempoDatabase.MIGRATION_6_7,
            ).use { db ->
                // No membership references the QUIT habit anymore.
                db.query("SELECT COUNT(*) FROM habit_chain_members WHERE habitId = 2").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(0)
                }
                // Mixed chain (200) still exists with its two BUILD memberships.
                db.query("SELECT habitId FROM habit_chain_members WHERE chainId = 200 ORDER BY habitId").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getLong(0)).isEqualTo(1L)
                    assertThat(cursor.moveToNext()).isTrue()
                    assertThat(cursor.getLong(0)).isEqualTo(3L)
                    assertThat(cursor.moveToNext()).isFalse()
                }
                // Empty chain (100) was pruned.
                db.query("SELECT COUNT(*) FROM habit_chains WHERE id = 100").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(0)
                }
                // Mixed chain (200) survived.
                db.query("SELECT COUNT(*) FROM habit_chains WHERE id = 200").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(1)
                }
                // The QUIT habit row itself is preserved (only its chain links are gone).
                db.query("SELECT habitType FROM habits WHERE id = 2").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("QUIT")
                }
            }
    }

    @Test
    fun migrate8To9_addsTaskIndicesAndPreservesRows() {
        helper.createDatabase(DB_NAME, 8).use { db ->
            db.execSQL(
                """
                INSERT INTO tasks (id, title, description, isCompleted, categoryId, priority,
                    parentTaskId, sortOrder, periodicityInterval)
                VALUES (1, 'Parent task', 'desc', 0, -1, 1, NULL, 0, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO tasks (id, title, description, isCompleted, categoryId, priority,
                    parentTaskId, sortOrder, periodicityInterval)
                VALUES (2, 'Subtask', 'desc', 0, -1, 1, 1, 0, 1)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                9,
                true,
                TempoDatabase.MIGRATION_8_9,
            ).use { db ->
                val indexNames = mutableSetOf<String>()
                db.query("PRAGMA index_list('tasks')").use { cursor ->
                    val nameColumn = cursor.getColumnIndexOrThrow("name")
                    while (cursor.moveToNext()) {
                        indexNames.add(cursor.getString(nameColumn))
                    }
                }
                assertThat(indexNames).contains("index_tasks_categoryId")
                assertThat(indexNames).contains("index_tasks_parentTaskId")

                db.query("SELECT title FROM tasks ORDER BY id").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("Parent task")
                    assertThat(cursor.moveToNext()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("Subtask")
                }
            }
    }

    @Test
    fun migrate10To11_addsTaskAttachmentsAndPreservesTasks() {
        helper.createDatabase(DB_NAME, 10).use { db ->
            db.execSQL(
                """
                INSERT INTO tasks (id, title, description, isCompleted, categoryId, priority,
                    parentTaskId, sortOrder, periodicityInterval)
                VALUES (1, 'Pay rent', 'desc', 0, -1, 1, NULL, 0, 1)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                11,
                true,
                TempoDatabase.MIGRATION_10_11,
            ).use { db ->
                db.execSQL(
                    """
                    INSERT INTO task_attachments (taskId, displayName, mimeType, sizeBytes, storedName)
                    VALUES (1, 'lease.pdf', 'application/pdf', 2048, 'abc')
                    """.trimIndent(),
                )
                db.query("SELECT displayName FROM task_attachments WHERE taskId = 1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("lease.pdf")
                }
                db.query("SELECT title FROM tasks WHERE id = 1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("Pay rent")
                }
            }
    }

    @Test
    fun migrate11To12_addsTaskSectionsAndLeavesEverythingUnsectioned() {
        helper.createDatabase(DB_NAME, 11).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, color, icon, isDefault, sortOrder) VALUES (-1, 'Inbox', NULL, 'inbox', 1, -1)",
            )
            db.execSQL(
                """
                INSERT INTO tasks (id, title, description, isCompleted, categoryId, priority,
                    parentTaskId, sortOrder, periodicityInterval)
                VALUES (1, 'Buy litter', 'desc', 0, -1, NULL, NULL, 0, 1)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                12,
                true,
                TempoDatabase.MIGRATION_11_12,
            ).use { db ->
                db.query("SELECT sectionId FROM tasks WHERE id = 1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.isNull(0)).isTrue()
                }
                db.query("SELECT sectionsEnabled FROM categories WHERE id = -1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(0)
                }
                db.execSQL("INSERT INTO task_sections (categoryId, name, sortOrder) VALUES (-1, 'Cat', 0)")
                db.query("SELECT name FROM task_sections WHERE categoryId = -1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("Cat")
                }
            }
    }

    @Test
    fun migrate12To13_addsPeriodicityEndDateAndLeavesSeriesWithoutAnEnd() {
        helper.createDatabase(DB_NAME, 12).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, color, icon, isDefault, sortOrder, sectionsEnabled) " +
                    "VALUES (-1, 'Inbox', NULL, 'inbox', 1, -1, 0)",
            )
            db.execSQL(
                """
                INSERT INTO tasks (id, title, description, isCompleted, categoryId, priority,
                    periodicity, parentTaskId, sortOrder, periodicityInterval)
                VALUES (1, 'Water plants', 'desc', 0, -1, NULL, 'DAILY', NULL, 0, 2)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                13,
                true,
                TempoDatabase.MIGRATION_12_13,
            ).use { db ->
                db.query("SELECT periodicityEndDate, periodicity, periodicityInterval FROM tasks WHERE id = 1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.isNull(0)).isTrue()
                    assertThat(cursor.getString(1)).isEqualTo("DAILY")
                    assertThat(cursor.getInt(2)).isEqualTo(2)
                }
            }
    }

    @Test
    fun migrate13To14_addsEmptyFocusSessionsAndLeavesTasksAlone() {
        helper.createDatabase(DB_NAME, 13).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, color, icon, isDefault, sortOrder, sectionsEnabled) " +
                    "VALUES (-1, 'Inbox', NULL, 'inbox', 1, -1, 0)",
            )
            db.execSQL(
                """
                INSERT INTO tasks (id, title, description, isCompleted, categoryId, priority,
                    periodicity, parentTaskId, sortOrder, periodicityInterval)
                VALUES (1, 'Read chapter 3', 'desc', 0, -1, NULL, NULL, NULL, 0, 1)
                """.trimIndent(),
            )
        }

        helper
            .runMigrationsAndValidate(
                DB_NAME,
                14,
                true,
                TempoDatabase.MIGRATION_13_14,
            ).use { db ->
                db.query("SELECT COUNT(*) FROM focus_sessions").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(0)
                }
                // A recent session can be stored beside the tasks that were there before the table was.
                db.execSQL(
                    "INSERT INTO focus_sessions (title, focusMinutes, breakMinutes, rounds, lastUsedAt) " +
                        "VALUES ('Study', 25, 5, 4, 1700000000000)",
                )
                db.query("SELECT lastUsedAt FROM focus_sessions").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getLong(0)).isEqualTo(1_700_000_000_000)
                }
                db.query("SELECT title FROM tasks WHERE id = 1").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("Read chapter 3")
                }
            }
    }

    @Test
    fun migrateAll_fromVersion1ToLatest_17() {
        helper.createDatabase(DB_NAME, 1).use { it.close() }
        helper.runMigrationsAndValidate(DB_NAME, 17, true, *TempoDatabase.MIGRATIONS).close()
    }

    @Test
    fun migrate16To17_addsAnEmptyJournalAndKeepsData() {
        helper.createDatabase(DB_NAME, 16).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, sortOrder, sectionsEnabled, uid, createdAt, updatedAt) " +
                    "VALUES (5, 'Work', 0, 0, 0, '01234567-89ab-4def-8123-456789abcdef', 1000, 2000)",
            )
            db.execSQL("INSERT INTO tombstones (uid, entityType, deletedAt) VALUES ('gone', 'tasks', 3000)")
        }

        helper.runMigrationsAndValidate(DB_NAME, 17, true, TempoDatabase.MIGRATION_16_17).use { db ->
            db.query("SELECT COUNT(*) FROM pending_changes").use {
                it.moveToFirst()
                assertThat(it.getInt(0)).isEqualTo(0)
            }
            db.query("SELECT name, updatedAt FROM categories WHERE id = 5").use {
                it.moveToFirst()
                assertThat(it.getString(0)).isEqualTo("Work")
                assertThat(it.getLong(1)).isEqualTo(2000L)
            }
            db.query("SELECT COUNT(*) FROM tombstones").use {
                it.moveToFirst()
                assertThat(it.getInt(0)).isEqualTo(1)
            }
        }
    }

    @Test
    fun upgradedDatabase_openedAsTheAppDoes_hasEveryIdentityTrigger() {
        // Migrations never create triggers; the open callback does. Open a v14 file the way the
        // app does (configure) and check they are all there.
        helper.createDatabase(DB_NAME, 14).use { db ->
            db.execSQL("INSERT INTO categories (id, name, isDefault, sortOrder, sectionsEnabled) VALUES (5, 'Work', 0, 0, 0)")
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database =
            TempoDatabase
                .configure(Room.databaseBuilder(context, TempoDatabase::class.java, DB_NAME), context, false)
                .build()
        try {
            val db = database.openHelper.writableDatabase
            EntityIdentitySchema.TABLES.forEach { table ->
                val names = mutableSetOf<String>()
                db.query("SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name = '$table'").use {
                    while (it.moveToNext()) names += it.getString(0)
                }
                assertThat(names).isEqualTo(EntityIdentitySchema.triggerNames(table))
            }
            db.execSQL("DELETE FROM categories WHERE id = 5")
            db.query("SELECT COUNT(*) FROM tombstones WHERE entityType = 'categories'").use {
                it.moveToFirst()
                assertThat(it.getInt(0)).isEqualTo(1)
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun migrate15To16_addsAnEmptyTombstoneTableAndKeepsData() {
        helper.createDatabase(DB_NAME, 15).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, sortOrder, sectionsEnabled, uid, createdAt, updatedAt) " +
                    "VALUES (5, 'Work', 0, 0, 0, '01234567-89ab-4def-8123-456789abcdef', 1000, 2000)",
            )
            db.execSQL(
                "INSERT INTO tasks (id, title, description, isCompleted, categoryId, periodicityInterval, sortOrder, " +
                    "uid, createdAt, updatedAt) VALUES (1, 'T', '', 0, 5, 1, 0, " +
                    "'11111111-89ab-4def-8123-456789abcdef', 1000, 2000)",
            )
        }

        helper.runMigrationsAndValidate(DB_NAME, 16, true, TempoDatabase.MIGRATION_15_16).use { db ->
            db.query("SELECT COUNT(*) FROM tombstones").use {
                it.moveToFirst()
                assertThat(it.getInt(0)).isEqualTo(0)
            }
            db.query("SELECT name, uid, createdAt, updatedAt FROM categories WHERE id = 5").use {
                it.moveToFirst()
                assertThat(it.getString(0)).isEqualTo("Work")
                assertThat(it.getString(1)).isEqualTo("01234567-89ab-4def-8123-456789abcdef")
                assertThat(it.getLong(2)).isEqualTo(1000L)
                assertThat(it.getLong(3)).isEqualTo(2000L)
            }
            db.query("SELECT title FROM tasks WHERE id = 1").use {
                it.moveToFirst()
                assertThat(it.getString(0)).isEqualTo("T")
            }
        }
    }

    @Test
    fun migrate14To15_givesEveryRowAStableIdentityAndKeepsData() {
        helper.createDatabase(DB_NAME, 14).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, icon, isDefault, sortOrder, sectionsEnabled) " +
                    "VALUES (-1, 'My Inbox', 'inbox', 1, -1, 0), (5, 'Work', NULL, 0, 0, 1)",
            )
            db.execSQL("INSERT INTO task_sections (id, categoryId, name, sortOrder) VALUES (3, 5, 'Soon', 0)")
            db.execSQL(
                "INSERT INTO tasks (id, title, description, isCompleted, categoryId, periodicityInterval, " +
                    "sortOrder, sectionId, parentTaskId) VALUES " +
                    "(1, 'Parent', 'd', 0, 5, 1, 0, 3, NULL), (2, 'Child', '', 1, 5, 1, 1, NULL, 1)",
            )
            db.execSQL(
                "INSERT INTO task_attachments (id, taskId, displayName, mimeType, sizeBytes, storedName) " +
                    "VALUES (1, 1, 'a.pdf', 'application/pdf', 10, 's1')",
            )
            db.execSQL(
                "INSERT INTO habits (id, title, description, isCompleted, habitType, createdDate, completionHistory) " +
                    "VALUES (7, 'Read', '', 0, 'BUILD', '2026-01-02T03:04:05', '2026-01-02')",
            )
            db.execSQL(
                "INSERT INTO habit_chains (id, title, description, createdDate, completionHistory) " +
                    "VALUES (4, 'Morning', '', '2026-02-03T04:05:06', '')",
            )
            db.execSQL("INSERT INTO habit_chain_members (chainId, habitId, sortOrder) VALUES (4, 7, 0)")
            db.execSQL(
                "INSERT INTO focus_sessions (id, title, focusMinutes, breakMinutes, rounds, lastUsedAt) " +
                    "VALUES (1, 'Deep work', 50, 10, 2, 1700000000000), (2, 'Never used', 25, 5, 1, 0)",
            )
        }

        val before = System.currentTimeMillis()
        helper.runMigrationsAndValidate(DB_NAME, 15, true, TempoDatabase.MIGRATION_14_15).use { db ->
            val uids = mutableSetOf<String>()
            EntityIdentitySchema.TABLES.forEach { table ->
                db.query("SELECT uid, createdAt, updatedAt FROM `$table`").use { c ->
                    while (c.moveToNext()) {
                        val uid = c.getString(0)
                        assertThat(uid).matches(UUID_PATTERN)
                        assertThat(uids.add("$table/$uid")).isTrue()
                        assertThat(c.getLong(1)).isGreaterThan(0L)
                        assertThat(c.getLong(2)).isEqualTo(c.getLong(1))
                    }
                }
            }
            assertThat(uids).hasSize(10)

            db.query("SELECT uid, name FROM categories WHERE id = -1").use {
                it.moveToFirst()
                assertThat(it.getString(0)).isEqualTo(DEFAULT_INBOX_UID)
                assertThat(it.getString(1)).isEqualTo("My Inbox")
            }
            val zone = TimeZone.currentSystemDefault()
            db.query("SELECT createdAt FROM habits WHERE id = 7").use {
                it.moveToFirst()
                assertThat(it.getLong(0))
                    .isEqualTo(LocalDateTime.parse("2026-01-02T03:04:05").toInstant(zone).toEpochMilliseconds())
            }
            db.query("SELECT createdAt FROM habit_chains WHERE id = 4").use {
                it.moveToFirst()
                assertThat(it.getLong(0))
                    .isEqualTo(LocalDateTime.parse("2026-02-03T04:05:06").toInstant(zone).toEpochMilliseconds())
            }
            db.query("SELECT createdAt FROM focus_sessions ORDER BY id").use {
                it.moveToFirst()
                assertThat(it.getLong(0)).isEqualTo(1700000000000L)
                it.moveToNext()
                assertThat(it.getLong(0)).isAtLeast(before)
            }
            // Pre-existing data untouched.
            db.query("SELECT title, isCompleted, categoryId, sectionId, parentTaskId FROM tasks ORDER BY id").use {
                it.moveToFirst()
                assertThat(it.getString(0)).isEqualTo("Parent")
                assertThat(it.getLong(2)).isEqualTo(5L)
                assertThat(it.getLong(3)).isEqualTo(3L)
                it.moveToNext()
                assertThat(it.getString(0)).isEqualTo("Child")
                assertThat(it.getInt(1)).isEqualTo(1)
                assertThat(it.getLong(4)).isEqualTo(1L)
            }
            db.query("SELECT completionHistory FROM habits WHERE id = 7").use {
                it.moveToFirst()
                assertThat(it.getString(0)).isEqualTo("2026-01-02")
            }
            db.query("SELECT COUNT(*) FROM habit_chain_members").use {
                it.moveToFirst()
                assertThat(it.getInt(0)).isEqualTo(1)
            }
        }
    }

    @Test
    fun migrate17To18_addsPerformanceIndicesAndPreservesRows() {
        helper.createDatabase(DB_NAME, 17).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (1, 'Work', 1, 0, '$DEFAULT_INBOX_UID', 1, 1)",
            )
            db.execSQL(
                """
                INSERT INTO tasks (
                    id, title, description, isCompleted, categoryId, reminderDate,
                    parentTaskId, sortOrder, completedAt, periodicityInterval, uid, createdAt, updatedAt
                )
                VALUES (1, 'Parent', 'desc', 0, 1, '2026-12-28T09:00', NULL, 2, NULL, 1, 'uid-task-1', 1, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habits (
                    id, title, description, reminderDate, isCompleted, habitType,
                    createdDate, completionHistory, uid, createdAt, updatedAt
                )
                VALUES (1, 'Read', '', '2026-12-28T08:00', 0, 'BUILD', '2026-01-01T08:00', '', 'uid-habit-1', 1, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO habit_chains (
                    id, title, description, periodicReminder, createdDate,
                    completionHistory, uid, createdAt, updatedAt
                )
                VALUES (1, 'Morning', '', '2026-12-28T07:00', '2026-01-01T08:00', '', 'uid-chain-1', 1, 1)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(DB_NAME, 18, true, TempoDatabase.MIGRATION_17_18).use { db ->
            fun indexNamesOf(table: String): Set<String> =
                buildSet {
                    db.query("PRAGMA index_list('$table')").use { cursor ->
                        val nameCol = cursor.getColumnIndexOrThrow("name")
                        while (cursor.moveToNext()) {
                            add(cursor.getString(nameCol))
                        }
                    }
                }

            assertThat(indexNamesOf("tasks")).containsAtLeast(
                "index_tasks_categoryId_parentTaskId_isCompleted_sortOrder",
                "index_tasks_parentTaskId_sortOrder",
                "index_tasks_reminderDate",
                "index_tasks_isCompleted_parentTaskId_completedAt",
            )
            assertThat(indexNamesOf("habits")).contains("index_habits_reminderDate")
            assertThat(indexNamesOf("habit_chains")).contains("index_habit_chains_periodicReminder")

            db.query("SELECT title, reminderDate FROM tasks WHERE id = 1").use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("Parent")
                assertThat(cursor.getString(1)).isEqualTo("2026-12-28T09:00")
            }
            db.query("SELECT title, reminderDate FROM habits WHERE id = 1").use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("Read")
                assertThat(cursor.getString(1)).isEqualTo("2026-12-28T08:00")
            }
            db.query("SELECT title, periodicReminder FROM habit_chains WHERE id = 1").use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("Morning")
                assertThat(cursor.getString(1)).isEqualTo("2026-12-28T07:00")
            }
        }
    }

    @Test
    fun migrate18To19_replacesSortOrderWithRankAddsSpawnEpochAndSyncTables() {
        helper.createDatabase(DB_NAME, 18).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (1, 'Inbox', 1, 0, '$DEFAULT_INBOX_UID', 1, 1)",
            )
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (2, 'Work', 0, 5, 'uid-cat-work', 1, 1)",
            )
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (3, 'Personal', 0, 2, 'uid-cat-personal', 1, 1)",
            )
            db.execSQL(
                "INSERT INTO task_sections (id, categoryId, name, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (10, 2, 'Later', 10, 'uid-sec-later', 1, 1)",
            )
            db.execSQL(
                "INSERT INTO task_sections (id, categoryId, name, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (11, 2, 'Now', 1, 'uid-sec-now', 1, 1)",
            )
            db.execSQL(
                """
                INSERT INTO tasks (
                    id, title, description, isCompleted, categoryId, parentTaskId,
                    sortOrder, periodicityInterval, uid, createdAt, updatedAt
                )
                VALUES (100, 'Second', '', 0, 2, NULL, 9, 1, 'uid-task-2', 1, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO tasks (
                    id, title, description, isCompleted, categoryId, parentTaskId,
                    sortOrder, periodicityInterval, uid, createdAt, updatedAt
                )
                VALUES (101, 'First', '', 0, 2, NULL, 1, 1, 'uid-task-1', 1, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO tasks (
                    id, title, description, isCompleted, categoryId, parentTaskId,
                    sortOrder, periodicityInterval, uid, createdAt, updatedAt
                )
                VALUES (102, 'Sub B', '', 0, 2, 101, 4, 1, 'uid-sub-b', 1, 1)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO tasks (
                    id, title, description, isCompleted, categoryId, parentTaskId,
                    sortOrder, periodicityInterval, uid, createdAt, updatedAt
                )
                VALUES (103, 'Sub A', '', 0, 2, 101, 0, 1, 'uid-sub-a', 1, 1)
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO tombstones (uid, entityType, deletedAt) VALUES ('gone-1', 'tasks', 12345)",
            )
        }

        helper.runMigrationsAndValidate(DB_NAME, 19, true, TempoDatabase.MIGRATION_18_19).use { db ->
            fun queryStrings(sql: String): List<String> =
                buildList {
                    db.query(sql).use { cursor ->
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }

            assertThat(queryStrings("SELECT name FROM categories ORDER BY isDefault DESC, rank ASC, uid ASC"))
                .containsExactly("Inbox", "Personal", "Work")
                .inOrder()
            assertThat(queryStrings("SELECT name FROM task_sections WHERE categoryId = 2 ORDER BY rank ASC, uid ASC"))
                .containsExactly("Now", "Later")
                .inOrder()
            assertThat(
                queryStrings(
                    "SELECT title FROM tasks WHERE categoryId = 2 AND parentTaskId IS NULL ORDER BY rank ASC, uid ASC",
                ),
            ).containsExactly("First", "Second").inOrder()
            assertThat(queryStrings("SELECT title FROM tasks WHERE parentTaskId = 101 ORDER BY rank ASC, uid ASC"))
                .containsExactly("Sub A", "Sub B")
                .inOrder()

            val allRanks =
                queryStrings("SELECT rank FROM categories") +
                    queryStrings("SELECT rank FROM task_sections") +
                    queryStrings("SELECT rank FROM tasks")
            allRanks.forEach { rank -> assertThat(FractionalRank.isValid(rank)).isTrue() }

            db.query("SELECT spawnEpoch FROM tasks").use { cursor ->
                while (cursor.moveToNext()) assertThat(cursor.getInt(0)).isEqualTo(0)
            }
            db.query("SELECT syncedAt FROM tombstones WHERE uid = 'gone-1'").use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.isNull(0)).isTrue()
            }

            db.execSQL(
                "INSERT INTO synced_records (uid, entityType, serverVersion, lastSyncedSnapshotJson, syncedAt) " +
                    "VALUES ('uid-task-1', 'tasks', 1, '{}', 999)",
            )
            db
                .query("SELECT serverVersion FROM synced_records WHERE uid = 'uid-task-1' AND entityType = 'tasks'")
                .use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(1)
                }

            val taskIndexes =
                buildSet {
                    db.query("PRAGMA index_list('tasks')").use { cursor ->
                        val nameCol = cursor.getColumnIndexOrThrow("name")
                        while (cursor.moveToNext()) add(cursor.getString(nameCol))
                    }
                }
            assertThat(taskIndexes).containsAtLeast(
                "index_tasks_categoryId_parentTaskId_isCompleted_rank_uid",
                "index_tasks_parentTaskId_rank_uid",
            )
            assertThat(taskIndexes).doesNotContain("index_tasks_categoryId_parentTaskId_isCompleted_sortOrder")
            assertThat(taskIndexes).doesNotContain("index_tasks_parentTaskId_sortOrder")
        }
    }

    @Test
    fun migrate19To20_preservesDataAndCreatesSyncTables() {
        helper.createDatabase(DB_NAME, 19).use { db ->
            db.execSQL(
                "INSERT INTO categories (id, name, isDefault, rank, uid, createdAt, updatedAt) " +
                    "VALUES (1, 'Inbox', 1, 'a0', '$DEFAULT_INBOX_UID', 1, 1)",
            )
            db.execSQL(
                "INSERT INTO synced_records (uid, entityType, serverVersion, lastSyncedSnapshotJson, syncedAt) " +
                    "VALUES ('uid-task-1', 'tasks', 42, '{}', 999)",
            )
            db.execSQL(
                "INSERT INTO tombstones (uid, entityType, deletedAt, syncedAt) " +
                    "VALUES ('gone-1', 'tasks', 12345, 12346)",
            )
        }

        helper.runMigrationsAndValidate(DB_NAME, 20, true, TempoDatabase.MIGRATION_19_20).use { db ->
            db
                .query("SELECT serverVersion FROM synced_records WHERE uid = 'uid-task-1' AND entityType = 'tasks'")
                .use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getLong(0)).isEqualTo(42L)
                }
            db.query("SELECT syncedAt FROM tombstones WHERE uid = 'gone-1'").use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getLong(0)).isEqualTo(12346L)
            }
            listOf(
                "sync_state",
                "synced_category_memberships",
                "sync_in_flight_batch",
                "sync_full_resync_staging",
                "sync_apply_guard",
            ).forEach { table ->
                db.query("SELECT COUNT(*) FROM `$table`").use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(0)
                }
            }
        }
    }
}
