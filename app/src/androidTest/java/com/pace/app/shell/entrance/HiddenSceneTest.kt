package com.pace.app.shell.entrance

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.MainActivity
import com.pace.app.PaceApplication
import com.pace.app.feature.diary.DiaryEntry
import com.pace.app.feature.diary.fullDate
import com.pace.app.feature.diary.monthDay
import com.pace.app.feature.diary.weekday
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.ReminderOccurrence
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.reminder.ReminderTask
import com.pace.app.feature.task.reminder.uri
import java.util.UUID
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun find(vararg labels: String, button: Boolean = false): AccessibilityNodeInfo? {
        fun AccessibilityNodeInfo.match(): AccessibilityNodeInfo? {
            if (isVisibleToUser && labels.any { text?.toString() == it || contentDescription?.toString() == it }) {
                if (!button) return this
                generateSequence(this) { it.parent }.firstOrNull { it.isClickable || it.isSelected }?.let { return it }
            }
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

    private fun drag(
        scene: AccessibilityNodeInfo, from: Float, to: Float, reverse: Boolean = false,
        right: Float? = null,
    ) {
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
        val sky = if (night) 0.56f else 0.62f
        val light = if (night) 0.56f else 0.48f
        send(MotionEvent.ACTION_DOWN, if (reverse) sky else light, from)
        if (right != null) {
            send(MotionEvent.ACTION_MOVE, light + .31f, from)
            send(MotionEvent.ACTION_UP, light + right, to)
        } else {
            send(MotionEvent.ACTION_MOVE, 0.55f, 0.52f)
            send(MotionEvent.ACTION_UP, if (reverse) light else sky, to)
        }
        instrumentation.waitForIdleSync()
    }

    private fun click(label: String) {
        val target = generateSequence(await(label)) { it.parent }.first { it.isClickable }
        assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        automation.waitForIdle(250, 5_000)
    }

    private fun tap(label: String, times: Int) {
        val rect = Rect().also { await(label).getBoundsInScreen(it) }
        repeat(times) {
            val time = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                assertTrue(automation.injectInputEvent(event, true))
                event.recycle()
            }
            SystemClock.sleep(50)
        }
    }

    private fun enterDiary(checkOtherTaps: Boolean = false) {
        drag(await("晴风草甸", "湖上月色"), 0.33f, 0.71f, reverse = true)
        await("PACE")
        SystemClock.sleep(480)
        assertNull(find("写日记", "设置", "所有任务"))
        if (checkOtherTaps) {
            tap("PACE", 2)
            tap("开发者", 1)
            tap("PACE", 1)
            SystemClock.sleep(600)
            tap("PACE", 2)
            assertNull(find("写日记"))
            tap("关于 ", 1)
        }
        tap("PACE", 3)
        await("写日记")
        assertNull(find("设置", "所有任务"))
        instrumentation.runOnMainSync {
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
    }

    @Test
    fun reverseGestureTitleTapsAndCalendarReturn() = runBlocking<Unit> {
        val day = app.calendar.today()
        val diary = app.diary
        val sample = DiaryEntry(day = day, time = LocalTime.of(22, 55), body = "楼下的风停了。")
        val other = sample.copy(title = "窗台", time = LocalTime.of(16, 20), body = "薄荷冒出了两片新叶。")
        val earlier = sample.copy(day = day.minusDays(1), body = "风吹过湖面。")
        check(diary.draft(day, 0) == null && diary.draft(earlier.day, 0) == null)
        val ids = listOf(sample, other, earlier).map { diary.save(it) }
        try {
            launch(true)
            enterDiary(checkOtherTaps = true)
            await(sample.body)
            click(day.monthDay)
            await("2 篇")
            click("展开年历")
            await("收起年历")
            click("收起年历")
            await("2 篇")
            click(sample.body)
            await("编辑日记")
            click("返回")
            await("2 篇")
            click("返回")
            await("换一句")
            click("返回")
            await("PACE")
            click("返回")
            await("晴风草甸", "湖上月色")
        } finally {
            for (id in ids) diary.delete(requireNotNull(diary.read(id)))
        }
    }

    @Test
    fun yearSelectsLastWrittenDayAndEmptyDateCanBeBackfilled() = runBlocking<Unit> {
        val today = app.calendar.today()
        val day = today.minusYears(2).withDayOfYear(12)
        val previous = day.minusDays(1)
        val empty = day.minusDays(2)
        val diary = app.diary
        val entry = DiaryEntry(day = day, time = LocalTime.of(22, 55), body = "落日沉入湖面。")
        check(diary.draft(empty, 0) == null && diary.draft(day, 0) == null && diary.draft(previous, 0) == null)
        val ids = listOf(entry, entry.copy(day = previous, body = "去看山。")).map { diary.save(it) }
        try {
            launch(true)
            enterDiary()
            click(today.monthDay)
            click("展开年历")
            click("上一年")
            click("上一年")
            click("${day.year}年1月，11日、12日 有日记")
            await(entry.body)
            click("${previous.fullDate}，${previous.weekday}，有日记")
            await("去看山。")
            assertNull(find(entry.body))
            click("${empty.fullDate}，${empty.weekday}，无日记")
            await("这一天没有写日记")
            assertNull(find("去看山。"))
            click("补写日记")
            await("写下此刻的想法…")
            click("返回")
            await("这一天没有写日记")
            assertNull(diary.draft(empty, 0))
        } finally {
            for (id in ids) diary.delete(requireNotNull(diary.read(id)))
        }
    }

    @Test
    fun writingSurvivesBackgroundAndSavesOnlyAfterConfirmation() = runBlocking {
        val day = app.calendar.today()
        val diary = app.diary
        val sample = "车站旁的树开花了。"
        check(diary.draft(day, 0) == null)
        val before = diary.summaries().first().map { it.id }
        try {
            launch(true)
            enterDiary()
            click("写日记")
            await("写下此刻的想法…")
            automation.waitForIdle(350, 5000)
            val input = requireNotNull(automation.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))
            assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, sample)
            }))
            await("保存日记")
            instrumentation.runOnMainSync { activity.moveTaskToBack(true) }
            SystemClock.sleep(800)
            automation.executeShellCommand("am start -W --activity-single-top -n com.pace.app/.MainActivity")
                .use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
            enterDiary()
            await("继续写 · ${day.fullDate}")
            assertTrue(diary.summaries().first().map { it.id } == before)
            click("写日记")
            await("保存日记")
            click("返回")
            click("继续写")
            click("保存日记")
            await("换一句")
            click(sample)
            await("删除日记")
            assertNull(diary.draft(day, 0))
            click("删除日记")
            click("删除")
            await("换一句")
            assertTrue(diary.summaries().first().map { it.id } == before)
        } finally {
            diary.discard(day, 0)
            diary.summaries().first().filter { it.id !in before && it.preview == sample }
                .forEach { diary.delete(requireNotNull(diary.read(it.id))) }
        }
    }

    @Test
    fun ledgerRetainsPageAndBottomBarAcrossChatAndBackground() {
        launch(true)
        val scene = await("晴风草甸", "湖上月色")
        drag(scene, .71f, .71f, right = .05f)
        drag(scene, .89f, .89f, right = .30f)
        assertNull(find("今日记账"))
        drag(scene, .71f, .71f, right = .28f)
        await("记账")
        SystemClock.sleep(500)
        fun bottom() = listOf("今日记账", "历史统计", "设置", "AI 对话").associateWith { label ->
            Rect().also(checkNotNull(find(label, button = true)) { label }::getBoundsInScreen)
        }
        val original = bottom()
        click("历史统计")
        await("分类统计")
        click("上个月")
        click("收支明细")
        assertEquals(original, bottom())
        click("设置")
        await("分类与标签")
        assertEquals(original, bottom())
        click("AI 对话")
        await("记账对话")
        click("收起对话")
        click("分类与标签")
        await("新增分类")
        assertEquals(original, bottom())
        instrumentation.runOnMainSync { activity.moveTaskToBack(true) }
        SystemClock.sleep(650)
        automation.executeShellCommand("am start -W --activity-single-top -n com.pace.app/.MainActivity")
            .use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        await("新增分类")
        click("返回设置")
        click("模型设置")
        await("HTTPS 服务地址")
        click("关闭模型设置")
        click("今日记账")
        await("近 7 天支出")
    }

    @Test
    fun ledgerBackfillEditAndDelete() = runBlocking<Unit> {
        val dao = app.ledger.ledger()
        val before = dao.read()
        val yesterday = app.calendar.today().minusDays(1)
        launch(true)
        drag(await("晴风草甸", "湖上月色"), .71f, .71f, right = .30f)
        await("记账")
        SystemClock.sleep(550)
        try {
            click("${yesterday.dayOfMonth}日")
            await("回到今天")
            click("记账")
            click("2")
            click("8")
            click("全部")
            click("管理分类与标签")
            click("返回记账")
            await("支出分类")
            click("交通")
            await("28")
            click("保存")
            await("−28.00")
            val item = (dao.read().items - before.items.keys).values.single()
            assertEquals(yesterday, item.day)
            assertEquals(2800L, item.amount)
            click("回到今天")
            click("−28.00")
            click("收入")
            click("3")
            click("0")
            click("保存")
            await("+30.00")
            val updated = dao.read()
            assertTrue(updated.income(updated.items.getValue(item.id)))
            click("+30.00")
            click("删除账目")
            click("删除")
            assertEquals(before, dao.read())
            click("选择日期")
            click("上个月")
            click("今天")
            await("近 7 天支出")
        } finally {
            val latest = dao.read()
            val inserted = (latest.items - before.items.keys).values.singleOrNull()
            if (inserted != null && inserted.amount in listOf(2800L, 3000L)) {
                dao.commit(latest, latest.delete(inserted.id))
            }
        }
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
    fun workspaceKeepsFourButtonsInPlaceAcrossTabs() {
        fun bottomBar() = listOf("今日任务", "所有任务", "设置", "打开 Agent 对话").associateWith { label ->
            val button = checkNotNull(find(label, button = true)) { "底栏缺少「$label」" }
            Rect().also(button::getBoundsInScreen)
        }

        launch(enabled = false)
        await("打开 Agent 对话")
        val initial = bottomBar()
        click("所有任务")
        await("搜索任务")
        assertEquals(initial, bottomBar())
        click("设置")
        await("工作台")
        assertEquals(initial, bottomBar())
        click("打开 Agent 对话")
        click("关闭 Agent 对话")
        await("工作台")
        assertEquals(initial, bottomBar())
    }

    @Test
    fun workspaceOpensGlobalSettingsAndReturnsFromModelDialog() {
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

    @Test
    fun reminderReplacesPrivatePages() = verifyReminder(alreadyOpen = true, fromDiary = true)

    private fun verifyReminder(alreadyOpen: Boolean, fromDiary: Boolean = false) = runBlocking {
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
                if (fromDiary) enterDiary()
                instrumentation.runOnMainSync { activity.startActivity(open.setData(item.uri())) }
            } else {
                launch(enabled = true, intent = open.setData(item.uri()))
            }
            await("任务详情")
            await(title)
            assertNull(find("晴风草甸", "湖上月色"))
            if (fromDiary) {
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                await("设置")
                assertNull(find("写日记", "PACE"))
            }
        } finally {
            val task = app.workspace.read(app.calendar.today()).tree[id]!!
            app.workspace.applyDetailAction(task.reference, DetailAction.Delete, app.calendar.today(), null, emptyList())
        }
    }
}
