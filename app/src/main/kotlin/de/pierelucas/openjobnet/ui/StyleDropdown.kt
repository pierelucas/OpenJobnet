package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.pierelucas.openjobnet.session.WritingStyle

/**
 * One compact selector for the letter variant. In settings [allowAuto] adds "Automatisch"
 * (null = by job type); in the editor a concrete variant is always selected.
 */
@Composable
fun StyleDropdown(
    selected: WritingStyle?,
    allowAuto: Boolean,
    enabled: Boolean = true,
    onSelect: (WritingStyle?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(selected?.label ?: "Automatisch", modifier = Modifier.weight(1f, fill = true))
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Variante wählen")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (allowAuto) {
                DropdownMenuItem(
                    text = { Text("Automatisch (nach Stellentyp)") },
                    onClick = {
                        open = false
                        onSelect(null)
                    },
                )
            }
            WritingStyle.entries.forEach { style ->
                DropdownMenuItem(
                    text = { Text(style.label) },
                    onClick = {
                        open = false
                        onSelect(style)
                    },
                )
            }
        }
    }
}
