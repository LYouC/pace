package com.pace.app.feature.task.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.WorkspaceSnapshot
import java.time.LocalDate
import java.time.LocalTime

@Entity(
    tableName = "reminders", indices = [Index("taskId")],
    foreignKeys = [ForeignKey(TaskRow::class, ["id"], ["taskId"], onDelete = ForeignKey.CASCADE)],
)
internal data class ReminderRow(
    @PrimaryKey val id: String, val taskId: String, val date: String?, val time: String, val checked: String,
)

@Entity(
    tableName = "reminder_overrides", primaryKeys = ["reminderId", "day"],
    foreignKeys = [ForeignKey(ReminderRow::class, ["id"], ["reminderId"], onDelete = ForeignKey.CASCADE)],
)
internal data class OverrideRow(val reminderId: String, val day: String, val time: String?)

// History outlives individual rules, but never its task.
@Entity(
    tableName = "reminder_history", primaryKeys = ["taskId", "reminderId", "at"],
    foreignKeys = [ForeignKey(TaskRow::class, ["id"], ["taskId"], onDelete = ForeignKey.CASCADE)],
)
internal data class HistoryRow(val taskId: String, val reminderId: String, val at: String)

internal data class ReminderRelations(
    @Embedded val rule: ReminderRow,
    @Relation(parentColumn = "id", entityColumn = "reminderId") val overrides: List<OverrideRow>,
) {
    fun toRule() = Reminder(
        rule.id, rule.date?.let(LocalDate::parse), LocalTime.parse(rule.time),
        overrides.associate { LocalDate.parse(it.day) to it.time?.let(LocalTime::parse) }.toSortedMap(),
    )
}

@Dao
internal interface ReminderDao {
    @Upsert suspend fun saveRules(rows: List<ReminderRow>)
    @Upsert suspend fun saveOverrides(rows: List<OverrideRow>)
    @Upsert suspend fun saveHistory(rows: List<HistoryRow>)
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun remove(id: String)
    @Query("DELETE FROM reminder_overrides WHERE reminderId = :id") suspend fun resetOverrides(id: String)
}

internal suspend fun ReminderDao.persist(before: WorkspaceSnapshot, after: WorkspaceSnapshot) {
    val old = before.tasks.flatMap { it.reminders }.associateBy { it.id }
    val rules = after.tasks.flatMap { task ->
        task.reminders.map { rule ->
            ReminderRow(rule.id, task.id, rule.date?.toString(), rule.time.toString(), after.checked.getValue(rule.id).toString())
        }
    }
    (old.keys - rules.map { it.id }.toSet()).forEach { remove(it) }
    if (rules.isNotEmpty()) saveRules(rules)
    for (rule in after.tasks.flatMap { it.reminders }) {
        if (old[rule.id]?.overrides.orEmpty() == rule.overrides) continue
        resetOverrides(rule.id)
        saveOverrides(rule.overrides.map { (day, time) -> OverrideRow(rule.id, day.toString(), time?.toString()) })
    }
    val additions = after.history - before.history.toSet()
    if (additions.isNotEmpty()) saveHistory(additions.map { HistoryRow(it.taskId, it.reminderId, it.at.toString()) })
}

internal val ReminderMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE reminders (id TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL,
            date TEXT, time TEXT NOT NULL, checked TEXT NOT NULL,
            FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_reminders_taskId ON reminders(taskId)")
        db.execSQL("""CREATE TABLE reminder_overrides (reminderId TEXT NOT NULL, day TEXT NOT NULL, time TEXT,
            PRIMARY KEY(reminderId, day), FOREIGN KEY(reminderId) REFERENCES reminders(id) ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE reminder_history (taskId TEXT NOT NULL, reminderId TEXT NOT NULL, at TEXT NOT NULL,
            PRIMARY KEY(taskId, reminderId, at), FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE)""")
    }
}
