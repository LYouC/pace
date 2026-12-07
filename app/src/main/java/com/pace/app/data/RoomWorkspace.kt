package com.pace.app.data

import android.database.sqlite.SQLiteException
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.withTransaction
import com.pace.app.domain.Importance
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.RepeatSchedule
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.Task
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.WorkspaceStorage
import java.time.LocalDate
import java.time.DayOfWeek
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Entity(
    tableName = "tasks",
    foreignKeys = [
        ForeignKey(
            entity = TaskRow::class,
            parentColumns = ["id"],
            childColumns = ["parentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("parentId")],
)
internal data class TaskRow(
    @PrimaryKey val id: String,
    val parentId: String?,
    val title: String,
    val description: String,
    val importance: String?,
    val expectedStart: String?,
    val expectedEnd: String?,
    val progress: Int,
    val version: Long,
    @ColumnInfo(defaultValue = "0") val showProgress: Boolean,
    val weight: Int?,
    @Embedded(prefix = "repeat_") val schedule: RepeatScheduleRow?,
    val completedOn: String?,
) {
    fun toTask() = Task(
        id, title, parentId, description, importance?.let(Importance::valueOf),
        expectedStart?.let(LocalDate::parse), expectedEnd?.let(LocalDate::parse), progress, version, showProgress, weight,
        schedule?.toSchedule(),
    )
}

private fun Task.toRow(completedOn: LocalDate?) = TaskRow(
    id, parentId, title, description, importance?.name, expectedStart?.toString(),
    expectedEnd?.toString(), progress, version, showProgress, weight, repeatSchedule?.toRow(), completedOn?.toString(),
)

internal data class RepeatScheduleRow(
    val frequency: String,
    val weekdays: Int,
    val start: String?,
    val end: String?,
    val since: String,
    val previousDue: String?,
    val stoppedOn: String?,
) {
    fun toSchedule() = RepeatSchedule(
        RepeatRule(
            RepeatFrequency.valueOf(frequency),
            DayOfWeek.entries.filterTo(linkedSetOf()) { weekdays and (1 shl it.ordinal) != 0 },
            start?.let(LocalDate::parse), end?.let(LocalDate::parse),
        ),
        LocalDate.parse(since), previousDue?.let(LocalDate::parse), stoppedOn?.let(LocalDate::parse),
    )
}

private fun RepeatSchedule.toRow() = RepeatScheduleRow(
    rule.frequency.name, rule.weekdays.sumOf { 1 shl it.ordinal }, rule.start?.toString(),
    rule.end?.toString(), since.toString(), previousDue?.toString(), stoppedOn?.toString(),
)

@Entity(
    tableName = "arrangements",
    primaryKeys = ["date", "taskId"],
    foreignKeys = [
        ForeignKey(
            entity = TaskRow::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId")],
)
internal data class ArrangementRow(
    val date: String,
    val taskId: String,
    val position: Long,
    val scope: String,
    val focused: Boolean,
    val deferred: Boolean,
) {
    fun toArrangement() = Arrangement(LocalDate.parse(date), taskId, position, scope, focused, deferred)
}

private fun Arrangement.toRow() = ArrangementRow(date.toString(), taskId, position, scope, focused, deferred)

@Entity(
    tableName = "repeat_events",
    primaryKeys = ["taskId", "due"],
    foreignKeys = [
        ForeignKey(
            entity = TaskRow::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class RepeatEventRow(
    val taskId: String,
    val due: String,
    val progress: Int,
    val completedOn: String?,
    val skipped: Boolean,
) {
    fun toEvent() = RepeatEvent(taskId, LocalDate.parse(due), progress, completedOn?.let(LocalDate::parse), skipped)
}

private fun RepeatEvent.toRow() = RepeatEventRow(taskId, due.toString(), progress, completedOn?.toString(), skipped)

internal data class TaskRelations(
    @Embedded val task: TaskRow,
    @Relation(parentColumn = "id", entityColumn = "taskId") val arrangements: List<ArrangementRow>,
    @Relation(parentColumn = "id", entityColumn = "taskId") val events: List<RepeatEventRow>,
)

@Dao
internal interface TaskDao {
    @Transaction
    @Query("SELECT * FROM tasks ORDER BY rowid")
    fun observeWorkspace(): Flow<List<TaskRelations>>

    @Transaction
    @Query("SELECT * FROM tasks ORDER BY rowid")
    suspend fun readWorkspace(): List<TaskRelations>

    @Insert
    suspend fun insertTasks(tasks: List<TaskRow>)

    @Update
    suspend fun updateTasks(tasks: List<TaskRow>)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: String)

    @Upsert
    suspend fun writeArrangements(arrangements: List<ArrangementRow>)

    @Upsert
    suspend fun writeRepeatEvents(events: List<RepeatEventRow>)

    @Query("DELETE FROM arrangements WHERE date = :date AND taskId = :id")
    suspend fun deleteArrangement(date: String, id: String)
}

@Database(
    entities = [
        TaskRow::class, ArrangementRow::class, RepeatEventRow::class,
        SessionRow::class, MessageRow::class, CardRow::class, AdjustmentGroupRow::class,
    ],
    version = 3,
    exportSchema = false,
)
internal abstract class PaceDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun chatDao(): ChatDao
}

internal val AdjustmentGroupsMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE archived_session_notes (
                sessionId TEXT NOT NULL PRIMARY KEY,
                summary TEXT NOT NULL,
                title TEXT,
                description TEXT,
                startDate TEXT,
                expectedDate TEXT,
                FOREIGN KEY(sessionId) REFERENCES chat_sessions(id) ON DELETE CASCADE
            )""",
        )
        db.execSQL(
            """INSERT INTO archived_session_notes
                SELECT id, memory, task_draft_title, task_draft_description, task_draft_startDate, task_draft_expectedDate
                FROM chat_sessions WHERE memory != '' OR task_draft_title IS NOT NULL""",
        )
        db.execSQL("ALTER TABLE chat_sessions DROP COLUMN memory")
        db.execSQL("ALTER TABLE chat_sessions DROP COLUMN task_draft_title")
        db.execSQL("ALTER TABLE chat_sessions DROP COLUMN task_draft_description")
        db.execSQL("ALTER TABLE chat_sessions DROP COLUMN task_draft_startDate")
        db.execSQL("ALTER TABLE chat_sessions DROP COLUMN task_draft_expectedDate")
        db.execSQL("UPDATE adjustment_cards SET status = 'Failed', error = 'Changed' WHERE status = 'Pending'")
        db.execSQL("ALTER TABLE adjustment_cards DROP COLUMN commands")
        db.execSQL("ALTER TABLE adjustment_cards DROP COLUMN guard")
        db.execSQL("ALTER TABLE adjustment_cards ADD COLUMN groupId TEXT")
        db.execSQL("ALTER TABLE adjustment_cards ADD COLUMN groupRevision TEXT")
        db.execSQL(
            """CREATE TABLE adjustment_groups (
                id TEXT NOT NULL PRIMARY KEY,
                messageId TEXT NOT NULL,
                revision TEXT NOT NULL,
                date TEXT NOT NULL,
                commands TEXT NOT NULL,
                guard TEXT NOT NULL,
                FOREIGN KEY(messageId) REFERENCES chat_messages(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )""",
        )
        db.execSQL("CREATE INDEX index_adjustment_groups_messageId ON adjustment_groups(messageId)")
    }
}

internal val ParentArrangementsMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE arrangements_v3 (
                date TEXT NOT NULL,
                taskId TEXT NOT NULL,
                position INTEGER NOT NULL,
                scope TEXT NOT NULL,
                focused INTEGER NOT NULL,
                deferred INTEGER NOT NULL,
                PRIMARY KEY(date, taskId),
                FOREIGN KEY(taskId) REFERENCES tasks(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )""",
        )
        db.execSQL(
            """INSERT INTO arrangements_v3
                SELECT a.date, a.taskId, a.position, a.scope, a.focused, a.deferredByTaskId IS NOT NULL
                FROM arrangements a JOIN tasks t ON t.id = a.taskId
                WHERE t.parentId IS NULL""",
        )
        // Preserve unfinished one-time scopes when the root has no arrangement on that day.
        db.execSQL(
            """WITH RECURSIVE task_roots(taskId, rootId) AS (
                SELECT id, id FROM tasks WHERE parentId IS NULL
                UNION ALL
                SELECT t.id, r.rootId FROM tasks t JOIN task_roots r ON r.taskId = t.parentId
            )
            INSERT INTO arrangements_v3
            SELECT date, rootId, MIN(position), GROUP_CONCAT(scope, ' · '), MAX(focused), 0
            FROM (
                SELECT a.date, r.rootId, a.position, a.scope, a.focused
                FROM arrangements a
                JOIN task_roots r ON r.taskId = a.taskId
                JOIN tasks item ON item.id = a.taskId
                JOIN tasks root ON root.id = r.rootId
                WHERE r.taskId <> r.rootId AND a.deferredByTaskId IS NULL
                  AND root.repeat_frequency IS NULL AND root.progress < 4 AND item.progress < 4
                  AND NOT EXISTS (
                      SELECT 1 FROM arrangements_v3 existing WHERE existing.date = a.date AND existing.taskId = r.rootId
                  )
                ORDER BY a.position, a.taskId
            )
            GROUP BY date, rootId""",
        )
        db.execSQL("DROP TABLE arrangements")
        db.execSQL("ALTER TABLE arrangements_v3 RENAME TO arrangements")
        db.execSQL("CREATE INDEX index_arrangements_taskId ON arrangements(taskId)")
        db.execSQL(
            """UPDATE repeat_events SET skipped = 0
                WHERE skipped = 1 AND taskId IN (SELECT id FROM tasks WHERE parentId IS NOT NULL)""",
        )
        db.execSQL("DELETE FROM adjustment_groups WHERE id IN (SELECT groupId FROM adjustment_cards WHERE status = 'Pending')")
        db.execSQL("UPDATE adjustment_cards SET status = 'Failed', error = 'Changed' WHERE status = 'Pending'")
    }
}

internal class RoomWorkspace(
    private val database: PaceDatabase,
    scope: CoroutineScope,
) : WorkspaceStorage {
    private val dao = database.taskDao()

    override val snapshot = dao.observeWorkspace()
        .map { it.toSnapshot() }
        .catch { failure ->
            if (failure !is SQLiteException) throw failure
            emit(WorkspaceSnapshot(loadFailed = true))
        }
        .stateIn(scope, SharingStarted.Eagerly, WorkspaceSnapshot(loaded = false))

    override suspend fun readSnapshot() = dao.readWorkspace().toSnapshot()

    private fun List<TaskRelations>.toSnapshot() = WorkspaceSnapshot(
        tasks = map { it.task.toTask() },
        arrangements = flatMap { entry -> entry.arrangements.map(ArrangementRow::toArrangement) },
        repeatEvents = flatMap { entry -> entry.events.map(RepeatEventRow::toEvent) },
        ordinaryCompletedOn = mapNotNull { row -> row.task.completedOn?.let { row.task.id to LocalDate.parse(it) } }.toMap(),
    )

    override suspend fun update(operation: (WorkspaceSnapshot) -> WorkspaceSnapshot): TaskResult = try {
        database.withTransaction {
            val current = dao.readWorkspace().toSnapshot()
            val next = try {
                operation(current)
            } catch (failure: InvalidTask) {
                return@withTransaction TaskResult.Failed(failure.error)
            }
            if (next != current) persistChange(current, next)
            TaskResult.Saved
        }
    } catch (_: SQLiteException) {
        TaskResult.Failed(TaskError.Storage)
    }

    private suspend fun persistChange(current: WorkspaceSnapshot, next: WorkspaceSnapshot) {
        val original = current.tasks.associateBy(Task::id)
        val retained = next.tasks.mapTo(HashSet(), Task::id)
        current.tasks.asReversed().filterNot { it.id in retained }.forEach { dao.deleteTask(it.id) }
        dao.updateTasks(next.tasks.filter {
            it.id in original && (it != original[it.id] || next.ordinaryCompletedOn[it.id] != current.ordinaryCompletedOn[it.id])
        }.map { it.toRow(next.ordinaryCompletedOn[it.id]) })
        dao.insertTasks(next.tasks.filterNot { it.id in original }.map { it.toRow(next.ordinaryCompletedOn[it.id]) })
        val previousArrangements = current.arrangements.associateBy { it.date to it.taskId }
        val previousEvents = current.repeatEvents.associateBy { it.due to it.taskId }
        val arrangementKeys = next.arrangements.mapTo(hashSetOf()) { it.date to it.taskId }
        current.arrangements.filter { (it.date to it.taskId) !in arrangementKeys && it.taskId in retained }.forEach {
            dao.deleteArrangement(it.date.toString(), it.taskId)
        }
        dao.writeArrangements(next.arrangements.filter { it != previousArrangements[it.date to it.taskId] }.map(Arrangement::toRow))
        dao.writeRepeatEvents(next.repeatEvents.filter { it != previousEvents[it.due to it.taskId] }.map(RepeatEvent::toRow))
    }
}
