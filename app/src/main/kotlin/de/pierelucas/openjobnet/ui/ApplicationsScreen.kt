package de.pierelucas.openjobnet.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.local.BatchPlanner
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApplicationsScreen(
    applications: List<CoverDraft>,
    letters: List<CoverDraft>,
    jobs: List<JobModel>,
    busy: Boolean,
    jobsTotal: Int,
    batchRunning: Boolean,
    sendGapSeconds: Int,
    sendMaxPerRun: Int,
    testMode: Boolean,
    llmConfigured: Boolean,
    smtpCleartext: Boolean,
    error: String?,
    onOpen: (CoverDraft) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onExport: (Set<String>, Uri, Boolean) -> Unit,
    onGenerateAll: () -> Unit,
    onSend: (Set<String>) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    var kind by rememberSaveable { mutableStateOf(DraftKind.Application) }
    Column(Modifier.fillMaxSize()) {
        FlowRow(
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
                jobsTotal = jobsTotal,
                batchRunning = batchRunning && kind == DraftKind.Application,
                sendGapSeconds = sendGapSeconds,
                sendMaxPerRun = sendMaxPerRun,
                testMode = testMode,
                llmConfigured = llmConfigured,
                smtpCleartext = smtpCleartext,
                error = error,
                onOpen = onOpen,
                onDelete = onDelete,
                onExport = onExport,
                onGenerateAll = if (kind == DraftKind.Application) onGenerateAll else null,
                onSend = if (kind == DraftKind.Application) onSend else null,
                onRefresh = onRefresh,
                onDismiss = onDismiss,
                showHeader = false,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DraftListScreen(
    kind: DraftKind,
    drafts: List<CoverDraft>,
    jobs: List<JobModel>,
    busy: Boolean,
    jobsTotal: Int,
    batchRunning: Boolean,
    sendGapSeconds: Int,
    sendMaxPerRun: Int,
    testMode: Boolean,
    llmConfigured: Boolean,
    smtpCleartext: Boolean,
    error: String?,
    onOpen: (CoverDraft) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onExport: (Set<String>, Uri, Boolean) -> Unit,
    onGenerateAll: (() -> Unit)?,
    onSend: ((Set<String>) -> Unit)?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    showHeader: Boolean = true,
) {
    var filter by rememberSaveable(kind) { mutableStateOf(DraftFilter.All) }
    var channel by rememberSaveable(kind) { mutableStateOf(0) }
    var selected by remember(kind, filter, channel) { mutableStateOf(emptySet<String>()) }
    var deleteConfirm by remember(kind) { mutableStateOf(false) }
    var generateDialog by remember(kind) { mutableStateOf(false) }
    var sendDialog by remember(kind) { mutableStateOf(false) }
    var pendingExport by rememberSaveable { mutableStateOf(arrayListOf<String>()) }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) onExport(pendingExport.toSet(), uri, false)
        pendingExport = arrayListOf()
    }
    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) onExport(pendingExport.toSet(), uri, true)
        pendingExport = arrayListOf()
    }

    val visible = drafts.filter {
        if (channel != 0 && it.postal.enabled != (channel == 2)) return@filter false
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
        if (onGenerateAll != null) {
            Button(
                onClick = { generateDialog = true },
                enabled = !busy && !batchRunning && jobs.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Edit, contentDescription = null)
                Text(" Für alle Anschreiben generieren")
            }
            Spacer(Modifier.height(8.dp))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (kind == DraftKind.Application && drafts.any { it.postal.enabled }) {
                FilterChip(selected = channel != 0, onClick = { channel = (channel + 1) % 3 },
                    label = { Text(listOf("Versand", "E-Mail", "Brief")[channel] + " ↻") })
            }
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
            val allSelected = visible.isNotEmpty() && visible.all { it.id in selected }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${selected.size} ausgewählt", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = {
                            selected = if (allSelected) emptySet() else visible.map { it.id }.toSet()
                        }) { Text(if (allSelected) "Alle abwählen" else "Alle auswählen") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onSend != null) {
                            Button(
                                onClick = { sendDialog = true },
                                enabled = !busy && !batchRunning,
                            ) {
                                Icon(Icons.Default.Send, contentDescription = null)
                                Text(" Senden")
                            }
                        }
                        TextButton(onClick = { pendingExport = ArrayList(selected)
                            zipLauncher.launch(zipName(kind)) }) {
                            Text("Export")
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { deleteConfirm = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Löschen", tint = MaterialTheme.colorScheme.error)
                        }
                    }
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
                    pendingExport = ArrayList(visible.map { it.id })
                    zipLauncher.launch(zipName(kind))
                }) {
                    Text("Alle als ZIP")
                }
                TextButton(onClick = { selected = visible.map { it.id }.toSet() }) {
                    Text("Alle auswählen")
                }
            }
        }

        if (visible.isEmpty()) {
            EmptyState(
                Icons.Default.Email,
                when {
                    filter == DraftFilter.Sent -> "Keine gesendeten Bewerbungen"
                    kind == DraftKind.Application && filter == DraftFilter.Open -> "Keine offenen Bewerbungen"
                    kind == DraftKind.Application -> "Keine Bewerbungen"
                    else -> "Keine Anschreiben"
                },
                when {
                    drafts.isNotEmpty() -> "Wähle „Alle“, um deine vorhandenen Einträge zu sehen."
                    kind == DraftKind.Application -> "Öffne eine Stelle und wähle „Entwurf“, um eine Bewerbung vorzubereiten."
                    else -> "Öffne eine Stelle und wähle „Nur Anschreiben“."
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
                            pendingExport = arrayListOf(draft.id)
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
            text = { Text("Der Vorgang lässt sich nicht rückgängig machen. Gesendete Bewerbungen werden ebenfalls entfernt. Briefaufträge bei LetterXpress bleiben bestehen.") },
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

    if (generateDialog) {
        val candidates = BatchPlanner.generationCandidates(jobs, drafts).size
        val noAddress = BatchPlanner.generationWithoutAddress(jobs, drafts)
        AlertDialog(
            onDismissRequest = { generateDialog = false },
            title = { Text("Für alle Anschreiben generieren") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (candidates == 0 && jobsTotal > jobs.size) {
                            "Die geladenen Stellen enthalten noch keine passenden Treffer. Weitere Seiten werden geprüft."
                        } else if (candidates == 0) {
                            "Keine passende Stelle: Es gibt keine aktive Stelle ohne Entwurf, für die Jobnet eine E-Mail-Adresse kennt."
                        } else {
                            (if (candidates == 1) "Für 1 Stelle entsteht ein Entwurf" else "Für $candidates Stellen entsteht je ein Entwurf") + " (aktiv, noch nicht beworben, mit E-Mail-Adresse). " +
                                "Es wird nichts gesendet. Gesendet wird später aus der Entwurfsliste, mit Auswahl und Wartezeit."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (noAddress > 0) {
                        Text(
                            (if (noAddress == 1) "1 Stelle ohne Adresse wird" else "$noAddress Stellen ohne Adresse werden") +
                                " übersprungen.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (jobsTotal > jobs.size) {
                        Text(
                            "Es sind ${jobs.size} von $jobsTotal Stellen geladen. Vor dem Generieren werden die restlichen Seiten nachgeladen (abbrechbar, mit kurzer Pause zwischen den Anfragen).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (!llmConfigured) {
                        Text(
                            "Die KI steht für Anschreiben derzeit nicht zur Verfügung. Die App verwendet den Vorlagentext. Senden ist nicht Teil dieses Schritts. Fällt später ein eingerichtetes LLM aus, bleibt die Bewerbung automatisch Entwurf.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            "Fällt das LLM aus, bleibt die Bewerbung als Entwurf mit Vorlagentext liegen und ist vom Sammelversand ausgenommen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = candidates > 0 || jobsTotal > jobs.size,
                    onClick = {
                        generateDialog = false
                        onGenerateAll?.invoke()
                    },
                ) { Text(if (!llmConfigured) "Fortfahren" else "Generieren") }
            },
            dismissButton = { TextButton(onClick = { generateDialog = false }) { Text("Abbrechen") } },
        )
    }

    if (sendDialog) {
        val plan = BatchPlanner.plan(selected, drafts, sendMaxPerRun)
        val count = plan.toSend.size
        val templateWarn = BatchPlanner.needsTemplateWarning(plan.toSend, llmConfigured)
        AlertDialog(
            onDismissRequest = { sendDialog = false },
            title = {
                Text(
                    when (count) {
                        0 -> "Nichts zu senden"
                        1 -> "1 Bewerbung senden?"
                        else -> "$count Bewerbungen senden?"
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (testMode) {
                        Text(
                            "Testmodus: Es wird nichts gesendet. Auswahl, Wartezeit und Fortschritt laufen wie echt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (templateWarn) {
                        Text(
                            "Die KI steht für Anschreiben derzeit nicht zur Verfügung. Die App verwendet den Vorlagentext. „Nur Entwurf“ belässt die Auswahl ungesendet. „Mit Vorlage senden“ verschickt mit der eingestellten Wartezeit.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (smtpCleartext) {
                        Text(
                            "SMTP ist ohne Verschlüsselung eingestellt. Passwort, Mail und Anhänge gehen im Klartext.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        "Die Mails gehen über dein SMTP-Konto an die Arbeitgeber und lassen sich nicht zurückholen.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Zwischen zwei Mails liegen $sendGapSeconds s" +
                            (if (count > 1) " (Dauer etwa ${formatDuration(BatchPlanner.estimatedSeconds(count, sendGapSeconds))})" else "") +
                            ". Die App muss dafür geöffnet bleiben. Abbrechen ist jederzeit möglich.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (plan.deferred > 0) {
                        Text(
                            "Höchstzahl pro Durchgang: $sendMaxPerRun. Die ältesten $count werden gesendet, " +
                                "${plan.deferred} bleiben Entwurf.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val skipped = buildList {
                        if (plan.skippedSent > 0) add("${plan.skippedSent} bereits gesendet")
                        if (plan.skippedNoRecipient > 0) add("${plan.skippedNoRecipient} ohne gültige Adresse")
                        if (plan.skippedHeld > 0) add("${plan.skippedHeld} mit Vorlagentext nach LLM-Ausfall (erst prüfen oder neu erzeugen)")
                        if (plan.skippedOther > 0) add("${plan.skippedOther} andere")
                    }
                    if (skipped.isNotEmpty()) {
                        Text(
                            "Übersprungen: " + skipped.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                if (count == 0) {
                    TextButton(onClick = { sendDialog = false }) { Text("Schließen") }
                } else if (templateWarn) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                        TextButton(onClick = { sendDialog = false }) { Text("Nur Entwurf") }
                        TextButton(
                            onClick = {
                                val ids = selected
                                sendDialog = false
                                selected = emptySet()
                                onSend?.invoke(ids)
                            },
                        ) { Text(if (testMode) "Mit Vorlage (Test)" else "Mit Vorlage senden") }
                    }
                } else {
                    TextButton(
                        enabled = count > 0,
                        onClick = {
                            val ids = selected
                            sendDialog = false
                            selected = emptySet()
                            onSend?.invoke(ids)
                        },
                    ) { Text(if (testMode) "Testlauf starten" else "Jetzt senden") }
                }
            },
            dismissButton = { TextButton(onClick = { sendDialog = false }) { Text("Abbrechen") } },
        )
    }
}

internal fun formatDuration(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min" + (seconds % 60).let { if (it == 0L) "" else " $it s" }
    else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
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
                if (!draft.isSent || draft.sentAt == null) StatusChip(ExportService.statusLabel(draft), color)
                Checkbox(checked = selected, onCheckedChange = { onToggle() })
            }
            Spacer(Modifier.height(6.dp))
            if (draft.kind == DraftKind.Application) {
                Text(
                    if (draft.postal.enabled) "Brief · ${draft.postal.summary}" else if (draft.recipient.isBlank()) "Empfänger fehlt" else "E-Mail · ${draft.recipient}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!draft.postal.enabled && draft.recipient.isBlank()) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val sentAt = draft.sentAt?.takeIf { draft.isSent }
            if (sentAt != null) {
                val sentDate = remember(sentAt) {
                    SimpleDateFormat("dd.MM.yyyy, HH:mm", Locale.GERMANY).format(Date(sentAt))
                }
                Text(
                    if (draft.postal.enabled) "Beauftragt am $sentDate" else "Gesendet am $sentDate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val metadata = if (draft.isSent) draft.style else {
                val editedAt = remember(draft.updatedAt) {
                    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(draft.updatedAt))
                }
                "Bearbeitet $editedAt · ${draft.style}"
            }
            Text(metadata, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (draft.templateFallback && !draft.isSent) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Vorlagentext nach LLM-Ausfall: nicht im Sammelversand, bitte prüfen oder neu erzeugen",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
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
