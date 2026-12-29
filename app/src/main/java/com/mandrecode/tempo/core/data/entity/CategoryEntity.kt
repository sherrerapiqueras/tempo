package com.mandrecode.tempo.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.core.domain.model.UNSET_UID
import com.mandrecode.tempo.core.domain.util.FractionalRank

@Entity(
    tableName = "categories",
    indices = [Index(value = ["uid"], unique = true)],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    val isDefault: Boolean = false,
    @ColumnInfo(defaultValue = "'a0'")
    val rank: String = FractionalRank.FIRST_KEY,
    /**
     * Whether this category's list is split into sections (#61). Off by default: opt-in. The SQL
     * default matters as much as the Kotlin one: raw inserts that predate the column, such as the
     * fresh-install Inbox seed, must still succeed, and it keeps a new install matching 11 -> 12.
     */
    @ColumnInfo(defaultValue = "0")
    val sectionsEnabled: Boolean = false,
    /**
     * Stable global identity (#30): never changes, unique across devices. [UNSET_UID] lets the
     * database assign it on insert.
     */
    @ColumnInfo(defaultValue = "''")
    val uid: String = UNSET_UID,
    /** Epoch millis UTC; [UNSET_TIMESTAMP] lets the database stamp it on insert (#30). */
    @ColumnInfo(defaultValue = "0")
    val createdAt: Long = UNSET_TIMESTAMP,
    /** Epoch millis UTC; advanced by a database trigger on every update (#30). */
    @ColumnInfo(defaultValue = "0")
    val updatedAt: Long = UNSET_TIMESTAMP,
)

/**
 * The seeded Inbox, as a template: the row the database creates when it has no default category.
 * Its local id is whatever the database assigns; what identifies it is [DEFAULT_INBOX_UID], never a
 * reserved id (#326). Installs seeded before then keep their Inbox at id -1, which nothing relies
 * on any more.
 */
val DEFAULT_INBOX_CATEGORY_ENTITY =
    CategoryEntity(
        name = "Inbox",
        icon = "inbox",
        isDefault = true,
        rank = FractionalRank.FIRST_KEY,
        uid = DEFAULT_INBOX_UID,
    )
