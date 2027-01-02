package com.pace.app.feature.diary

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.MainActivity
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.core.preferences.ThemeMode
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiaryCardTest {
    @Test fun timestampAndPreviewFitThreeLinesWithOrWithoutTitle() {
        val titled = DiarySummary(1, LocalDate.of(2027, 1, 1), LocalTime.of(8, 5),
            "冬日散步".repeat(20), "河边的树梢落满了雪。".repeat(20))
        val plain = DiarySummary(2, LocalDate.of(2026, 12, 29), LocalTime.of(22, 55),
            "", "路灯一盏盏亮起来了。".repeat(20))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val ready = CountDownLatch(1)
        val layouts = mutableListOf<TextLayoutResult>()
        lateinit var root: RootForTest
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    root = LocalView.current as RootForTest
                    PaceTheme(ThemeMode.System) {
                        LazyColumn(Modifier.safeDrawingPadding().onGloballyPositioned { ready.countDown() }) {
                            diaryCards(listOf(titled, plain)) {}
                        }
                    }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                for (node in root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
        fun checkText(text: String, lines: Int, ellipsized: Boolean) {
            val layout = layouts.single { it.layoutInput.text.text == text }
            assertEquals(text, lines, layout.lineCount)
            assertEquals(text, ellipsized, layout.isLineEllipsized(lines - 1))
        }
        checkText(titled.title, 1, true)
        checkText(titled.preview, 2, true)
        checkText(plain.preview, 3, true)
        for (label in listOf("01", "周五", "08:05", "29", "周二", "22:55")) checkText(label, 1, false)
    }
}
