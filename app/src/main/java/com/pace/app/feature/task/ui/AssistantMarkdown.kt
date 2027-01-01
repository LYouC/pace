package com.pace.app.feature.task.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.StreamingMarkdownState
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.rememberMarkdownState
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import kotlinx.coroutines.cancel

@Composable
internal fun AssistantMarkdown(text: String, streaming: Boolean = false) {
    val content = remember(text) { text.replace("\r\n", "\n").replace('\r', '\n') }
    val styles = MaterialTheme.typography
    val subheading = styles.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    val typography = markdownTypography(
        text = styles.bodyMedium,
        h1 = styles.titleMedium,
        h2 = styles.titleSmall,
        h3 = subheading,
        h4 = subheading,
        h5 = subheading,
        h6 = subheading,
    )
    val annotator = remember { markdownAnnotator(markdownAnnotatorConfig(eolAsNewLine = true)) }
    val padding = markdownPadding(block = 4.dp, listItemTop = 2.dp, listItemBottom = 2.dp)
    val modifier = Modifier.fillMaxWidth()
    SelectionContainer(modifier.semantics { contentDescription = "Agent" }) {
        if (streaming) {
            Markdown(
                streamingMarkdownState = rememberReplyStream(content),
                typography = typography, padding = padding, annotator = annotator, modifier = modifier,
            )
        } else {
            Markdown(
                markdownState = rememberMarkdownState(content, immediate = true),
                typography = typography, padding = padding, annotator = annotator, modifier = modifier,
            )
        }
    }
}

@Composable
private fun rememberReplyStream(text: String): StreamingMarkdownState {
    val latestText by rememberUpdatedState(text)
    var generation by remember { mutableIntStateOf(0) }
    return key(generation) {
        val state = rememberStreamingMarkdownState()
        LaunchedEffect(state) {
            var appended = ""
            // Reply previews carry the whole text and can skip intermediate emissions.
            snapshotFlow { latestText }.collect { current ->
                if (current.startsWith(appended)) {
                    state.append(current.substring(appended.length))
                    appended = current
                } else {
                    generation++
                    cancel()
                }
            }
        }
        state
    }
}
