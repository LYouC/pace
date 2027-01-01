package com.pace.app

import com.pace.app.agent.AgentContext
import com.pace.app.agent.AgentConversationContext
import com.pace.app.agent.AgentRuntime
import com.pace.app.agent.applyAgentProposal
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ModelSettings
import com.pace.app.data.InMemoryWorkspace
import com.pace.app.data.MessageRow
import com.pace.app.domain.Importance
import com.pace.app.domain.Task
import com.pace.app.domain.TaskResult
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.WorkspaceView
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AgentLiveServiceTest {
    private val today = LocalDate.of(2026, 12, 7)
    private val report = Task("report-test", "模拟月报", expectedEnd = today)
    private val snapshot = WorkspaceSnapshot(tasks = listOf(report))

    @Test
    fun modelCanAnswerAnOrdinaryQuestion() = runBlocking {
        val turn = send("只回答一个词：现在的月份是什么？用中文数字加「月」。")
        assertTrue(turn.text.contains("十二月") || turn.text.contains("12月"))
        assertTrue(turn.proposals.isEmpty())
    }

    @Test
    fun modelCanProposeChangingMultipleTasksTogether() = runBlocking {
        val turn = send(
            "请按一个方案直接给我待确认的变更卡：把现有「模拟月报」的预计结束日改为 2026-12-11，" +
                "并新建独立任务「模拟核对」，它的预计结束日是 2026-12-10。这两件事要在一个方案里一起确认。"
        )
        val plan = turn.proposals.single()
        assertEquals(setOf("模拟月报", "模拟核对"), plan.tasks.map { it.title }.toSet())
        assertTrue(plan.tasks.single { it.id == report.id }.changes.contains("2026-12-11"))
        assertEquals(listOf(report), snapshot.tasks)
    }

    @Test
    fun modelCanCreateAnImportantTaskDueToday() = runBlocking {
        val workspace = InMemoryWorkspace { today }
        val turn = send("添加一个新的任务，准备总结心得，今天必须完成，很重要", workspace.readSnapshot())
        assertTrue(turn.text.isNotBlank())
        assertEquals(TaskResult.Saved, workspace.operations.applyAgentProposal(turn.proposals.single()))
        val task = workspace.readSnapshot().tasks.single()
        assertEquals("准备总结心得", task.title)
        assertEquals(today, task.expectedEnd)
        assertTrue(task.importance == Importance.High || task.importance == Importance.Critical)
        assertFalse(task.done)
    }

    private suspend fun send(text: String, workspace: WorkspaceSnapshot = snapshot): com.pace.app.agent.PreparedTurn {
        assumeTrue("Set PACE_TEST_LIVE_AGENT=1 to run the configured model", System.getenv("PACE_TEST_LIVE_AGENT") == "1")
        val file = sequenceOf(File(".env.agent.local"), File("../.env.agent.local")).firstOrNull(File::isFile)
            ?: error("Missing local model configuration")
        val settings = file.readLines().mapNotNull { line ->
            val key = line.substringBefore('=', "").trim()
            if (key !in setOf("XIXU_BASE_URL", "XIXU_MODEL", "XIXU_API_KEY")) return@mapNotNull null
            key to line.substringAfter('=').trim().removeSurrounding("\"").removeSurrounding("'")
        }.toMap()
        val model = ModelCredentials(
            ModelSettings(settings.getValue("XIXU_BASE_URL"), settings.getValue("XIXU_MODEL"), true),
            settings.getValue("XIXU_API_KEY"),
        )
        val focusedId = workspace.tasks.singleOrNull()?.id
        val message = MessageRow("live-test", "test", "User", text, 0, false, focusedId, "Running")
        val context = AgentContext(
            WorkspaceView(workspace, today), today.atTime(10, 0).atZone(ZoneId.of("Asia/Shanghai")),
            focusedId, null, "", text,
        )
        return withTimeout(120_000L) {
            AgentRuntime().respond(
                model, message, context, AgentConversationContext(recent = listOf(message)),
                readConversation = { _, _ -> emptyList() }, onPreview = {},
            )
        }
    }
}
