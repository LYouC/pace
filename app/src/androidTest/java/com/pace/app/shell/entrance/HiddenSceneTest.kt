package com.pace.app.shell.entrance

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.MainActivity
import com.pace.app.PaceApplication
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.ReminderOccurrence
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.reminder.ReminderTask
import com.pace.app.feature.task.reminder.uri
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenSceneTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val app = instrumentation.targetContext.applicationContext as PaceApplication
    private val original = app.preferences.hiddenScene.value
    private lateinit var activity: MainActivity

    private fun launch(enabled: Boolean, intent: Intent = Intent(app, MainActivity::class.java)) {
        app.preferences.setHiddenScene(enabled)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
    }

    @After
    fun close() {
        if (::activity.isInitialized) instrumentation.runOnMainSync { activity.finish() }
        app.preferences.setHiddenScene(original)
    }

    private fun find(vararg labels: String): AccessibilityNodeInfo? {
        fun AccessibilityNodeInfo.match(): AccessibilityNodeInfo? {
            if (isVisibleToUser && labels.any { text?.toString() == it || contentDescription?.toString() == it }) return this
            return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.match() }
        }
        automation.clearCache()
        return automation.rootInActiveWindow?.match()
    }

    private fun await(vararg labels: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            find(*labels)?.let { return it }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        error("未找到 ${labels.joinToString()}")
    }

    private fun drag(scene: AccessibilityNodeInfo, from: Float, to: Float) {
        val bounds = Rect().also { scene.getBoundsInScreen(it) }
        val night = scene.contentDescription.toString() == "湖上月色"
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.left + bounds.width() * x, bounds.top + bounds.height() * y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(automation.injectInputEvent(event, true))
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, if (night) 0.56f else 0.48f, from)
        send(MotionEvent.ACTION_MOVE, 0.55f, 0.52f)
        send(MotionEvent.ACTION_UP, if (night) 0.56f else 0.62f, to)
        instrumentation.waitForIdleSync()
    }

    @Test
    fun onlyDraggingFromLightToSkyRevealsWorkspace() {
        launch(enabled = true)
        val scene = await("晴风草甸", "湖上月色")
        assertNull(find("今日任务", "所有任务", "设置"))
        drag(scene, 0.71f, 0.12f)
        drag(scene, 0.88f, 0.33f)
        assertNull(find("设置"))
        drag(await("晴风草甸", "湖上月色"), 0.71f, 0.33f)
        await("设置")
    }

    @Test
    fun disabledGoesStraightToWorkspace() {
        launch(enabled = false)
        await("设置")
        assertNull(find("晴风草甸", "湖上月色"))
    }

    @Test
    fun workspaceOpensGlobalSettingsAndReturnsFromModelDialog() {
        fun click(label: String) {
            val target = generateSequence(await(label)) { it.parent }.first { it.isClickable }
            assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            automation.waitForIdle(200, 5_000)
        }

        launch(enabled = false)
        click("设置")
        val heading = await("工作台")
        if (find("模型设置") == null) {
            val list = generateSequence(heading) { it.parent }.first { it.isScrollable }
            assertTrue(list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            automation.waitForIdle(200, 5_000)
        }
        click("模型设置")
        await("HTTPS 服务地址")
        click("关闭模型设置")
        await("模型服务")
    }

    @Test
    fun reminderOpensDetailOnLaunch() = verifyReminder(alreadyOpen = false)

    @Test
    fun taskExtraAloneKeepsSceneUntilReminderArrives() = verifyReminder(alreadyOpen = true)

    private fun verifyReminder(alreadyOpen: Boolean) = runBlocking {
        val id = UUID.randomUUID().toString()
        val title = "核对车票"
        val edit = TaskEdit(null, title, "", null, null, null, emptyList(), newTaskId = id)
        check(app.workspace.editTask(edit) == TaskResult.Saved)
        try {
            val item = ReminderOccurrence(id, id, app.calendar.now().toLocalDateTime())
            val open = Intent(app, MainActivity::class.java).putExtra(ReminderTask, id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (alreadyOpen) {
                launch(enabled = true, intent = Intent(open))
                await("晴风草甸", "湖上月色")
                instrumentation.runOnMainSync { activity.startActivity(open.setData(item.uri())) }
            } else {
                launch(enabled = true, intent = open.setData(item.uri()))
            }
            await("任务详情")
            await(title)
            assertNull(find("晴风草甸", "湖上月色"))
        } finally {
            val task = app.workspace.read(app.calendar.today()).tree[id]!!
            app.workspace.applyDetailAction(task.reference, DetailAction.Delete, app.calendar.today(), null, emptyList())
        }
    }
}
