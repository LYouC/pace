package com.pace.app.feature.task.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.MainActivity
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.core.model.ModelSettingsStore
import com.pace.app.core.preferences.ThemeMode
import com.pace.app.core.time.DeviceCalendar
import com.pace.app.feature.task.agent.AgentCoordinator
import com.pace.app.feature.task.agent.FakeModelTransport
import com.pace.app.feature.task.data.PaceDatabase
import com.pace.app.feature.task.data.RoomChatStore
import com.pace.app.feature.task.data.RoomWorkspace
import com.pace.app.feature.task.data.WorkbenchPreferences
import com.pace.app.feature.task.domain.Workspace
import java.time.Clock
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyMarkdownTest {
    @Test
    fun assistantFormatsSplitMarkdownDuringGenerationAndInSavedConversation() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PaceDatabase::class.java).build()
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main.immediate)
        val preferencesName = "reply-markdown-test-${UUID.randomUUID()}"
        val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        val calendar = DeviceCalendar(Clock.systemUTC()) { ZoneOffset.UTC }
        val agent = AgentCoordinator(
            RoomChatStore(database), Workspace(RoomWorkspace(database, scope), calendar::today), calendar,
            WorkbenchPreferences(preferences),
            FakeModelTransport(listOf("**重点", "**", "\n\n```\n校验命令\n```\r", "\n\n1. 核对安排", "\n2. 发布"), 1_800),
            ModelSettingsStore(preferences), allowFake = true, scope = scope,
        )
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }

        suspend fun awaitNode(text: String): AccessibilityNodeInfo? = withTimeoutOrNull(10_000) {
            var node: AccessibilityNodeInfo? = null
            while (node == null) {
                automation.clearCache()
                node = automation.windows.firstNotNullOfOrNull { it.root?.findVisibleText(text) }
                if (node == null) delay(50)
            }
            node
        }

        fun touchNode(node: AccessibilityNodeInfo, command: (x: Int, y: Int) -> String) {
            val bounds = Rect().also(node::getBoundsInScreen)
            ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand(command(bounds.centerX(), bounds.centerY())),
            ).use { it.readBytes() }
        }

        try {
            withContext(Dispatchers.Main.immediate) {
                activity.setContent {
                    PaceTheme(ThemeMode.Dark) { AgentSheet(agent, ZoneOffset.UTC, onClose = {}, onModelSettings = {}) }
                }
            }
            val emptyConversation = "从一件想做的事开始"
            assertTrue("对话抽屉未就绪", awaitNode(emptyConversation) != null)
            val sessionId = requireNotNull(agent.activeSessionId.value)
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("请给出建议")) }
            assertTrue("生成中的回复应显示加粗文字，不显示星号", awaitNode("重点") != null)
            assertTrue("加粗片段应在本轮结束前可读", agent.running.value != null)
            assertTrue("跨分片的代码围栏应在生成中闭合", awaitNode("核对安排") != null)
            assertTrue("代码块后的列表应在本轮结束前可读", agent.running.value != null)
            withTimeout(10_000) { agent.running.first { it == null } }
            withContext(Dispatchers.Main.immediate) { agent.newSession() }
            assertTrue("切换会话应移除本轮预览", awaitNode(emptyConversation) != null)
            withContext(Dispatchers.Main.immediate) { agent.select(sessionId) }
            assertTrue("重开会话应按代码块和列表分别显示", awaitNode("校验命令") != null && awaitNode("核对安排") != null)
            val text = requireNotNull(awaitNode("重点")) { "重开会话后应显示加粗文字" }
            touchNode(text) { x, y -> "input swipe $x $y $x $y 650" }
            val copy = requireNotNull(awaitNode(context.getString(android.R.string.copy))) { "长按应显示系统复制" }
            touchNode(copy) { x, y -> "input tap $x $y" }
            val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
            withTimeout(5_000) {
                while (clipboard.primaryClip?.getItemAt(0)?.text?.toString() != "重点") delay(50)
            }
        } finally {
            withContext(Dispatchers.Main.immediate) { activity.finish() }
            job.cancelAndJoin()
            database.close()
            context.deleteSharedPreferences(preferencesName)
        }
    }

    private fun AccessibilityNodeInfo.findVisibleText(expected: String): AccessibilityNodeInfo? {
        if (isVisibleToUser && text?.toString()?.trimEnd() == expected) return this
        return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.findVisibleText(expected) }
    }
}
