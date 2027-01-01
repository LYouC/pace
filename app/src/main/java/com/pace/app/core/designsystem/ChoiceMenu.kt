package com.pace.app.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.dp

@Composable
internal fun <T> ChoiceMenu(
    value: T, options: List<T>, label: (T) -> String,
    modifier: Modifier = Modifier,
    indicatorColor: Color? = null,
    accessibilityLabel: String? = null,
    alignEnd: Boolean = false,
    outlined: Boolean = true,
    compact: Boolean = false,
    active: Boolean = false,
    placeholder: String? = null,
    onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = if (value == null && placeholder != null) placeholder else label(value)
    val colors = MaterialTheme.colorScheme
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180))
    val buttonSemantics = if (accessibilityLabel == null) Modifier else Modifier.semantics {
        contentDescription = accessibilityLabel
        stateDescription = label(value)
    }
    val labelSemantics = if (accessibilityLabel == null) Modifier else Modifier.clearAndSetSemantics { }
    Box {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides
                if (compact) 0.dp else LocalMinimumInteractiveComponentSize.current,
        ) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = modifier.then(if (compact) Modifier.heightIn(min = 16.dp) else Modifier).then(buttonSemantics),
                shape = if (indicatorColor == null) controlShape else CircleShape,
                contentPadding = PaddingValues(horizontal = if (compact) 2.dp else 10.dp, vertical = if (compact) 0.dp else 4.dp),
                border = if (outlined && indicatorColor == null && !active) BorderStroke(1.dp, colors.outlineVariant) else null,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = when {
                        active -> colors.primaryContainer
                        outlined -> colors.surface
                        else -> Color.Transparent
                    },
                    contentColor = if (active || !outlined || indicatorColor != null) colors.primary else colors.onSurfaceVariant,
                ),
            ) {
                if (indicatorColor != null) {
                    Box(Modifier.size(8.dp).background(indicatorColor, CircleShape))
                    Spacer(Modifier.size(8.dp))
                }
                Text(currentLabel, modifier = Modifier.weight(1f, fill = alignEnd).then(labelSemantics),
                    style = MaterialTheme.typography.labelMedium)
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp).rotate(angle))
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon = { if (option == value) Icon(Icons.Outlined.Check, null, tint = colors.primary) },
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
