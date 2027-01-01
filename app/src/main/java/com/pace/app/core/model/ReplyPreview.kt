package com.pace.app.core.model

internal sealed interface ReplyActivity {
    data object Waiting : ReplyActivity
    data object Thinking : ReplyActivity
    data object UsingTools : ReplyActivity
    data object Processing : ReplyActivity
    data class Retrying(val attempt: Int) : ReplyActivity
    data class Writing(val text: String) : ReplyActivity
}

internal data class ReplyPreview(val activity: ReplyActivity = ReplyActivity.Waiting, val reasoning: String = "")
