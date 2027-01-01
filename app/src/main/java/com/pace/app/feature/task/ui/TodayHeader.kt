package com.pace.app.feature.task.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.pace.app.core.designsystem.ChoiceMenu
import com.pace.app.core.designsystem.Landscape
import com.pace.app.core.designsystem.PageHeading
import com.pace.app.core.designsystem.panelShape
import com.pace.app.core.designsystem.skyColor
import com.pace.app.feature.task.data.Energy
import com.pace.app.feature.task.data.statusLabel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val todayFormat = DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)

@Composable
internal fun TodayHeader(date: LocalDate, energy: Energy?, onEnergyChange: (Energy?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val night = colors.surface.luminance() < 0.5f
    val lift by animateFloatAsState(
        when (energy) {
            Energy.High -> 1f
            Energy.Steady -> 0.65f
            null -> 0.45f
            Energy.Tired -> 0.2f
            Energy.Recovering -> 0f
        }, tween(720),
    )
    Box(Modifier.fillMaxWidth().clip(panelShape).background(skyColor(night))) {
        Landscape(Modifier.align(Alignment.BottomEnd).fillMaxWidth().height(84.dp), night, lift = { lift })
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 14.dp, bottom = 54.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PageHeading("今日任务")
                Text(
                    date.format(todayFormat),
                    Modifier.clearAndSetSemantics { text = AnnotatedString("${date.year}年${date.format(todayFormat)}") },
                    style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer,
                )
            }
            ChoiceMenu(
                energy, listOf(null) + Energy.entries, { it.statusLabel }, placeholder = "今日状态",
                indicatorColor = when (energy) {
                    Energy.High, Energy.Steady -> colors.primary
                    Energy.Tired, Energy.Recovering -> carriedArrangementColor
                    null -> colors.outline
                },
                accessibilityLabel = "今日精力状态", onChange = onEnergyChange,
            )
        }
    }
}
