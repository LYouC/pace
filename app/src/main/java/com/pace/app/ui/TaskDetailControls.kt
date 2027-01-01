package com.pace.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pace.app.core.designsystem.focusOutline
import com.pace.app.core.designsystem.panelShape

private val DetailIconSize = 18.dp

@Composable
internal fun DetailGroup(accent: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val outline by animateColorAsState(when {
        focused -> colors.primary
        accent -> focusOutline
        else -> colors.outlineVariant
    }, tween(180))
    OutlinedCard(
        Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }.focusGroup(),
        border = BorderStroke(1.dp, outline), shape = panelShape,
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (accent) lerp(colors.surface, colors.primaryContainer, 0.46f) else colors.surface,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) { content() }
    }
}

@Composable
internal fun DetailIcon(image: ImageVector) {
    Icon(image, null, Modifier.size(DetailIconSize), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun DetailLine(
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.invoke()
        content()
    }
}

@Composable
internal fun DetailTextInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    validation: String? = null,
    singleLine: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                validation?.let { error(it) }
            },
            textStyle = style.copy(color = colors.onSurface),
            singleLine = singleLine,
            maxLines = maxLines,
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            decorationBox = { textField ->
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(label, style = style, color = colors.onSurfaceVariant)
                    textField()
                }
            },
        )
        if (validation != null) {
            Text(validation, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun <T> DetailSelector(
    label: String,
    value: T,
    options: List<T>,
    labelOf: (T) -> String,
    icon: @Composable () -> Unit,
    onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val selectedLabel = labelOf(value)
        val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180))
        DetailLine(
            Modifier.clickable(role = Role.Button) { expanded = true }.semantics {
                contentDescription = label
                stateDescription = selectedLabel
            },
            icon,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(selectedLabel, Modifier.weight(1f), textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(DetailIconSize).rotate(angle),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(labelOf(option)) },
                    trailingIcon = { if (option == value) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = if (option == value) Modifier.semantics { selected = true } else Modifier,
                    onClick = {
                        expanded = false
                        onChange(option)
                    },
                )
            }
        }
    }
}

internal fun Modifier.detailParentBranch(color: Color) = drawBehind {
    drawBranchFromParent(color, branchXFromStart(DetailIconSize / 2), DetailIconSize)
}

internal fun Modifier.detailBranch(color: Color, last: Boolean = false) = drawBehind {
    drawBranchToChild(color, branchXFromStart(DetailIconSize / 2), branchXFromStart(24.dp), !last)
}
