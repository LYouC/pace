package com.pace.app.feature.task.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.core.time.DeviceCalendar
import com.pace.app.feature.task.agent.PreparedTurn
import com.pace.app.feature.task.agent.RequestState
import com.pace.app.feature.task.domain.Completion
import com.pace.app.feature.task.domain.DeleteTasksResult
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.DetailActionResult
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.RepeatPlan
import com.pace.app.feature.task.domain.RepeatRule
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.TaskTree
import com.pace.app.feature.task.domain.TodayAction
import com.pace.app.feature.task.domain.Workspace
import com.pace.app.feature.task.domain.WorkspaceSnapshot
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RoomAcceptanceTest {
    private val wednesday = LocalDate.of(2026, 12, 9)
    private val thursday = wednesday.plusDays(1)
    private var zone = ZoneId.of("America/Los_Angeles")
    private val clock = Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC)
    private val calendar = DeviceCalendar(clock) { zone }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var database: PaceDatabase
    private lateinit var storage: RoomWorkspace
    private lateinit var workspace: Workspace
    private lateinit var chats: RoomChatStore

    @Before
    fun openDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, PaceDatabase::class.java).build()
        storage = RoomWorkspace(database, scope)
        workspace = Workspace(storage, calendar::today)
        chats = RoomChatStore(database)
    }

    @After
    fun closeDatabase() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        if (::database.isInitialized) database.close()
    }

    @Test
    fun detailActionReturnsItsCommittedRevisionForTheRemainingDraft() = runBlocking {
        val original = create("detail", "报告")
        val result = workspace.applyDetailAction(original.reference, DetailAction.Complete, wednesday, null)
            as DetailActionResult.Applied
        val completed = result.task
        assertTrue(completed.done)
        val draft = TaskEdit(completed.reference, "报告", "说明草稿", null, null, null, emptyList())
        assertEquals(TaskResult.Saved, workspace.editTask(draft))
        val persisted = readWorkspace().tasks.single()
        assertEquals("说明草稿", persisted.description)
        assertTrue(persisted.done)
        val stale = workspace.applyDetailAction(completed.reference, DetailAction.Restore, wednesday, null)
        assertEquals(DetailActionResult.Failed(TaskError.Changed), stale)
        assertTrue(readWorkspace().tasks.single().done)
    }

    @Test
    fun deletingADetailStepReturnsOnlyItsParentRevisionChange() = runBlocking {
        val setup = TaskEdit(null, "报告", "", null, null, null, listOf("核对数字", "审核结论"), newTaskId = "report")
        assertEquals(TaskResult.Saved, workspace.editTask(setup))
        val tasks = readWorkspace().tasks.associateBy(Task::title)
        val parent = tasks.getValue("报告")
        val first = tasks.getValue("核对数字")
        val second = tasks.getValue("审核结论")
        val deletion = workspace.applyDetailAction(first.reference, DetailAction.Delete, wednesday, null, emptyList())
            as DetailActionResult.Deleted
        val revision = requireNotNull(deletion.parentRevision)
        assertEquals(parent.reference, revision.before)
        assertEquals(readWorkspace().tasks.single { it.id == parent.id }.reference, revision.after)
        val draft = setup.copy(task = parent.reference, description = "原表单的说明", steps = emptyList())
        assertEquals(TaskResult.Failed(TaskError.Changed), workspace.editTask(draft))
        assertEquals(TaskResult.Saved, workspace.editTask(draft.copy(task = revision.after)))

        val afterDraft = readWorkspace().tasks.single { it.id == parent.id }
        assertEquals(TaskResult.Saved, workspace.editTask(draft.copy(task = afterDraft.reference, title = "另一处修改的名称")))
        val afterRename = readWorkspace().tasks.single { it.id == parent.id }
        val secondDeletion = workspace.applyDetailAction(second.reference, DetailAction.Delete, wednesday, null, emptyList())
            as DetailActionResult.Deleted
        assertEquals(afterRename.reference, secondDeletion.parentRevision?.before)
        assertEquals(TaskResult.Failed(TaskError.Changed), workspace.editTask(draft.copy(task = afterDraft.reference)))
        val persisted = readWorkspace().tasks.single()
        assertEquals("另一处修改的名称", persisted.title)
        assertEquals("原表单的说明", persisted.description)
    }

    @Test
    fun deletingFromTheListOrDetailsRechecksDeepStepsInTheWriteTransaction() = runBlocking {
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "报告", "", null, null, null, listOf("整理提纲"), newTaskId = "report"),
        ))
        fun WorkspaceSnapshot.byTitle(title: String) = tasks.single { it.title == title }
        suspend fun insertLegacyStep(parentId: String, id: String, title: String) {
            val parent = database.taskDao().readWorkspace().single { it.task.id == parentId }.task
            database.taskDao().insertTasks(listOf(parent.copy(
                id = id, parentId = parentId, title = title, description = "", version = 0,
            )))
        }
        val first = readWorkspace()
        val outline = first.byTitle("整理提纲")
        insertLegacyStep(outline.id, "discussion", "列讨论问题")
        val before = readWorkspace()
        val root = before.byTitle("报告")
        val leaf = before.byTitle("列讨论问题")
        val listConfirmation = TaskTree(before.tasks).deletionRequest(root.reference)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            leaf.reference, leaf.title, "另一次会话刚保留的成果", null, null, null, emptyList(),
        )))
        val afterEdit = readWorkspace()
        assertEquals(root.reference, afterEdit.byTitle("报告").reference)
        assertEquals(DeleteTasksResult(errors = listOf(TaskError.Changed)), workspace.deleteTasks(listOf(listConfirmation)))
        assertEquals(afterEdit, readWorkspace())

        val detailConfirmation = TaskTree(afterEdit.tasks).deletionRequest(root.reference)
        val edited = afterEdit.byTitle("列讨论问题")
        insertLegacyStep(edited.id, "evidence", "整理新证据")
        val afterAdd = readWorkspace()
        assertEquals(root.reference, afterAdd.byTitle("报告").reference)
        assertEquals(DetailActionResult.Failed(TaskError.Changed), workspace.applyDetailAction(
            detailConfirmation.task, DetailAction.Delete, wednesday, null, detailConfirmation.descendants,
        ))
        assertEquals(afterAdd, readWorkspace())

        val fresh = TaskTree(afterAdd.tasks).deletionRequest(root.reference)
        val independent = create("unrelated", "独立任务")
        val deletion = workspace.deleteTasks(listOf(fresh))
        assertTrue(deletion.errors.isEmpty())
        assertEquals(afterAdd.tasks.map { it.id }.toSet(), deletion.removedIds.toSet())
        assertEquals(listOf(independent), readWorkspace().tasks)
    }

    @Test
    fun batchDeletionKeepsFailedBranchesAndCommitsAnIndependentBranchAfterAWriteFailure() = runBlocking {
        val blocked = create("blocked", "写入失败")
        val removed = create("removed", "可以删除")
        val changed = create("changed", "已有更新")
        val stored = storage.readSnapshot()
        val tree = TaskTree(stored.tasks)
        val requests = listOf(removed, blocked, changed).map { tree.deletionRequest(it.reference) }
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(changed.reference, true))
        assertEquals(TaskResult.Saved, workspace.changeToday(removed.reference, wednesday, TodayAction.Enqueue))
        assertEquals(TaskResult.Saved, workspace.changeToday(blocked.reference, wednesday, TodayAction.Enqueue))
        database.withTransaction {
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER block_selected_task BEFORE DELETE ON tasks
                WHEN OLD.id = 'blocked' BEGIN SELECT RAISE(ABORT, 'test write failure'); END
                """.trimIndent(),
            )
        }

        val result = workspace.deleteTasks(requests)
        assertEquals(listOf(removed.id), result.removedIds)
        assertEquals(listOf(TaskError.Storage, TaskError.Changed), result.errors)
        val after = storage.readSnapshot()
        assertEquals(setOf(blocked.id, changed.id), after.tasks.map(Task::id).toSet())
        assertTrue(after.tasks.single { it.id == changed.id }.done)
        assertEquals(listOf(blocked.id), after.arrangements.map { it.taskId })
        assertEquals(mapOf(changed.id to Completion(wednesday, 1)), after.ordinaryCompletions)
    }

    @Test
    fun ordinaryCompletionDateFollowsExplicitTransitionsAndKeepsRepeatHistorySeparate() = runBlocking {
        val initial = create("report", "报告")
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            initial.reference, initial.title, "保留的说明", null, null, null, listOf("核对材料", "整理提纲"),
        )))
        fun WorkspaceSnapshot.task(id: String) = tasks.single { it.id == id }
        val before = storage.readSnapshot()
        val check = before.tasks.single { it.title == "核对材料" }
        val outline = before.tasks.single { it.title == "整理提纲" }
        assertEquals(TaskResult.Saved, workspace.setProgress(check.reference, 4))
        assertEquals(mapOf(check.id to Completion(wednesday, 1)), storage.readSnapshot().ordinaryCompletions)

        zone = ZoneId.of("Asia/Shanghai")
        val child = storage.readSnapshot().task(check.id)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(child.reference, true))
        assertEquals(Completion(wednesday, 1), storage.readSnapshot().ordinaryCompletions[check.id])
        val report = storage.readSnapshot().task(initial.id)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(report.reference, true))
        val complete = storage.readSnapshot()
        assertTrue(complete.task(outline.id).done)
        assertEquals(mapOf(check.id to Completion(wednesday, 1), report.id to Completion(thursday, 2)), complete.ordinaryCompletions)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(complete.task(report.id).reference, false))
        assertTrue(storage.readSnapshot().ordinaryCompletions.isEmpty())

        val reset = storage.readSnapshot().task(check.id)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            reset.reference, reset.title, "复核完成", null, null, null, emptyList(), progress = 4,
        )))
        assertEquals(thursday, storage.readSnapshot().ordinaryCompletions.getValue(check.id).date)
        val open = storage.readSnapshot().task(report.id)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            open.reference, open.title, open.description, null, null, null, emptyList(),
            repeatRule = RepeatRule(RepeatFrequency.Daily),
        )))
        val repeated = storage.readSnapshot()
        assertTrue(repeated.ordinaryCompletions.isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(repeated.task(report.id).reference, true, thursday))
        val round = storage.readSnapshot()
        assertTrue(round.ordinaryCompletions.isEmpty())
        assertEquals(thursday, round.repeatEvents.single { it.taskId == report.id }.completedOn)
    }

    @Test
    fun reminderPersistenceAndCascade() = runBlocking {
        val reminder = Reminder("r", null, LocalTime.NOON).onDay(thursday, null)
        val edit = TaskEdit(null, "锻炼", "", null, null, null, emptyList(), newTaskId = "run",
            repeatRule = RepeatRule(RepeatFrequency.Daily), reminders = listOf(reminder))
        assertEquals(TaskResult.Saved, workspace.editTask(edit))
        assertEquals(reminder, storage.readSnapshot().tasks.single().reminders.single())
        val later = Workspace(storage, { thursday })
        later.settleReminders()
        assertEquals(wednesday.atTime(12, 0), storage.readSnapshot().history.single().at)
        val current = storage.readSnapshot().tasks.single()
        later.applyDetailAction(current.reference, DetailAction.Delete, thursday, null, emptyList())
        assertTrue(storage.readSnapshot().history.isEmpty())
        for (table in listOf("reminder_overrides", "reminders", "reminder_history")) {
            database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use {
                it.moveToFirst()
                assertEquals(0, it.getInt(0))
            }
        }
    }

    @Test
    fun versionOneUpgradePreservesWorkspaceAndConversation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "workspace-${UUID.randomUUID()}.db"
        try {
            val fresh = Room.databaseBuilder(context, PaceDatabase::class.java, name).build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val freshStorage = RoomWorkspace(fresh, scope)
                val room = Workspace(freshStorage, calendar::today)
                assertTrue(freshStorage.readSnapshot().tasks.isEmpty())
                assertEquals(TaskResult.Saved, room.editTask(
                    TaskEdit(null, "报告", "背景", null, null, null, listOf("核对材料"), newTaskId = "report"),
                ))
                for (id in listOf("daily", "other")) {
                    val rule = if (id == "daily") RepeatRule(RepeatFrequency.Daily) else null
                    assertEquals(TaskResult.Saved, room.editTask(
                        TaskEdit(null, id, "", null, null, null, emptyList(), newTaskId = id, repeatRule = rule),
                    ))
                }
                for (id in listOf("other", "daily", "report")) {
                    val task = room.read(wednesday).tasks.single { it.id == id }
                    assertEquals(TaskResult.Saved, room.setTaskCompleted(task.reference, true, task.repeatSchedule?.let { wednesday }))
                }
                val chat = RoomChatStore(fresh)
                val session = chat.newSession()
                chat.saveDraft(session.id, "继续核对")
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                fresh.close()
            }
            // Recreate the v1 schema by removing only the three added tables.
            context.openOrCreateDatabase(name, 0, null).use { db ->
                for (table in listOf("reminder_overrides", "reminders", "reminder_history")) db.execSQL("DROP TABLE $table")
                db.version = 1
            }
            val reopened = Room.databaseBuilder(context, PaceDatabase::class.java, name)
                .addMigrations(ReminderMigration).build()
            val reopenedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val room = Workspace(RoomWorkspace(reopened, reopenedScope), calendar::today)
                val view = room.read(wednesday)
                assertEquals("report", view.tasks.single { it.title == "核对材料" }.parentId)
                assertEquals(listOf("report", "daily", "other"), view.plan.completedGroups.map { it.root.id })
                assertEquals(TaskResult.Saved, room.setTaskCompleted(view.tasks.single { it.id == "daily" }.reference, false, wednesday))
                assertEquals(listOf("report", "other"), room.read(wednesday).plan.completedGroups.map { it.root.id })
                assertEquals("继续核对", reopened.chatDao().latestSession()?.draft)
            } finally {
                reopenedScope.coroutineContext.job.cancelAndJoin()
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun conversationOrderAndRetryFollowWritesWhenTheWallClockMovesBack() = runBlocking {
        var now = Instant.parse("2026-12-09T15:00:00Z")
        val store = RoomChatStore(database) { now }
        val session = store.newSession()
        val first = requireNotNull(store.beginTurn(session.id, "先前失败", false, null))
        store.endTurn(first, RequestState.Failed)
        val other = store.newSession()
        val otherMessage = requireNotNull(store.beginTurn(other.id, "其他对话", false, null))
        store.endTurn(otherMessage, RequestState.Cancelled)

        now = Instant.parse("2026-12-09T14:00:00Z")
        val newer = requireNotNull(store.beginTurn(session.id, "时钟回拨后发送", false, null))
        store.endTurn(newer, RequestState.Failed)
        assertNull(store.retry(first))
        val retry = requireNotNull(store.retry(newer))
        assertEquals(newer.id, retry.id)
        assertEquals(newer.createdAt, retry.createdAt)

        now = Instant.parse("2026-12-09T13:00:00Z")
        store.commit(retry, PreparedTurn("最后写入的回复"))
        val messages = store.messages(session.id).first()
        assertEquals(listOf(first.id, newer.id, "${newer.id}-assistant"), messages.map { it.id })
        assertTrue(messages.zipWithNext().all { (a, b) -> a.createdAt > b.createdAt })
        assertEquals(listOf(newer.id, messages.last().id), store.recentMessages(session.id, 2).map { it.id })
        assertEquals(listOf(newer.id), store.earlierMessages(session.id, messages.last().id, 1).map { it.id })
        assertEquals(listOf(first.id), store.earlierMessages(session.id, newer.id, 1).map { it.id })
        assertTrue(store.earlierMessages(session.id, otherMessage.id, 1).isEmpty())
        assertNull(store.retry(first))
        val history = store.sessions.first()
        assertEquals(listOf(session.id, other.id), history.map { it.id })
        assertEquals(now.toEpochMilli(), history.first().updatedAt)
        assertTrue(history.first().updatedAt < history.last().updatedAt)
        assertEquals(session.id, store.initialSession(null).id)
    }

    private suspend fun create(
        id: String, title: String, expectedEnd: LocalDate? = null, rule: RepeatRule? = null,
    ): Task {
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, title, "", null, null, expectedEnd, emptyList(), newTaskId = id, repeatRule = rule),
        ))
        return readWorkspace().tasks.single { it.id == id }
    }

    private suspend fun readWorkspace(): WorkspaceSnapshot = storage.readSnapshot()

}
