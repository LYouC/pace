package com.pace.app.feature.task.agent

import com.pace.app.core.model.ModelFailure
import com.pace.app.feature.task.data.AdjustmentGroupRow
import com.pace.app.feature.task.data.CardRow
import com.pace.app.feature.task.domain.InvalidTask
import com.pace.app.feature.task.domain.ProposedTask
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.Workspace
import com.pace.app.feature.task.domain.WorkspaceView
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
    return try {
        applyAgentActions(
            group.id, LocalDate.parse(group.date), group.guard, AgentCommands.decodeActions(group.commands),
            cards.map { ProposedTask(it.taskId, it.taskTitle, it.scope) },
        )
    } catch (_: ModelFailure) {
        TaskResult.Failed(TaskError.Changed)
    }
}

internal suspend fun Workspace.applyAgentProposal(proposal: AgentChangeProposal): TaskResult =
    applyAgentActions(proposal.version.id, proposal.date, proposal.guard, proposal.actions, proposal.tasks)

private suspend fun Workspace.applyAgentActions(
    id: String,
    date: LocalDate,
    guard: String,
    actions: List<JsonObject>,
    tasks: List<ProposedTask>,
): TaskResult = confirm(guard, tasks) { draft, today ->
    try {
        AgentCommands.apply(draft, actions, date, today, id)
    } catch (_: ModelFailure) {
        throw InvalidTask(TaskError.Changed)
    }
}
