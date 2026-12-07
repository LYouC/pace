package com.pace.app

import android.database.sqlite.SQLiteDatabase
import com.pace.app.data.ParentArrangementsMigration
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.agent.PreparedTurn
import com.pace.app.agent.RequestState
import com.pace.app.domain.DeleteTasksResult
import com.pace.app.domain.DetailAction
import com.pace.app.domain.DetailActionResult
import com.pace.app.data.PaceDatabase
import com.pace.app.data.RoomChatStore
import com.pace.app.data.RoomWorkspace
import com.pace.app.domain.Workspace
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TaskTree
import com.pace.app.domain.TodayAction
import com.pace.app.domain.WorkspaceCalendar
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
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
    private val calendar = WorkspaceCalendar(clock) { zone }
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
        assertEquals(mapOf(changed.id to wednesday), after.ordinaryCompletedOn)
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
        assertEquals(mapOf(check.id to wednesday), storage.readSnapshot().ordinaryCompletedOn)

        zone = ZoneId.of("Asia/Shanghai")
        val child = storage.readSnapshot().task(check.id)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(child.reference, true))
        assertEquals(wednesday, storage.readSnapshot().ordinaryCompletedOn[check.id])
        val report = storage.readSnapshot().task(initial.id)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(report.reference, true))
        val complete = storage.readSnapshot()
        assertTrue(complete.task(outline.id).done)
        assertEquals(mapOf(check.id to wednesday, report.id to thursday), complete.ordinaryCompletedOn)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(complete.task(report.id).reference, false))
        assertTrue(storage.readSnapshot().ordinaryCompletedOn.isEmpty())

        val reset = storage.readSnapshot().task(check.id)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            reset.reference, reset.title, "复核完成", null, null, null, emptyList(), progress = 4,
        )))
        assertEquals(mapOf(check.id to thursday), storage.readSnapshot().ordinaryCompletedOn)
        val open = storage.readSnapshot().task(report.id)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            open.reference, open.title, open.description, null, null, null, emptyList(),
            repeatRule = RepeatRule(RepeatFrequency.Daily),
        )))
        val repeated = storage.readSnapshot()
        assertTrue(repeated.ordinaryCompletedOn.isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(repeated.task(report.id).reference, true, thursday))
        val round = storage.readSnapshot()
        assertTrue(round.ordinaryCompletedOn.isEmpty())
        assertEquals(thursday, round.repeatEvents.single { it.taskId == report.id }.completedOn)
    }

    @Test
    fun freshDatabasePersistsWorkspaceAndConversationAfterReopen() = runBlocking {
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
                val chat = RoomChatStore(fresh)
                val session = chat.newSession()
                chat.saveDraft(session.id, "继续核对")
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                fresh.close()
            }
            val reopened = Room.databaseBuilder(context, PaceDatabase::class.java, name).build()
            try {
                val tasks = reopened.taskDao().readWorkspace().map { it.task.toTask() }
                assertEquals(listOf("报告", "核对材料"), tasks.map { it.title })
                assertEquals("report", tasks.last().parentId)
                assertEquals("继续核对", reopened.chatDao().latestSession()?.draft)
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun upgradeMovesUnfinishedStepScopeToParentAndPreservesRoundProgress() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "parent-arrangements-${UUID.randomUUID()}.db"
        val date = wednesday
        try {
            val fresh = Room.databaseBuilder(context, PaceDatabase::class.java, name).build()
            try {
                fresh.openHelper.writableDatabase.execSQL(
                    """INSERT INTO tasks (id, parentId, title, description, progress, version, showProgress)
                        VALUES ('report', NULL, '报告', '', 0, 0, 0),
                               ('outline', 'report', '提纲', '', 2, 0, 0),
                               ('sources', 'report', '材料', '', 0, 0, 0)""",
                )
            } finally {
                fresh.close()
            }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { legacy ->
                legacy.restoreLegacyArrangementColumn()
                legacy.execSQL(
                    "INSERT INTO arrangements VALUES (?, 'outline', 1, '列结构', 1, NULL), (?, 'sources', 2, '找资料', 0, NULL)",
                    arrayOf(date.toString(), date.toString()),
                )
                legacy.execSQL("INSERT INTO repeat_events VALUES ('outline', ?, 2, NULL, 1)", arrayOf(date.toString()))
                legacy.version = 2
            }
            val upgraded = Room.databaseBuilder(context, PaceDatabase::class.java, name)
                .addMigrations(ParentArrangementsMigration).build()
            try {
                val data = upgraded.taskDao().readWorkspace()
                val report = data.first { it.task.id == "report" }
                val outline = data.first { it.task.id == "outline" }
                val entry = report.arrangements.single()
                assertEquals(date.toString(), entry.date)
                assertEquals("列结构 · 找资料", entry.scope)
                assertTrue(entry.focused)
                assertTrue(data.filter { it.task.id != "report" }.all { it.arrangements.isEmpty() })
                assertEquals(2, outline.task.progress)
                assertEquals(2, outline.events.single().progress)
                assertFalse(outline.events.single().skipped)
            } finally {
                upgraded.close()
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

internal fun SQLiteDatabase.restoreLegacyArrangementColumn() {
    execSQL("ALTER TABLE arrangements ADD COLUMN deferredByTaskId TEXT")
    execSQL("UPDATE arrangements SET deferredByTaskId = taskId WHERE deferred = 1")
    execSQL("ALTER TABLE arrangements DROP COLUMN deferred")
}
