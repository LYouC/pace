package com.pace.app.feature.task.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.MainActivity
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.core.preferences.ThemeMode
import com.pace.app.feature.task.domain.Arrangement
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TodayAction
import com.pace.app.feature.task.domain.WorkspaceSnapshot
import com.pace.app.feature.task.domain.WorkspaceView
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMenuTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val management = TaskManagement()
    private val events = mutableListOf<String>()
    private lateinit var activity: MainActivity

    private fun showPage(today: Boolean) {
        val date = LocalDate.of(2026, 12, 22)
        val snapshot = WorkspaceSnapshot(
            tasks = listOf(
                Task("a", "准备行李", expectedStart = date),
                Task("b", "收好雨伞", parentId = "a"),
                Task("c", "检查车票", expectedStart = date),
            ) + List(20) { Task("extra-$it", "备忘 $it") },
            arrangements = listOf(Arrangement(date, "a", 0, "准备行李")),
        )
        val state = TodayUiState(WorkspaceView(snapshot, date), ZoneOffset.UTC)
        val open: (Task) -> Unit = { events.add("open ${it.id}") }
        val move: (Task, TodayAction) -> Unit = { task, action -> events.add("$action ${task.id}") }
        val toggle: (Task, Boolean) -> Unit = { task, _ -> events.add("toggle ${task.id}") }
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        instrumentation.runOnMainSync {
            activity.setContent {
                PaceTheme(ThemeMode.Light) {
                    val list = rememberLazyListState()
                    if (today) {
                        TodayPage(state, null, {}, {}, open, toggle, { events.add("delete") }, move,
                            {}, { _, _ -> }, { _, _ -> }, {}, management, list)
                    } else {
                        TaskListPage(state, {}, open, toggle, { events.add("delete") }, move,
                            {}, { _, _ -> }, { _, _ -> }, management, list)
                    }
                }
            }
        }
    }

    @After
    fun close() {
        if (::activity.isInitialized) instrumentation.runOnMainSync { activity.finish() }
    }

    private fun bounds(label: String, window: Boolean = false): Rect {
        fun AccessibilityNodeInfo.findLabel(): AccessibilityNodeInfo? {
            if (isVisibleToUser && (text?.toString()?.trimEnd() == label || contentDescription?.toString() == label)) return this
            return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.findLabel() }
        }
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            automation.clearCache()
            val node = automation.windows.firstNotNullOfOrNull { it.root?.findLabel() }
            if (node != null) return Rect().also {
                if (window) node.window.getBoundsInScreen(it) else node.getBoundsInScreen(it)
            }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        error("未找到「$label」")
    }

    private fun touch(start: Rect, hold: Boolean = false, end: Rect = start, moveBeforeHold: Boolean = false) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, point: Rect) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                point.exactCenterX(), point.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(automation.injectInputEvent(event, true))
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, start)
        if (moveBeforeHold) send(MotionEvent.ACTION_MOVE, end)
        if (hold) SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 200L)
        if (start != end && !moveBeforeHold) {
            send(MotionEvent.ACTION_MOVE, end)
            if (!hold) {
                // End a short scroll at rest so a fling cannot carry the step off screen.
                SystemClock.sleep(120)
                send(MotionEvent.ACTION_MOVE, end)
            }
        }
        send(MotionEvent.ACTION_UP, end)
        instrumentation.waitForIdleSync()
        automation.waitForIdle(200, 5_000)
    }

    @Test
    fun allTasksOpensStepMenuNearTouchAndConfirmsDeletion() {
        showPage(today = false)
        val step = bounds("收好雨伞")
        touch(step, hold = true)
        val popup = bounds("编辑步骤", window = true)
        assertTrue("菜单应靠近长按位置 $step，实际为 $popup",
            abs(popup.left - step.centerX()) < step.height() && abs(popup.top - step.centerY()) < step.height())
        touch(bounds("删除步骤"))
        touch(bounds("取消"))
        touch(bounds("准备行李的更多操作"))
        touch(bounds("编辑任务"))
        touch(bounds("收好雨伞"))
        assertEquals(listOf("open a", "open b"), events)
    }

    @Test
    fun allTasksScrollsWithoutOpeningMenuOrDetails() {
        showPage(today = false)
        val step = bounds("收好雨伞")
        touch(step, end = bounds("准备行李"))
        val scrolled = bounds("收好雨伞")
        assertTrue(scrolled.top < step.top)
        touch(scrolled, hold = true)
        bounds("编辑步骤")
        assertTrue(events.isEmpty())
    }

    @Test
    fun movingOffTitleBeforeTimeoutCancelsLongPress() {
        showPage(today = false)
        val task = bounds("准备行李")
        val outside = Rect(task).apply { offset(bounds("准备行李的更多操作").centerX() - centerX(), 0) }
        touch(task, hold = true, end = outside, moveBeforeHold = true)
        touch(bounds("收好雨伞"))
        assertEquals(listOf("open b"), events)
    }

    @Test
    fun rightEdgeMenuDismissesAndLeavesControlsAndSelectionUsable() {
        showPage(today = false)
        val task = bounds("准备行李")
        val right = bounds("准备行李的更多操作").left - task.height()
        val press = Rect(task).apply { offset(right - centerX(), 0) }
        touch(press, hold = true)
        val popup = bounds("编辑任务", window = true)
        assertTrue("菜单应在触点 $right 左侧，实际为 $popup", abs(popup.right - right) < task.height())
        touch(Rect(task).apply { offset(0, -task.height() * 2) })
        touch(bounds("完成步骤 收好雨伞"))
        touch(bounds("准备行李 的步骤"))
        touch(bounds("准备行李 的步骤"))
        touch(bounds("管理"))
        touch(bounds("收好雨伞"), hold = true)
        assertEquals(listOf("b"), management.selected)
        assertEquals(listOf("toggle b"), events)
    }

    @Test
    fun todayDistinguishesSmallMovementFromCrossSectionDrag() {
        showPage(today = true)
        val task = bounds("准备行李")
        touch(task, hold = true, end = Rect(task).apply { offset(2, 2) })
        touch(bounds("编辑任务"))
        touch(task, hold = true, end = bounds("检查车票"))
        touch(bounds("检查车票"), hold = true, end = task)
        touch(bounds("收好雨伞"), hold = true)
        touch(bounds("编辑步骤"))
        assertEquals(listOf("open a", "Defer a", "Enqueue c", "open b"), events)
    }
}
