package com.pace.app.feature.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pace.app.core.designsystem.LocalDarkTheme
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

internal val palette = listOf(0xFF91D8B6, 0xFF99CFF3, 0xFFCEBBEF, 0xFFF4B5D3, 0xFFF2BB86,
    0xFFE6CF79, 0xFFC8D695, 0xFFFFA59F).map { Color(it) }

private val paths = mapOf(
    "餐饮" to "M3 11H21Q20 19 12 19Q4 19 3 11M8 21H16M5 8L18 2M8 9L21 5",
    "交通" to "M3 11L6 5H18L21 11V18H3ZM4 11H20M6 14H8M16 14H18M5 18V21M19 18V21",
    "购物" to "M5 8H19L21 19Q21 21 19 21H5Q3 21 3 19ZM9 10V6A3 3 0 0 1 15 6V10",
    "饮品" to "M3 8H17V13A7 7 0 0 1 3 13ZM17 9H19A3 3 0 0 1 19 15H17M4 22H19M8 3V5M12 2V5",
    "图书" to "M18 3H7Q4 3 4 6V18Q4 21 7 21H18ZM4 18Q4 15 7 15H18M9 8H14",
    "居住" to "M2 11L12 3L22 11M4 10V20H10V14H14V20H20V10",
    "娱乐" to "M8 5H16Q20 5 21 11L22 18Q21 22 18 19L15 16H9L6 19Q3 22 2 18L3 11Q4 5 8 5ZM6 10H10M8 8V12M15 11H15.4M18 9H18.4",
    "医疗" to "M9 2H15V9H22V15H15V22H9V15H2V9H9Z",
    "人情" to "M2 8H22V12H2ZM4 12V21H20V12M12 8V21M12 8C2 8 6 -4 12 8C18 -4 22 8 12 8",
    "收入" to "M3 6H21V20H3ZM9 6V3H15V6M3 10Q12 15 21 10M12 12V15",
    "分类" to "M3 3H10V10H3ZM14 3H21V10H14ZM3 14H10V21H3ZM14 14H21V21H14Z",
    "日历" to "M3 5H21V21H3ZM3 10H21M8 3V7M16 3V7M8 14H10M14 14H16M8 17H10",
    "统计" to "M3 3V21H22M8 17V11M13 17V5M18 17V9",
    "余额" to "M21 8H5A2 2 0 0 1 5 4H18V8M3 6V19Q3 21 5 21H21V8M21 12H15V17H21",
    "隐私" to "M4 5L12 2L20 5V11Q20 17 12 22Q4 17 4 11ZM9 11L11 13L15 9",
    "历史" to "M3 10A9 9 0 1 1 5 18M3 4V10H9M12 7V12L16 15",
    "退格" to "M9 5H22V19H9L2 12ZM12 9L18 15M18 9L12 15",
    "通用" to "M3 4H13L22 13L13 22L3 12ZM8 8H8.2",
)

@Composable
internal fun Glyph(name: String, tint: Color, modifier: Modifier = Modifier) {
    val path = remember(name) {
        val lines = strokes(name)
        if (lines == null) PathParser().parsePathString(paths[name] ?: paths.getValue("通用")).toPath()
        else Path().apply {
            lines.forEach { points ->
                moveTo(points[0].toFloat(), points[1].toFloat())
                for (i in 2 until points.size step 2) lineTo(points[i].toFloat(), points[i + 1].toFloat())
            }
        }
    }
    Canvas(modifier.size(24.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun Badge(label: Label, size: Int = 38) {
    val color = palette[label.color]
    val tint = if (LocalDarkTheme.current) color else androidx.compose.ui.graphics.lerp(color, Color.Black, .47f)
    Box(Modifier.size(size.dp).background(color.copy(alpha = if (LocalDarkTheme.current) .16f else .34f), CircleShape),
        contentAlignment = Alignment.Center) {
        Glyph(label.icon, tint, Modifier.size((size * .58f).dp))
    }
}

internal val YearMonth.heading get() = "${year}年${monthValue}月"
internal val LocalDate.shortDay get() = "${monthValue}月${dayOfMonth}日"
internal fun Long.money() = String.format(Locale.US, "%,.2f", java.math.BigDecimal.valueOf(this, 2))

@Composable
internal fun Fit(text: String, size: Int, modifier: Modifier = Modifier, color: Color = LocalContentColor.current,
                 weight: FontWeight = FontWeight.SemiBold) {
    BasicText(text, modifier, style = TextStyle(color = color, fontWeight = weight),
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = size.sp), maxLines = 1)
}

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LedgerSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow, dragHandle = null) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Box(Modifier.padding(top = 10.dp).size(36.dp, 4.dp).background(
                MaterialTheme.colorScheme.outlineVariant, CircleShape).align(Alignment.CenterHorizontally))
            Row(Modifier.padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Heading(title, Modifier.weight(1f))
                IconButton(close) { Icon(Icons.Default.Close, "关闭$title") }
            }
            HorizontalDivider()
            Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Spacer(Modifier.height(1.dp))
                content()
            }
        }
    }
}

@Composable
internal fun ConfirmDelete(text: String, close: () -> Unit, remove: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Heading(text) },
        confirmButton = { TextButton(remove) { Text("删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
