package me.rerere.rikkahub.ui.components.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.InformationCircle
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog

@Composable
internal fun SettingInfo(title: String, body: @Composable ColumnScope.() -> Unit) {
    var show by remember { mutableStateOf(false) }
    IconButton(onClick = { show = true }) {
        Icon(HugeIcons.InformationCircle, title, Modifier.size(20.dp))
    }
    if (show) SoftwareAlertDialog(
        onDismissRequest = { show = false },
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp), content = body) },
        confirmButton = { TextButton({ show = false }) { Text("知道了") } },
    )
}

@Composable
internal fun NumberValue(
    label: String, text: String, change: (String) -> Unit, problem: String?,
    modifier: Modifier = Modifier, decimal: Boolean = false, enabled: Boolean = true,
    commit: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val ink = if (problem != null) colors.error else if (editing) colors.primary else colors.onSurface
    Column(horizontalAlignment = Alignment.End) {
        BasicTextField(
            text, change,
            modifier.width(if (decimal) 110.dp else 88.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = label; if (problem != null) error(problem) }
                .onFocusChanged {
                    val accept = editing && !it.isFocused
                    editing = it.isFocused
                    if (accept) commit()
                },
            singleLine = true, enabled = enabled,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink, textAlign = TextAlign.End, fontFeatureSettings = "tnum"),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().background(ink.copy(alpha = if (editing) .10f else .055f),
                    RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterEnd) {
                    if (text.isEmpty()) Text("—", color = colors.onSurfaceVariant)
                    field()
                }
            },
        )
        if (problem != null) Text(problem, color = colors.error, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.widthIn(max = 110.dp))
    }
}

@Composable
internal fun IntegerValue(label: String, value: Int, range: IntRange, default: Int? = null, save: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val parsed = if (text.isBlank()) default else text.toIntOrNull()
    val issue = if (parsed != null && parsed in range) null else "${range.first}–${range.last}"
    NumberValue(label, text, { if (it.length <= 9 && it.all(Char::isDigit)) text = it }, issue) {
        val next = parsed?.takeIf { it in range } ?: value
        text = next.toString()
        if (next != value) save(next)
    }
}
