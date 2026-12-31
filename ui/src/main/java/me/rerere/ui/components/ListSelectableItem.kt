package me.rerere.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ListSelectableItem(
    key: Any,
    selectedKeys: List<Any>,
    onSelectChange: (Any) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth().then(if (enabled) Modifier.toggleable(
            value = key in selectedKeys,
            role = Role.Checkbox,
            onValueChange = { onSelectChange(key) },
        ) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (enabled) {
            Checkbox(
                checked = key in selectedKeys,
                onCheckedChange = null,
                modifier = Modifier.padding(8.dp),
            )
        }
        Box(
            modifier = Modifier.weight(1f)
        ) {
            content()
            if (enabled) {
                // Cover nested links and bubble gestures while selecting; dragging still scrolls the list.
                Box(Modifier.matchParentSize().toggleable(value = key in selectedKeys, role = Role.Checkbox,
                    onValueChange = { onSelectChange(key) }).clearAndSetSemantics { })
            }
        }
    }
}
