package com.pace.app.shell.entrance

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pace.app.BuildConfig
import java.time.LocalDate

private val verses = listOf(
    "行到水穷处，\n坐看云起时。" to "王维《终南别业》",
    "野旷天低树，\n江清月近人。" to "孟浩然《宿建德江》",
    "明月松间照，\n清泉石上流。" to "王维《山居秋暝》",
)

private class TitleTaps {
    var bounds = Rect.Zero
    private var last = 0L
    private var count = 0

    fun clear() { count = 0 }

    fun tap(interval: Long, open: () -> Unit) {
        val now = SystemClock.uptimeMillis()
        if (now - last > interval) clear()
        last = now
        if (++count == 3) {
            clear()
            open()
        }
    }
}

@Composable
internal fun AboutPage(day: LocalDate, onBack: () -> Unit, onOpen: () -> Unit) {
    BackHandler(onBack = onBack)
    val taps = remember { TitleTaps() }
    val (verse, source) = verses[Math.floorMod(day.toEpochDay(), verses.size)]
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize().pointerInput(taps) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position !in taps.bounds) taps.clear()
        }
    }, color = colors.background) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp)) {
            IconButton(onBack, Modifier.offset(x = (-12).dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回")
            }
            Spacer(Modifier.height(44.dp))
            Row {
                val style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold)
                Text("关于 ", style = style)
                Text("PACE", style = style, modifier = Modifier.onGloballyPositioned { taps.bounds = it.boundsInRoot() }
                    .pointerInput(taps) { detectTapGestures(onTap = { taps.tap(500, onOpen) }) }
                    .semantics { onClick { taps.tap(1_500, onOpen); true } })
            }
            Text("整理任务，安排今天。\n按自己的节奏，一步步把事情做好。",
                Modifier.padding(top = 14.dp), color = colors.onSurfaceVariant, fontSize = 16.sp, lineHeight = 30.sp)
            Column(Modifier.fillMaxWidth().padding(vertical = 74.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalDivider(Modifier.width(38.dp), color = colors.primary)
                Text(verse, Modifier.padding(top = 28.dp, bottom = 14.dp), fontFamily = FontFamily.Serif,
                    textAlign = TextAlign.Center, letterSpacing = 2.sp, fontSize = 23.sp, lineHeight = 44.sp)
                Text(source, color = colors.onSurfaceVariant, fontSize = 14.sp)
            }
            for ((label, value) in listOf("开发者" to "LYouC", "版本" to BuildConfig.VERSION_NAME)) {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, color = colors.onSurfaceVariant)
                    Text(value)
                }
            }
        }
    }
}
