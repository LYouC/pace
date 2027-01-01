package com.pace.app.feature.task.ui

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.MainActivity
import com.pace.app.PaceApplication
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationLayoutTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PaceApplication
    private val originalScene = app.preferences.hiddenScene.value

    @Before
    fun startAtWorkspace() = app.preferences.setHiddenScene(false)

    @After
    fun restoreScene() = app.preferences.setHiddenScene(originalScene)

    @Test
    fun conversationOpensJustBelowSystemBarsWithoutKeyboard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )

        fun awaitButton(label: String): AccessibilityNodeInfo {
            fun AccessibilityNodeInfo.findButton(): AccessibilityNodeInfo? {
                if (isVisibleToUser && contentDescription?.toString() == label) return this
                return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.findButton() }
            }
            val deadline = SystemClock.uptimeMillis() + 5_000
            do {
                automation.clearCache()
                automation.rootInActiveWindow?.findButton()?.let { return it }
                SystemClock.sleep(50)
            } while (SystemClock.uptimeMillis() < deadline)
            error("未找到按钮「$label」")
        }

        try {
            val open = generateSequence(awaitButton("打开 Agent 对话")) { it.parent }.first { it.isClickable }
            assertTrue(open.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitButton("关闭 Agent 对话")
            automation.waitForIdle(500, 5_000)
            val close = Rect().also(awaitButton("关闭 Agent 对话")::getBoundsInScreen)
            val metrics = activity.windowManager.currentWindowMetrics
            val inset = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val safeTop = metrics.bounds.top + inset.top
            val gap = (close.top - safeTop) / activity.resources.displayMetrics.density
            assertTrue("关闭按钮距顶部安全区下沿 ${gap}dp", gap in 0f..24f)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
