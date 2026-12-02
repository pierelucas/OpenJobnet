package de.pierelucas.openjobnet.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.local.DraftKind
import de.pierelucas.openjobnet.local.DraftStatus
import de.pierelucas.openjobnet.local.ExportService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DraftFilter(val label: String) {
    Open("Offen"),
    Sent("Gesendet"),
    All("Alle"),
}

@Composable
fun ApplicationsScreen(
    applications: List<CoverDraft>,
    letters: List<CoverDraft>,
    jobs: List<JobModel>,
    busy: Boolean,
    batchRunning: Boolean,
    error: String?,
    onOpen: (CoverDraft) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onExport: (Set<String>, Uri, Boolean) -> Unit,
    onApplyAll: ((Boolean) -> Unit)?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    var kind by remember { mutableStateOf(DraftKind.Application) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = kind == DraftKind.Application,
                onClick = { kind = DraftKind.Application },
                label = { Text("Bewerbungen (${applications.size})") },
            )
            FilterChip(
                selected = kind == DraftKind.Letter,
                onClick = { kind = DraftKind.Letter },
                label = { Text("Anschreiben (${letters.size})") },
            )
        }
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
            DraftListScreen(
                kind = kind,
                drafts = if (kind == DraftKind.Application) applications else letters,
                jobs = jobs,
                busy = busy,
                batchRunning = batchRunning && kind == DraftKind.Application,
                error = error,
                onOpen = onOpen,
                onDelete = onDelete,
                onExport = onExport,
                onApplyAll = if (kind == DraftKind.Application) onApplyAll else null,
                onRefresh = onRefresh,
                onDismiss = onDismiss,
                showHeader = false,
            )
        }
    }
}

