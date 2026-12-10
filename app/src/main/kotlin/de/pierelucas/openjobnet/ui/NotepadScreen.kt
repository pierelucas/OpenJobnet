package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.FilterOption
import de.pierelucas.openjobnet.api.RawRow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

@Composable
fun NotepadScreen(
    rows: List<RawRow>,
    statuses: List<FilterOption>,
    selectedStatus: Int,
    busy: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onStatus: (Int) -> Unit,
    onOpen: (RawRow) -> Unit,
    onDismiss: () -> Unit,
    localJobs: List<de.pierelucas.openjobnet.api.JobModel> = emptyList(),
    onOpenLocalJob: (de.pierelucas.openjobnet.api.JobModel) -> Unit = {},
) {
    var filterOpen by remember { mutableStateOf(false) }
    val current = statuses.firstOrNull { it.id == selectedStatus.toString() }?.name ?: "Alle"
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = { filterOpen = true }, enabled = statuses.isNotEmpty()) {
                Text("Status: $current")
            }
            TextButton(onClick = onRefresh, enabled = !busy) { Text("Aktualisieren") }
        }
        Spacer(Modifier.height(8.dp))
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        Box(Modifier.weight(1f)) {
            if (rows.isEmpty() && localJobs.isEmpty()) {
                EmptyState(
                    Icons.Default.Edit,
                    if (selectedStatus == 0) "Keine Notizen" else "Keine Treffer",
                    "Stellen, die du merkst, erscheinen hier mit Firma, Ort und Status.",
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(rows, key = { index, row -> "${row.id}-$index" }) { _, row ->
                        NotepadCard(row, statuses) { onOpen(row) }
                    }
                    if (localJobs.isNotEmpty()) item { Text("Jobsuche · lokal gemerkt") }
                    itemsIndexed(localJobs, key = { _, job -> "jobnews-${job.id}" }) { _, job ->
                        NotepadCard(
                            RawRow(job.id, job.position.orEmpty(), listOfNotNull(job.companyName, job.location).joinToString(" · "), "", kotlinx.serialization.json.JsonObject(emptyMap())),
                            emptyList(),
                        ) { onOpenLocalJob(job) }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
    if (filterOpen) {
        StatusDialog(
            statuses = statuses,
            selected = selectedStatus,
            onSelect = {
                filterOpen = false
                onStatus(it)
            },
            onDismiss = { filterOpen = false },
        )
    }
}

@Composable
private fun StatusDialog(
    statuses: List<FilterOption>,
    selected: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Status") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = { onSelect(0) }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Alle",
                        fontWeight = if (selected == 0) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                statuses.forEach { status ->
                    val id = status.id.toIntOrNull() ?: return@forEach
                    val count = status.count.takeIf { it.isNotBlank() && it != "0" }?.let { " ($it)" }.orEmpty()
                    TextButton(onClick = { onSelect(id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            status.name + count,
                            fontWeight = if (selected == id) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

@Composable
private fun NotepadCard(row: RawRow, statuses: List<FilterOption>, onClick: () -> Unit) {
    val status = statuses.firstOrNull { it.id == row.noteStatusId()?.toString() }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(row.title, fontWeight = FontWeight.SemiBold)
            if (row.subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    row.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                status?.let { StatusChip(it.name, MaterialTheme.colorScheme.primary) }
                if (!row.noteActive()) StatusChip("nicht aktiv", MaterialTheme.colorScheme.error)
            }
            if (row.body.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    row.body.take(180),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun NotepadDetailScreen(
    row: RawRow?,
    documentation: String?,
    statuses: List<FilterOption>,
    busy: Boolean,
    error: String?,
    onStatus: (Int) -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onOpenJob: ((Int) -> Unit)?,
    onDismiss: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmArchive by remember { mutableStateOf(false) }
    val statusId = row?.noteStatusId()
    val jobId = row?.noteJobId()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        if (row == null) {
            EmptyState(Icons.Default.Edit, "Notiz lädt", "Bitte einen Moment.")
            return
        }
        Text(row.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (row.subtitle.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(row.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            statuses.firstOrNull { it.id == statusId?.toString() }?.let {
                StatusChip(it.name, MaterialTheme.colorScheme.primary)
            }
            if (!row.noteActive()) StatusChip("nicht aktiv", MaterialTheme.colorScheme.error)
        }
        if (row.body.isNotBlank()) {
            Spacer(Modifier.height(14.dp))
            Text("Notiz", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Text(row.body, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!documentation.isNullOrBlank()) {
            Spacer(Modifier.height(14.dp))
            Text("Verlauf", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Text(documentation, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (jobId != null && onOpenJob != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { onOpenJob(jobId) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Stelle öffnen")
            }
        }
        Spacer(Modifier.height(16.dp))
        if (statuses.isNotEmpty()) {
            var statusOpen by remember { mutableStateOf(false) }
            val current = statuses.firstOrNull { it.id == statusId?.toString() }?.name ?: "kein Status"
            Text("Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { statusOpen = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(current)
            }
            if (statusOpen) {
                StatusDialog(
                    statuses = statuses,
                    selected = statusId ?: 0,
                    onSelect = {
                        statusOpen = false
                        onStatus(it)
                    },
                    onDismiss = { statusOpen = false },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { confirmArchive = true },
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) { Text("Archivieren") }
            OutlinedButton(
                onClick = { confirmDelete = true },
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmArchive) {
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            title = { Text("Notiz archivieren?") },
            text = { Text("Die Stelle bleibt bei Jobnet, verschwindet aber aus dieser Liste.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmArchive = false
                    onArchive()
                }) { Text("Archivieren") }
            },
            dismissButton = { TextButton(onClick = { confirmArchive = false }) { Text("Abbrechen") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Notiz löschen?") },
            text = { Text("Der Eintrag wird im Notizblock entfernt.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") } },
        )
    }
}

private fun RawRow.noteStatusId(): Int? =
    (raw["notepad_status_id"] as? JsonPrimitive)?.intOrNull
        ?: (raw["status_id"] as? JsonPrimitive)?.intOrNull

private fun RawRow.noteJobId(): Int? =
    (raw["job_id"] as? JsonPrimitive)?.intOrNull
        ?: (raw["idang"] as? JsonPrimitive)?.intOrNull

private fun RawRow.noteActive(): Boolean {
    val value = (raw["job_active"] as? JsonPrimitive)?.contentOrNull
        ?: (raw["active"] as? JsonPrimitive)?.contentOrNull
        ?: return true
    return value != "0" && value != "false"
}
