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
import com.pace.app.agent.AgentCommands
import com.pace.app.agent.CardDecision
import com.pace.app.agent.ModelFailure
import com.pace.app.agent.describeProposal
import androidx.room.withTransaction
import com.pace.app.domain.Importance
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.RepeatSchedule
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import com.pace.app.domain.WorkspaceCalendar
import java.time.LocalDate
import java.time.DayOfWeek
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject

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
    val deferredByTaskId: String?,
) {
    fun toArrangement() = Arrangement(LocalDate.parse(date), taskId, position, scope, focused, deferredByTaskId)
}

private fun Arrangement.toRow() = ArrangementRow(date.toString(), taskId, position, scope, focused, deferredByTaskId)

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
        SessionRow::class, MessageRow::class, CardRow::class,
    ],
    version = 1,
    exportSchema = false,
)
internal abstract class PaceDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun chatDao(): ChatDao
}

internal class RoomWorkspace(
    private val database: PaceDatabase,
    private val calendar: WorkspaceCalendar,
    scope: CoroutineScope,
) : WorkspaceRepository {
    private val dao = database.taskDao()

    override val snapshot = dao.observeWorkspace()
        .map { it.toSnapshot() }
        .catch { failure ->
            if (failure !is SQLiteException) throw failure
            emit(WorkspaceSnapshot(loadFailed = true))
        }
        .stateIn(scope, SharingStarted.Eagerly, WorkspaceSnapshot(loaded = false))

    override suspend fun readSnapshot() = dao.readWorkspace().toSnapshot()

    override suspend fun editTask(edit: TaskEdit) = update { it.edit(edit, calendar.today()) }
    override suspend fun deleteTasks(requests: List<TaskDeletionRequest>) =
        deleteTaskBranches(requests, calendar::today, ::update)
    override suspend fun setTaskCompleted(task: TaskReference, done: Boolean, repeatDue: LocalDate?) =
        update { it.updateProgress(task, if (done) 4 else 0, repeatDue, calendar.today(), completion = true) }
    override suspend fun setProgress(task: TaskReference, progress: Int, repeatDue: LocalDate?) =
        update { it.updateProgress(task, progress, repeatDue, calendar.today(), completion = false) }
    override suspend fun changeToday(task: TaskReference, date: LocalDate, action: TodayAction) =
        update { it.changeToday(task, date, calendar.today(), action) }
    override suspend fun changeRepeat(task: TaskReference, date: LocalDate, action: RepeatAction) =
        update { it.changeRepeat(task, date, calendar.today(), action) }
    override suspend fun setTodaySkipped(tasks: List<TaskReference>, date: LocalDate, skipped: Boolean) =
        setTodaySkipped(tasks, date, skipped, calendar::today, ::update)
    override suspend fun applyDetailAction(
        task: TaskReference, action: DetailAction, date: LocalDate, repeatDue: LocalDate?, expectedDescendants: List<TaskReference>?,
    ) = applyDetailAction(task, action, date, repeatDue, expectedDescendants, calendar::today, ::update)

    private fun List<TaskRelations>.toSnapshot() = WorkspaceSnapshot(
        tasks = map { it.task.toTask() },
        arrangements = flatMap { entry -> entry.arrangements.map(ArrangementRow::toArrangement) },
        repeatEvents = flatMap { entry -> entry.events.map(RepeatEventRow::toEvent) },
        ordinaryCompletedOn = mapNotNull { row -> row.task.completedOn?.let { row.task.id to LocalDate.parse(it) } }.toMap(),
    )

    suspend fun applyCommands(
        actions: List<JsonObject>, operationDate: LocalDate, guard: String, verifyDate: Boolean, seed: String,
    ) {
        val current = dao.readWorkspace().toSnapshot()
        val actualDate = calendar.today()
        if (verifyDate && actualDate != operationDate) throw InvalidTask(TaskError.DateChanged)
        val next = AgentCommands.applyGuarded(current, actions, operationDate, actualDate, guard, seed)
        if (next != current) persistChange(current, next)
    }

    suspend fun cardAcceptanceConflict(decision: CardDecision): TaskError? {
        val current = dao.readWorkspace().toSnapshot()
        return try {
            AgentCommands.previewCardAcceptance(current, decision, calendar.today())
            null
        } catch (failure: InvalidTask) {
            failure.error
        }
    }

    suspend fun applyStepsOnly(
        actions: List<JsonObject>, operationDate: LocalDate, guard: String, seed: String,
    ): RemainingAdjustment {
        val current = dao.readWorkspace().toSnapshot()
        val split = AgentCommands.acceptStepsOnly(current, actions, operationDate, calendar.today(), guard, seed)
        val preview = try {
            AgentCommands.apply(split.snapshot, split.remaining, operationDate, operationDate, seed)
        } catch (_: InvalidTask) {
            null
        } catch (_: ModelFailure) {
            null
        }
        val summary = buildList {
            add("已添加步骤 " + split.added.joinToString("、", transform = Task::title))
            if (split.remaining.isNotEmpty()) {
                add("待确认")
                add(describeProposal(split.remaining, split.snapshot, preview, operationDate, showTaskTitles = true))
            }
        }.joinToString("\n")
        val result = RemainingAdjustment(
            split.remaining,
            AgentCommands.guard(split.snapshot, split.remaining, operationDate),
            summary,
        )
        persistChange(current, split.snapshot)
        return result
    }

    private suspend fun update(operation: (WorkspaceSnapshot) -> WorkspaceSnapshot): TaskResult = try {
        database.withTransaction {
            val current = dao.readWorkspace().toSnapshot()
            persistChange(current, operation(current))
        }
        TaskResult.Saved
    } catch (failure: InvalidTask) {
        TaskResult.Failed(failure.error)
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

internal data class RemainingAdjustment(val commands: List<JsonObject>, val guard: String, val summary: String)
