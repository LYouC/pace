package com.pace.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.data.WorkspaceRepository
import com.pace.app.domain.WorkspaceCalendar
import java.time.LocalDate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal data class TodayUiState(val date: LocalDate, val taskTitles: List<String>)

internal class TodayViewModel(
    workspace: WorkspaceRepository,
    calendar: WorkspaceCalendar,
) : ViewModel() {
    val uiState = workspace.snapshot
        .map { TodayUiState(calendar.today(), it.taskTitles) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            TodayUiState(calendar.today(), workspace.snapshot.value.taskTitles),
        )
}
