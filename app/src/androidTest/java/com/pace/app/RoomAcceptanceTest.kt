package com.pace.app

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.agent.Adjustment
import com.pace.app.agent.AgentCommands
import com.pace.app.agent.CardDecision
import com.pace.app.agent.CardStatus
import com.pace.app.agent.PreparedTurn
import com.pace.app.agent.RequestState
import com.pace.app.data.DeleteTasksResult
import com.pace.app.data.DetailAction
import com.pace.app.data.DetailActionResult
import com.pace.app.data.PaceDatabase
import com.pace.app.data.RoomChatStore
import com.pace.app.data.RoomWorkspace
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.InvalidTask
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
    private lateinit var workspace: RoomWorkspace
    private lateinit var chats: RoomChatStore

    @Before
    fun openDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, PaceDatabase::class.java).build()
        workspace = RoomWorkspace(database, calendar, scope)
        chats = RoomChatStore(database, workspace)
    }

    @After
    fun closeDatabase() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        if (::database.isInitialized) database.close()
    }

    @Test
    fun crossingLocalMidnightRejectsOldRoundButKeepsOrdinaryCardDate() = runBlocking {
        val repeat = create("routine", "复习", rule = RepeatRule(RepeatFrequency.Daily))
        val report = create("report", "报告")
        val snapshot = readWorkspace()
        val repeatCard = adjustment(snapshot, repeat,
            """{"type":"setOccurrenceDone","mode":"proposal","taskId":"routine","dueDate":"$wednesday","done":true}""")
        val reportCard = adjustment(snapshot, report,
            """{"type":"adjustTask","mode":"proposal","taskId":"report","arrangements":[{"target":{"date":"$wednesday","scope":"整理材料"}}]}""")
        val session = chats.newSession()
        val request = requireNotNull(chats.beginTurn(session.id, "请先给我建议", false, null))
        chats.commit(request, PreparedTurn("有两项建议。", listOf(repeatCard, reportCard)))
        assertEquals(0, readWorkspace().arrangements.size)

        zone = ZoneId.of("Asia/Shanghai")
        assertEquals(thursday, calendar.today())
        val cards = chats.cards(session.id).first()
        chats.decideCard(cards.first().id, accept = true)
        assertEquals(CardStatus.Failed.name, database.chatDao().card(cards.first().id)?.status)
        assertEquals(CardStatus.Pending.name, database.chatDao().card(cards.last().id)?.status)
        assertTrue(readWorkspace().repeatEvents.isEmpty())

        chats.decideCard(cards.last().id, accept = true)
        chats.decideCard(cards.last().id, accept = true)
        val arranged = readWorkspace().arrangements.single()
        assertEquals(wednesday, arranged.date)
        assertEquals("整理材料", arranged.scope)
        assertEquals(CardStatus.Accepted.name, database.chatDao().card(cards.last().id)?.status)
    }

    @Test
    fun frequencyChangePreservesTodaysProgressAndRequiresReviewAfterMidnight() = runBlocking {
        val routine = create("routine", "复习", rule = RepeatRule(RepeatFrequency.Daily))
        assertEquals(TaskResult.Saved, workspace.setProgress(routine.reference, 2, wednesday))
        val original = readWorkspace()
        val session = chats.newSession()
        val request = requireNotNull(chats.beginTurn(session.id, "先给我几个复习频率选项", false, null))
        val keepWednesday = adjustment(original, routine,
            """{"type":"updateRecurrence","mode":"proposal","taskId":"routine","rule":{"frequency":"weekly","weekdays":[3,5]}}""")
        chats.commit(request, PreparedTurn("可以改为周三、周五。", listOf(keepWednesday)))
        val accepted = chats.cards(session.id).first().single()
        chats.decideCard(accepted.id, accept = true)
        assertEquals(CardStatus.Accepted.name, database.chatDao().card(accepted.id)?.status)
        val current = readWorkspace()
        assertEquals(original.repeatEvents, current.repeatEvents)
        val edited = current.tasks.single()
        val status = RepeatPlan(current.tasks, current.repeatEvents, current.arrangements, wednesday).status(edited)
        assertEquals(wednesday, status?.due)
        assertEquals(2, status?.progress)

        val second = requireNotNull(chats.beginTurn(session.id, "再给我一个选项", false, null))
        val changeAgain = adjustment(current, edited,
            """{"type":"updateRecurrence","mode":"proposal","taskId":"routine","rule":{"frequency":"weekly","weekdays":[4,5]}}""")
        chats.commit(second, PreparedTurn("也可以改为周四、周五。", listOf(changeAgain)))
        val expired = chats.cards(session.id).first().last()
        zone = ZoneId.of("Asia/Shanghai")
        assertEquals(thursday, calendar.today())
        chats.decideCard(expired.id, accept = true)
        val failed = requireNotNull(database.chatDao().card(expired.id))
        assertEquals(CardStatus.Failed.name, failed.status)
        assertEquals(TaskError.DateChanged.name, failed.error)
        assertEquals(current, readWorkspace())
    }

    @Test
    fun conflictingDestinationLeavesOrdinaryTaskAndBothArrangementsIntact() = runBlocking {
        val invoice = create("invoice", "发票", expectedEnd = wednesday)
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, wednesday, TodayAction.Enqueue))
        val card = adjustment(readWorkspace(), invoice,
            """{"type":"adjustTask","mode":"proposal","taskId":"invoice","patch":{"expectedDate":"$thursday"},
                "arrangements":[{"fromDate":"$wednesday","target":{"date":"$thursday","scope":"整理两张发票"}}]}""")
        val session = chats.newSession()
        val request = requireNotNull(chats.beginTurn(session.id, "建议调整发票", false, null))
        chats.commit(request, PreparedTurn("建议调整。", listOf(card)))
        zone = ZoneId.of("Asia/Shanghai")
        // Carrying the original entry already makes it pending. Re-enqueue it to create a new dated destination.
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, thursday, TodayAction.Defer))
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, thursday, TodayAction.Enqueue))
        val before = readWorkspace()

        val id = chats.cards(session.id).first().single().id
        chats.decideCard(id, accept = true)
        val failed = requireNotNull(database.chatDao().card(id))
        assertEquals(CardStatus.Failed.name, failed.status)
        assertFalse(failed.error.isNullOrEmpty())
        assertEquals(before, readWorkspace())
        assertEquals(wednesday, readWorkspace().tasks.single().expectedEnd)
    }

    @Test
    fun agreeingToOneCardLeavesTheOtherIndependentlyRejectable() = runBlocking {
        val invoice = create("invoice", "整理发票", expectedEnd = wednesday)
        val report = create("report", "报告")
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, wednesday, TodayAction.Enqueue))
        assertEquals(TaskResult.Saved, workspace.changeToday(report.reference, wednesday, TodayAction.Enqueue))
        val before = readWorkspace()
        val reschedule = adjustment(before, invoice,
            """{"type":"adjustTask","mode":"proposal","taskId":"invoice","patch":{"expectedDate":"$thursday"},
                "arrangements":[{"fromDate":"$wednesday","target":{"date":"$thursday"}}]}""")
        val narrow = adjustment(before, report,
            """{"type":"adjustTask","mode":"proposal","taskId":"report",
                "arrangements":[{"fromDate":"$wednesday","target":{"date":"$wednesday","scope":"先写提纲"}}]}""")
        val session = chats.newSession()
        val proposal = requireNotNull(chats.beginTurn(session.id, "给我两个方案", false, null))
        chats.commit(proposal, PreparedTurn("有两项建议。", listOf(reschedule, narrow)))
        assertEquals(before, readWorkspace())
        val (invoiceCard, reportCard) = chats.cards(session.id).first()
        val confirmation = requireNotNull(chats.beginTurn(session.id, "只接受发票调整", false, null))
        chats.commit(confirmation, PreparedTurn("发票调整已应用。", decisions = listOf(CardDecision(invoiceCard, true))))

        val applied = readWorkspace()
        assertEquals(thursday, applied.tasks.single { it.id == invoice.id }.expectedEnd)
        val invoiceArrangement = applied.arrangements.single { it.taskId == invoice.id }
        assertEquals(thursday, invoiceArrangement.date)
        assertEquals(invoice.title, invoiceArrangement.scope)
        assertEquals(CardStatus.Accepted.name, database.chatDao().card(invoiceCard.id)?.status)
        assertEquals(CardStatus.Pending.name, database.chatDao().card(reportCard.id)?.status)
        chats.decideCard(reportCard.id, accept = false)
        chats.decideCard(invoiceCard.id, accept = true)
        assertEquals(CardStatus.Rejected.name, database.chatDao().card(reportCard.id)?.status)
        assertEquals(applied, readWorkspace())
    }

    @Test
    fun rejectingRemainingArrangementKeepsTheAcceptedStepsAcrossMidnight() = runBlocking {
        val routine = create("routine", "复习", rule = RepeatRule(RepeatFrequency.Daily))
        val before = readWorkspace()
        val suggestion = adjustment(before, routine,
            """{"type":"split","mode":"proposal","taskId":"routine",
               "steps":[{"title":"整理错题","todayScope":"整理三道错题"}]}""")
        val session = chats.newSession()
        val proposal = requireNotNull(chats.beginTurn(session.id, "给我一个拆分方案", false, null))
        chats.commit(proposal, PreparedTurn("可以先整理错题。", listOf(suggestion)))
        val card = chats.cards(session.id).first().single()
        val confirmation = requireNotNull(chats.beginTurn(session.id, "只拆分", false, null))
        val reply = PreparedTurn("已添加步骤。", decisions = listOf(CardDecision(card, true, stepsOnly = true)))
        chats.commit(confirmation, reply)
        chats.commit(confirmation, reply)
        val split = readWorkspace()
        assertTrue(split.arrangements.isEmpty())
        assertEquals("整理错题", split.tasks.single { it.parentId == routine.id }.title)
        val pending = chats.cards(session.id).first().single()
        assertEquals(CardStatus.Pending.name, pending.status)
        assertTrue(pending.scope.contains("新安排 $wednesday · 整理三道错题"))

        zone = ZoneId.of("Asia/Shanghai")
        assertEquals(thursday, calendar.today())
        chats.decideCard(pending.id, accept = false)
        chats.decideCard(pending.id, accept = true)
        assertEquals(CardStatus.Rejected.name, database.chatDao().card(pending.id)?.status)
        assertEquals(split, readWorkspace())
    }

    @Test
    fun missingSourceRollsBackOtherConversationWritesAndSuppressesSuccessMessage() = runBlocking {
        val invoice = create("invoice", "整理发票", expectedEnd = wednesday)
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, wednesday, TodayAction.Enqueue))
        val original = readWorkspace()
        val suggestion = adjustment(original, invoice,
            """{"type":"adjustTask","mode":"proposal","taskId":"invoice","patch":{"expectedDate":"$thursday"},
                "arrangements":[{"fromDate":"$wednesday","target":{"date":"$thursday"}}]}""")
        val session = chats.newSession()
        val first = requireNotNull(chats.beginTurn(session.id, "建议改期", false, null))
        chats.commit(first, PreparedTurn("建议改到明天。", listOf(suggestion, suggestion)))
        val (conversationCard, manualCard) = chats.cards(session.id).first()
        val remove = listOf(command(
            """{"type":"adjustTask","mode":"direct","taskId":"invoice","arrangements":[{"fromDate":"$wednesday","target":null}]}""",
        ))
        database.withTransaction {
            workspace.applyCommands(remove, wednesday, AgentCommands.guard(original, remove, wednesday), true, "earlier")
        }
        val before = readWorkspace()
        val confirmation = requireNotNull(chats.beginTurn(session.id, "确认改期，另建周报", false, null))
        val direct = listOf(command("""{"type":"createTask","mode":"direct","title":"写周报"}"""))
        val error = runCatching {
            chats.commit(confirmation, PreparedTurn(
                "都完成了。",
                direct = direct,
                directGuard = AgentCommands.guard(before, direct, wednesday),
                date = wednesday,
                memory = "错误的成功摘要",
                decisions = listOf(CardDecision(conversationCard, true)),
            ))
        }.exceptionOrNull()
        assertEquals(TaskError.ArrangementSourceMissing, (error as? InvalidTask)?.error)
        assertEquals(before, readWorkspace())
        assertNull(database.chatDao().message("${confirmation.id}-assistant"))
        assertEquals("", chats.memory(session.id).summary)
        assertEquals(CardStatus.Failed.name, database.chatDao().card(conversationCard.id)?.status)
        assertEquals(TaskError.ArrangementSourceMissing.name, database.chatDao().card(conversationCard.id)?.error)
        chats.decideCard(manualCard.id, accept = true)
        assertEquals(TaskError.ArrangementSourceMissing.name, database.chatDao().card(manualCard.id)?.error)
        assertEquals(before, readWorkspace())
    }

    @Test
    fun stalePreviewKeepsRestoredAndAlreadyDecidedCardsIntact() = runBlocking {
        val invoice = create("invoice", "整理发票", expectedEnd = wednesday)
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, wednesday, TodayAction.Enqueue))
        val original = readWorkspace()
        val suggestion = adjustment(original, invoice,
            """{"type":"adjustTask","mode":"proposal","taskId":"invoice","patch":{"expectedDate":"$thursday"},
                "arrangements":[{"fromDate":"$wednesday","target":{"date":"$thursday"}}]}""")
        val session = chats.newSession()
        val first = requireNotNull(chats.beginTurn(session.id, "建议改期", false, null))
        chats.commit(first, PreparedTurn("建议改到明天。", listOf(suggestion, suggestion)))
        val (restoredCard, rejectedCard) = chats.cards(session.id).first()
        val remove = listOf(command(
            """{"type":"adjustTask","mode":"direct","taskId":"invoice","arrangements":[{"fromDate":"$wednesday","target":null}]}""",
        ))
        database.withTransaction {
            workspace.applyCommands(remove, wednesday, AgentCommands.guard(original, remove, wednesday), true, "remove")
        }
        val confirmation = requireNotNull(chats.beginTurn(session.id, "确认改期", false, null))
        val observed = readWorkspace()
        val conflict = runCatching {
            AgentCommands.previewCardAcceptance(observed, CardDecision(restoredCard, true), wednesday)
        }.exceptionOrNull()
        assertEquals(TaskError.ArrangementSourceMissing, (conflict as? InvalidTask)?.error)

        chats.decideCard(rejectedCard.id, accept = false)
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, wednesday, TodayAction.Enqueue))
        chats.commit(confirmation, PreparedTurn(
            "预演时原安排已不存在。",
            staleCardAcceptances = listOf(CardDecision(restoredCard, true), CardDecision(rejectedCard, true)),
        ))
        assertEquals(restoredCard, database.chatDao().card(restoredCard.id))
        assertEquals(CardStatus.Rejected.name, database.chatDao().card(rejectedCard.id)?.status)
        assertEquals(original, readWorkspace())

        chats.decideCard(restoredCard.id, accept = true)
        assertEquals(CardStatus.Accepted.name, database.chatDao().card(restoredCard.id)?.status)
        assertEquals(thursday, readWorkspace().arrangements.single().date)
    }

    @Test
    fun replayAndLateCancellationKeepCommittedTurnAndTask() = runBlocking {
        val session = chats.newSession()
        val request = requireNotNull(chats.beginTurn(session.id, "创建任务写周报", false, null))
        val actions = listOf(command("""{"type":"createTask","mode":"direct","title":"写周报"}"""))
        val reply = PreparedTurn(
            text = "已记录写周报",
            direct = actions,
            directGuard = AgentCommands.guard(readWorkspace(), actions, wednesday),
            date = wednesday,
        )

        chats.commit(request, reply)
        chats.endTurn(request, RequestState.Cancelled, "迟到的取消")
        chats.commit(request, reply)
        assertEquals("写周报", readWorkspace().tasks.single().title)
        assertEquals(listOf("创建任务写周报", reply.text), chats.recentMessages(session.id).map { it.text })
        assertEquals(RequestState.Completed.name, database.chatDao().message(request.id)?.state)
        assertNull(chats.retry(request))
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
        val first = readWorkspace()
        val outline = first.byTitle("整理提纲")
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            outline.reference, outline.title, "", null, null, null, listOf("列讨论问题"),
        )))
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
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            edited.reference, edited.title, edited.description, null, null, null, listOf("整理新证据"),
        )))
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
        val stored = workspace.readSnapshot()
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
        val after = workspace.readSnapshot()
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
        val before = workspace.readSnapshot()
        val check = before.tasks.single { it.title == "核对材料" }
        val outline = before.tasks.single { it.title == "整理提纲" }
        assertEquals(TaskResult.Saved, workspace.setProgress(check.reference, 4))
        assertEquals(mapOf(check.id to wednesday), workspace.readSnapshot().ordinaryCompletedOn)

        zone = ZoneId.of("Asia/Shanghai")
        val child = workspace.readSnapshot().task(check.id)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(child.reference, true))
        assertEquals(wednesday, workspace.readSnapshot().ordinaryCompletedOn[check.id])
        val report = workspace.readSnapshot().task(initial.id)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(report.reference, true))
        val complete = workspace.readSnapshot()
        assertTrue(complete.task(outline.id).done)
        assertEquals(mapOf(check.id to wednesday, report.id to thursday), complete.ordinaryCompletedOn)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(complete.task(report.id).reference, false))
        assertTrue(workspace.readSnapshot().ordinaryCompletedOn.isEmpty())

        val reset = workspace.readSnapshot().task(check.id)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            reset.reference, reset.title, "复核完成", null, null, null, emptyList(), progress = 4,
        )))
        assertEquals(mapOf(check.id to thursday), workspace.readSnapshot().ordinaryCompletedOn)
        val open = workspace.readSnapshot().task(report.id)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            open.reference, open.title, open.description, null, null, null, emptyList(),
            repeatRule = RepeatRule(RepeatFrequency.Daily),
        )))
        val repeated = workspace.readSnapshot()
        assertTrue(repeated.ordinaryCompletedOn.isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(repeated.task(report.id).reference, true, thursday))
        val round = workspace.readSnapshot()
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
                val room = RoomWorkspace(fresh, calendar, scope)
                assertTrue(room.readSnapshot().tasks.isEmpty())
                assertEquals(TaskResult.Saved, room.editTask(
                    TaskEdit(null, "报告", "背景", null, null, null, listOf("核对材料"), newTaskId = "report"),
                ))
                val chat = RoomChatStore(fresh, room)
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
    fun conversationOrderAndRetryFollowWritesWhenTheWallClockMovesBack() = runBlocking {
        var now = Instant.parse("2026-12-09T15:00:00Z")
        val store = RoomChatStore(database, workspace) { now }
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

    private suspend fun readWorkspace(): WorkspaceSnapshot = workspace.readSnapshot()

    private fun adjustment(snapshot: WorkspaceSnapshot, task: Task, json: String): Adjustment {
        val actions = listOf(command(json))
        return Adjustment(
            task.id, task.title, wednesday, "建议范围", "验证卡片事务",
            JsonArray(actions).toString(), AgentCommands.guard(snapshot, actions, wednesday),
        )
    }

    private fun command(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject
}
