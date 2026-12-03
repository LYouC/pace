package com.pace.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pace.app.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val lightColors = lightColorScheme(
    background = Color(0xFFF9F6EF),
    onBackground = Color(0xFF233029),
    surfaceVariant = Color(0xFFE1EAD7),
    onSurfaceVariant = Color(0xFF233029),
)

private val darkColors = darkColorScheme(
    background = Color(0xFF191F1A),
    onBackground = Color(0xFFEBEFE4),
    surfaceVariant = Color(0xFF303F2E),
    onSurfaceVariant = Color(0xFFEBEFE4),
)

@Composable
internal fun WorkspaceScreen(model: TodayViewModel) {
    val state by model.uiState.collectAsStateWithLifecycle()
    WorkspaceContent(state)
}

@Composable
private fun WorkspaceContent(state: TodayUiState) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColors else lightColors) {
        Scaffold { insets ->
            Box(
                modifier = Modifier.fillMaxSize().padding(insets),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.today_title),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = state.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (state.taskTitles.isEmpty()) {
                        Text(stringResource(R.string.today_empty))
                    }
                    for (title in state.taskTitles) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Text(title, modifier = Modifier.padding(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Preview(locale = "zh-rCN", widthDp = 360, showBackground = true)
@Composable
private fun EmptyWorkspacePreview() {
    WorkspaceContent(TodayUiState(LocalDate.of(2026, 12, 3), emptyList()))
}

@Preview(locale = "zh-rCN", widthDp = 360, showBackground = true)
@Composable
private fun SampleWorkspacePreview() {
    WorkspaceContent(TodayUiState(LocalDate.of(2026, 12, 3), listOf("整理报销发票", "更新项目笔记")))
}