@Composable
fun DraftListScreen(
    kind: DraftKind,
    drafts: List<CoverDraft>,
    jobs: List<JobModel>,
    busy: Boolean,
    batchRunning: Boolean,
    error: String?,
    onOpen: (CoverDraft) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onExport: (Set<String>, Uri, Boolean) -> Unit,
    onApplyAll: ((Boolean) -> Unit)?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    showHeader: Boolean = true,
) {
    var filter by remember { mutableStateOf(DraftFilter.All) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var applyDialog by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf(setOf<String>()) }
    var pendingZip by remember { mutableStateOf(false) }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) onExport(pendingExport, uri, false)
        pendingExport = emptySet()
    }
    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) onExport(pendingExport, uri, true)
        pendingExport = emptySet()
    }

    val visible = drafts.filter {
        when (filter) {
            DraftFilter.Open -> it.status != DraftStatus.Sent
            DraftFilter.Sent -> it.status == DraftStatus.Sent
            DraftFilter.All -> true
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (showHeader) {
            SectionHeader(
                if (kind == DraftKind.Application) "Bewerbungen" else "Anschreiben",
                actionLabel = "Jobs aktualisieren",
                onAction = onRefresh,
                busy = busy,
            )
        }
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        if (onApplyAll != null) {
            Button(
                onClick = { applyDialog = true },
                enabled = !busy && !batchRunning && jobs.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Send, contentDescription = null)
                Text(" Bewerbung an alle Jobs")
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DraftFilter.entries.forEach { entry ->
                if (kind == DraftKind.Letter && entry == DraftFilter.Sent) return@forEach
                FilterChip(
                    selected = filter == entry,
                    onClick = { filter = entry },
                    label = { Text(entry.label) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        if (selected.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${selected.size} ausgewählt", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { pendingExport = selected; pendingZip = true; zipLauncher.launch(zipName(kind)) }) {
                        Text("Export")
                    }
                    IconButton(onClick = { deleteConfirm = true }) {
                        Icon(Icons.Default.Delete, contentDescription = "Löschen", tint = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { selected = emptySet() }) { Text("Aufheben") }
                }
            }
        } else if (visible.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${visible.size} Einträge",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    pendingExport = visible.map { it.id }.toSet()
                    pendingZip = true
                    zipLauncher.launch(zipName(kind))
                }) {
                    Text("Alle als ZIP")
                }
                TextButton(onClick = { selected = visible.map { it.id }.toSet() }) {
                    Text("Auswählen")
                }
            }
        }

        if (visible.isEmpty()) {
            EmptyState(
                Icons.Default.Email,
                if (kind == DraftKind.Application) "Keine Bewerbungen" else "Keine Anschreiben",
                if (kind == DraftKind.Application) {
                    "Öffne eine Stelle und nutze „1-Klick bewerben“, „Entwurf“ oder „Nur Anschreiben“."
                } else {
                    "Öffne eine Stelle und wähle „Nur Anschreiben“."
                },
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { it.id }) { draft ->
                    DraftCard(
                        draft = draft,
                        selected = draft.id in selected,
                        onToggle = {
                            selected = if (draft.id in selected) selected - draft.id else selected + draft.id
                        },
                        onOpen = { onOpen(draft) },
                        onExport = {
                            pendingExport = setOf(draft.id)
                            pendingZip = false
                            pdfLauncher.launch(ExportService.fileName(draft, "pdf"))
                        },
                    )
                }
            }
        }
    }

    if (deleteConfirm) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text("${selected.size} Einträge löschen?") },
            text = { Text("Der Vorgang lässt sich nicht rückgängig machen. Gesendete Bewerbungen werden ebenfalls entfernt.") },
            confirmButton = {
                TextButton(onClick = {
                    val ids = selected
                    deleteConfirm = false
                    selected = emptySet()
                    onDelete(ids)
                }) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteConfirm = false }) { Text("Abbrechen") } },
        )
    }

    if (applyDialog) {
        AlertDialog(
            onDismissRequest = { applyDialog = false },
            title = { Text("An alle Jobs bewerben") },
            text = {
                Text(
                    "Es werden nur Jobs berücksichtigt, die noch keinen Entwurf haben und für die die Jobnet-Daten " +
                        "eine E-Mail-Adresse enthalten. Jobs ohne Adresse werden übersprungen. " +
                        "Der Lauf läuft im Vordergrund und kann abgebrochen werden.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    applyDialog = false
                    onApplyAll?.invoke(false)
                }) { Text("Nur erstellen") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { applyDialog = false }) { Text("Abbrechen") }
                    TextButton(onClick = {
                        applyDialog = false
                        onApplyAll?.invoke(true)
                    }) { Text("Erstellen + senden") }
                }
            },
        )
    }
}

@Composable
private fun DraftCard(
    draft: CoverDraft,
    selected: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onExport: () -> Unit,
) {
    val color = when (draft.status) {
        DraftStatus.Sent -> MaterialTheme.colorScheme.primary
        DraftStatus.Failed -> MaterialTheme.colorScheme.error
        DraftStatus.Draft -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        draft.job.title.ifBlank { "Stelle" },
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val sub = listOfNotNull(
                        draft.job.company.takeIf { it.isNotBlank() },
                        draft.job.location.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (sub.isNotBlank()) {
                        Text(
                            sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                StatusChip(ExportService.statusLabel(draft), color)
                Checkbox(checked = selected, onCheckedChange = { onToggle() })
            }
            Spacer(Modifier.height(6.dp))
            if (draft.kind == DraftKind.Application) {
                Text(
                    if (draft.recipient.isBlank()) "Empfänger fehlt" else "An: ${draft.recipient}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (draft.recipient.isBlank()) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
                .format(Date(draft.sentAt ?: draft.updatedAt))
            Text(
                (if (draft.isSent) "Gesendet " else "Bearbeitet ") + date +
                    " · " + draft.style,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (draft.status == DraftStatus.Failed && !draft.error.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    draft.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "PDF",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                TextButton(onClick = onExport) { Text("Exportieren") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onOpen) { Text("Öffnen") }
            }
        }
    }
}

private fun zipName(kind: DraftKind): String {
    val date = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())
    return if (kind == DraftKind.Application) "Bewerbungen_$date.zip" else "Anschreiben_$date.zip"
}
