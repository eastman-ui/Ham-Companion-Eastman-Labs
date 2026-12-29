package com.eastmanlabs.hamcompanion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

// The app's text and outlined buttons are solid, so they stand out on topo backgrounds.
// Same names and parameters as Material 3's, imported instead of androidx.compose.material3.*.

/** Secondary button: raised fill, border, full-strength text. */
@Composable
fun TextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors? = null, contentPadding: PaddingValues = SolidPadding,
    content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.Button(onClick, modifier, enabled, shape = SolidShape, colors = colors ?: solidColors(),
    border = BorderStroke(1.dp, HamColors.Border), contentPadding = contentPadding, content = content)

/** Same look as [TextButton]; kept so call sites that meant "outlined" read the same. */
@Composable
fun OutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors? = null, contentPadding: PaddingValues = SolidPadding,
    content: @Composable RowScope.() -> Unit,
) = TextButton(onClick, modifier, enabled, colors, contentPadding, content)

@Composable
private fun solidColors() = ButtonDefaults.buttonColors(
    containerColor = HamColors.Raised, contentColor = HamColors.Text,
    disabledContainerColor = HamColors.Panel, disabledContentColor = HamColors.Secondary,
)

private val SolidShape = RoundedCornerShape(8.dp)
private val SolidPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
