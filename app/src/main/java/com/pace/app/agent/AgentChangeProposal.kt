package com.pace.app.agent

import com.pace.app.data.AdjustmentGroupRow
import com.pace.app.data.CardRow
import com.pace.app.domain.ProposedTask
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.Workspace
import com.pace.app.domain.WorkspaceView
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class ProposalVersion(val id: String, val revision: String)

internal data class AgentChangeProposal(
    val version: ProposalVersion,
    val replaces: ProposalVersion?,
    val date: LocalDate,
    val reason: String,
    val actions: List<JsonObject>,
    val guard: String,
    val tasks: List<ProposedTask>,
) {
    val commands get() = JsonArray(actions).toString()

    companion object {
        fun preview(
            view: WorkspaceView,
            actions: List<JsonObject>,
            version: ProposalVersion,
            replaces: ProposalVersion?,
            reason: String,
        ): AgentChangeProposal {
            val change = view.preview { AgentCommands.apply(it, actions, view.date, view.date, version.id) }
            return AgentChangeProposal(version, replaces, view.date, reason, actions, change.guard, change.tasks)
        }
    }
}


internal suspend fun Workspace.confirmAgentProposal(group: AdjustmentGroupRow, cards: List<CardRow>): TaskResult {
    val date = LocalDate.parse(group.date)
    return try {
        val actions = AgentCommands.decodeActions(group.commands)
        confirm(group.guard, cards.map { ProposedTask(it.taskId, it.taskTitle, it.scope) }) { draft, today ->
            try {
                AgentCommands.apply(draft, actions, date, today, group.id)
            } catch (_: ModelFailure) {
                throw InvalidTask(TaskError.Changed)
            }
        }
    } catch (_: ModelFailure) {
        TaskResult.Failed(TaskError.Changed)
    }
}
