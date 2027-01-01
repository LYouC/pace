package com.pace.app.feature.task.data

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
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.withTransaction
import com.pace.app.feature.task.domain.Arrangement
import com.pace.app.feature.task.domain.Completion
import com.pace.app.feature.task.domain.Importance
import com.pace.app.feature.task.domain.InvalidTask
import com.pace.app.feature.task.domain.ReminderOccurrence
import com.pace.app.feature.task.domain.RepeatEvent
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.RepeatRule
import com.pace.app.feature.task.domain.RepeatSchedule
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.WorkspaceSnapshot
import com.pace.app.feature.task.domain.WorkspaceStorage
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal data class CompletionRow(val completedOn: String, val completionOrder: Long) {
    fun toCompletion() = Completion(LocalDate.parse(completedOn), completionOrder)
}

private fun Completion.toRow() = CompletionRow(date.toString(), order)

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
    @Embedded val completion: CompletionRow?,
) {
    fun toTask() = Task(
        id, title, parentId, description, importance?.let(Importance::valueOf),
        expectedStart?.let(LocalDate::parse), expectedEnd?.let(LocalDate::parse), progress, version, showProgress, weight,
        schedule?.toSchedule(),
    )
}

private fun Task.toRow(completion: Completion?) = TaskRow(
    id, parentId, title, description, importance?.name, expectedStart?.toString(),
    expectedEnd?.toString(), progress, version, showProgress, weight, repeatSchedule?.toRow(), completion?.toRow(),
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
    @Embedded val completion: CompletionRow?,
    val skipped: Boolean,
) {
    fun toEvent() = RepeatEvent(taskId, LocalDate.parse(due), progress, completion?.toCompletion(), skipped)
}

private fun RepeatEvent.toRow() = RepeatEventRow(taskId, due.toString(), progress, completion?.toRow(), skipped)

internal data class TaskRelations(
    @Embedded val task: TaskRow,
    @Relation(entity = ReminderRow::class, parentColumn = "id", entityColumn = "taskId") val reminders: List<ReminderRelations>,
    @Relation(parentColumn = "id", entityColumn = "taskId") val history: List<HistoryRow>,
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
        ReminderRow::class, OverrideRow::class, HistoryRow::class,
        TaskRow::class, ArrangementRow::class, RepeatEventRow::class,
        SessionRow::class, MessageRow::class, CardRow::class, AdjustmentGroupRow::class,
    ],
    version = 2,
    exportSchema = false,
)
internal abstract class PaceDatabase : RoomDatabase() {
    abstract fun reminderDao(): ReminderDao
    abstract fun taskDao(): TaskDao
    abstract fun chatDao(): ChatDao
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
        tasks = map { row ->
            row.task.toTask().copy(reminders = row.reminders.sortedBy { it.rule.id }.map(ReminderRelations::toRule))
        },
        checked = flatMap { it.reminders }.associate { it.rule.id to LocalDateTime.parse(it.rule.checked) },
        history = flatMap { row -> row.history.map { ReminderOccurrence(it.taskId, it.reminderId, LocalDateTime.parse(it.at)) } },
        arrangements = flatMap { entry -> entry.arrangements.map(ArrangementRow::toArrangement) },
        repeatEvents = flatMap { entry -> entry.events.map(RepeatEventRow::toEvent) },
        ordinaryCompletions = mapNotNull { row -> row.task.completion?.let { row.task.id to it.toCompletion() } }.toMap(),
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
            it.id in original && (it != original[it.id] || next.ordinaryCompletions[it.id] != current.ordinaryCompletions[it.id])
        }.map { it.toRow(next.ordinaryCompletions[it.id]) })
        dao.insertTasks(next.tasks.filterNot { it.id in original }.map { it.toRow(next.ordinaryCompletions[it.id]) })
        database.reminderDao().persist(current, next)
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
