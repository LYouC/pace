package com.pace.app.feature.diary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun WritingPage(editor: DiaryPage.Write, model: DiaryViewModel, back: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val entry = editor.value
    val colors = MaterialTheme.colorScheme
    val draftOnly = entry.body.isBlank()
    LaunchedEffect(editor) {
        focus.requestFocus()
        keyboard?.show()
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(back)
            Spacer(Modifier.weight(1f))
            if (draftOnly && !entry.empty) Text("仅保留草稿", fontSize = 13.sp, color = colors.onSurfaceVariant)
            IconButton(onClick = { model.save(editor) }, enabled = !model.busy && !entry.empty) {
                if (model.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Outlined.Check, if (draftOnly) "保留草稿" else "保存日记",
                    tint = if (entry.empty) colors.outline else colors.primary)
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp)) {
            Timestamp(entry)
            Spacer(Modifier.height(22.dp))
            val titleStyle = TextStyle(color = colors.onBackground, fontSize = 23.sp, lineHeight = 32.sp,
                fontWeight = FontWeight.Medium)
            BasicTextField(entry.title, { model.change(editor, editor.value.copy(title = it)) },
                Modifier.fillMaxWidth().heightIn(min = 48.dp), singleLine = true, readOnly = model.busy,
                textStyle = titleStyle, cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { focus.requestFocus() }),
            ) { input ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (entry.title.isEmpty()) Text("标题（选填）", style = titleStyle, color = colors.onSurfaceVariant)
                    input()
                }
            }
            Spacer(Modifier.height(10.dp))
            val bodyStyle = TextStyle(color = colors.onBackground, fontSize = 17.sp, lineHeight = 31.sp)
            var body by remember { mutableStateOf(TextFieldValue(entry.body, TextRange(entry.body.length))) }
            BasicTextField(body, {
                body = it
                if (it.text != editor.value.body) model.change(editor, editor.value.copy(body = it.text))
            }, Modifier.fillMaxWidth().heightIn(min = 200.dp).focusRequester(focus),
                textStyle = bodyStyle, cursorBrush = SolidColor(colors.primary), readOnly = model.busy,
            ) { input ->
                Box {
                    if (body.text.isEmpty()) Text("写下此刻的想法…", style = bodyStyle, color = colors.onSurfaceVariant)
                    input()
                }
            }
        }
    }
}
