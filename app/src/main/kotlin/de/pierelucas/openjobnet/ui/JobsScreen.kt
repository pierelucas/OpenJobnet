package de.pierelucas.openjobnet.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.FilterOption
import de.pierelucas.openjobnet.api.JobFilters
import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.letter.EmailFinder
import de.pierelucas.openjobnet.letter.JobText

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JobsScreen(
    jobs: List<JobModel>,
    query: String,
    filters: JobFilters?,
    busy: Boolean,
    error: String?,
    onQuery: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (JobModel) -> Unit,
    onApplyFilters: (Map<String, String>) -> Unit,
    onClearFilters: () -> Unit,
    total: Int = jobs.size,
    loadedCount: Int = jobs.size,
    listState: LazyListState = rememberLazyListState(),
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    appliedIds: Set<Int> = emptySet(),
    selectedFilters: Map<String, String> = emptyMap(),
    onDismiss: () -> Unit,
    onLookupLocation: (suspend (String) -> List<FilterOption>)? = null,
) {
    var showFilters by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        listState.requestScrollToItem(0)
                        onQuery(it)
                    },
                    label = { Text(if (onLookupLocation != null) "Stellentitel suchen" else "Stellen suchen") },
                    placeholder = { Text(if (onLookupLocation != null) "z. B. Elektriker" else "Titel, Firma, Ort") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = {
                                listState.requestScrollToItem(0)
                                onQuery("")
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "Suche leeren")
                            }
                        }
                    } else null,
                    shape = MaterialTheme.shapes.large,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showFilters = true }, enabled = !busy) {
                        Icon(Icons.Default.FilterList, contentDescription = null)
                        Text(if (selectedFilters.isEmpty()) " Filter" else " Filter (${selectedFilters.size})")
                    }
                    if (selectedFilters.isNotEmpty()) {
                        TextButton(onClick = onClearFilters, enabled = !busy) { Text("Zurücksetzen") }
                    }
                    TextButton(onClick = onRefresh, enabled = !busy) {
                        Text(if (error != null && jobs.isEmpty()) "Erneut versuchen" else "Aktualisieren")
                    }
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
        ) {
            item {
                Text(
                    when {
                        busy && loadedCount == 0 -> "Stellen werden geladen …"
                        query.isNotBlank() && onLookupLocation == null -> "${jobs.size} Treffer in $loadedCount geladenen Stellen"
                        total > loadedCount -> "$loadedCount von $total Stellen geladen"
                        else -> "${jobs.size} Stellen"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (error != null) {
                item { MessageBanner(error, isError = true, onDismiss = onDismiss) }
            }
            if (jobs.isEmpty() && !busy && error == null) {
                item {
                    EmptyState(
                        Icons.Default.List,
                        if (query.isBlank()) "Keine Stellen" else "Keine Treffer",
                        when {
                            hasMore -> "Weitere Stellen laden, um die Suche fortzusetzen."
                            selectedFilters.isNotEmpty() -> "Ändere die Filter oder setze sie zurück."
                            query.isNotBlank() -> "Versuche einen anderen Suchbegriff."
                            else -> "Aktualisiere die Liste, um nach neuen Stellen zu suchen."
                        },
                    )
                }
            }
            itemsIndexed(jobs, key = { index, job -> "${job.id}-$index" }) { _, job ->
                JobCard(job, hasEmail = job.applyEmail != null, applied = job.id in appliedIds) {
                    onOpen(job)
                }
            }
            if (hasMore) {
                item {
                    OutlinedButton(
                        onClick = onLoadMore,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "Lädt…" else "Weitere Stellen") }
                }
            }
        }
    }

    if (showFilters) {
        JobsFilterDialog(
            filters = filters,
            selected = selectedFilters,
            onApply = { selection ->
                showFilters = false
                listState.requestScrollToItem(0)
                onApplyFilters(selection)
            },
            onClear = {
                showFilters = false
                onClearFilters()
            },
            onDismiss = { showFilters = false },
            onLookupLocation = onLookupLocation,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobsFilterDialog(
    filters: JobFilters?,
    selected: Map<String, String>,
    onApply: (Map<String, String>) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onLookupLocation: (suspend (String) -> List<FilterOption>)?,
) {
    var local by remember(selected) { mutableStateOf(selected) }
    var locationQuery by remember { mutableStateOf("") }
    var locations by remember { mutableStateOf(emptyList<FilterOption>()) }
    var locationError by remember { mutableStateOf(false) }
    LaunchedEffect(locationQuery, onLookupLocation) {
        locations = emptyList()
        locationError = false
        if (onLookupLocation != null && locationQuery.trim().length >= 2) {
            delay(300)
            try {
                locations = onLookupLocation(locationQuery.trim())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                locationError = true
            }
        }
    }

    fun toggleOption(key: String, option: FilterOption) {
        local = local.toMutableMap().apply {
            if (this[key] == option.id) remove(key) else this[key] = option.id
        }
    }

    fun toggleFlag(key: String) {
        local = local.toMutableMap().apply {
            if (containsKey(key)) remove(key) else this[key] = "1"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Job-Filter") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (filters == null || filters.professions.isEmpty() && filters.locations.isEmpty() && filters.employers.isEmpty()) {
                    Text(
                        "Der Filter wird von Jobnet geliefert, sobald Stellen geladen sind.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilterGroup("Beruf", "prof", filters?.professions.orEmpty(), local) { toggleOption("prof", it) }
                if (onLookupLocation != null) {
                    OutlinedTextField(
                        value = locationQuery,
                        onValueChange = { locationQuery = it },
                        label = { Text("Ort suchen") },
                        singleLine = true,
                    )
                    if (locationError) Text("Orte konnten nicht geladen werden.")
                }
                val locationOptions = (locations + filters?.locations.orEmpty()).distinctBy { it.id }
                FilterGroup("Ort", "location", locationOptions, local) { toggleOption("location", it) }
                FilterGroup("Arbeitgeber", "employer", filters?.employers.orEmpty(), local) { toggleOption("employer", it) }
                Text("Weitere", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlagChip("Keine Zeitarbeit", "no_contractors", local) { toggleFlag("no_contractors") }
                    FlagChip("Keine Vermittler", "no_recruiters", local) { toggleFlag("no_recruiters") }
                    if (onLookupLocation == null) FlagChip("Nur geprüfte", "validated", local) { toggleFlag("validated") }
                    FlagChip("Mit E-Mail", "email_contact", local) { toggleFlag("email_contact") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(local) }) { Text("Anwenden") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) { Text("Zurücksetzen") }
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(
    title: String,
    key: String,
    options: List<FilterOption>,
    selected: Map<String, String>,
    onClick: (FilterOption) -> Unit,
) {
    if (options.isEmpty()) return
    Text(title, style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = selected[key] == option.id,
                onClick = { onClick(option) },
                label = {
                    Text(
                        if (option.count.isBlank()) option.name else "${option.name} (${option.count})",
                    )
                },
            )
        }
    }
}

@Composable
private fun FlagChip(
    label: String,
    key: String,
    selected: Map<String, String>,
    onClick: () -> Unit,
) {
    FilterChip(selected = selected.containsKey(key), onClick = onClick, label = { Text(label) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JobDetailScreen(
    job: JobModel,
    busy: Boolean,
    error: String?,
    applied: Boolean = false,
    llmConfigured: Boolean = true,
    smtpCleartext: Boolean = false,
    hideEmail: Boolean = false,
    onSeen: () -> Unit,
    onApply: () -> Unit,
    onPostal: () -> Unit,
    onDraft: () -> Unit,
    onLetter: () -> Unit,
    onOpenAd: () -> Unit,
    onAddToNotepad: () -> Unit,
    onDismiss: () -> Unit,
    onRemoveBookmark: (() -> Unit)? = null,
    onRetryDetail: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val link = job.originalUrl ?: job.jobLink
    val emails = remember(job.id, job.raw) { EmailFinder.candidatesForJob(job.contact?.email, job.raw) }
    // Same rule as the draft and the batch: what the dialog shows is what gets used.
    val primaryEmail = job.applyEmail
    val phone = job.contact?.phone
    val description = remember(job.id, job.raw) { JobText.description(job.raw) }
    var confirm by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            onRetryDetail?.let { TextButton(onClick = it) { Text("Erneut versuchen") } }
            Spacer(Modifier.height(8.dp))
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    job.position ?: "Stelle ${job.id}",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                LabeledValue("Unternehmen", job.companyName.orEmpty())
                LabeledValue("Ort", job.location.orEmpty())
                LabeledValue("Arbeitszeit", workTypeLabel(job.workType))
                LabeledValue("Entfernung", distanceLabel(job.distance))
                LabeledValue("Veröffentlicht", dateLabel(job.lastdate))
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (applied) StatusChip("Beworben", MaterialTheme.colorScheme.primary)
                    if (job.seen) StatusChip("gesehen", MaterialTheme.colorScheme.primary)
                    if (job.inNotepad) StatusChip("im Notizblock", MaterialTheme.colorScheme.primary)
                    if (!job.active) StatusChip("nicht aktiv", MaterialTheme.colorScheme.error)
                    StatusChip("ID ${job.id}", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = if (primaryEmail == null && phone == null) {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.08f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
            ),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("Kontakt", fontWeight = FontWeight.SemiBold)
                if (primaryEmail != null) {
                    Text(primaryEmail, style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$primaryEmail"))
                            runCatching { context.startActivity(intent) }
                        },
                    ) { Text("E-Mail schreiben") }
                }
                if (!phone.isNullOrBlank()) {
                    Text(phone, style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${phone.trim()}"))
                            runCatching { context.startActivity(intent) }
                        },
                    ) { Text("Anrufen") }
                }
                if (primaryEmail == null && phone.isNullOrBlank()) {
                    Text(
                        if (job.source == de.pierelucas.openjobnet.api.JobSource.Jobnews) {
                            "Hier ist kein direkter Kontakt verfügbar. Öffne die Stellenanzeige für den Bewerbungsweg."
                        } else {
                            "In den Jobnet-Daten ist kein Kontakt hinterlegt. Du kannst die Adresse im Entwurf eintragen."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (emails.size > 1) {
                    Text(
                        "Weitere: ${emails.drop(1).take(2).joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { confirm = true },
            enabled = !busy && primaryEmail != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("1-Klick bewerben") }
        if (primaryEmail == null) {
            OutlinedButton(onClick = onPostal, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Briefbewerbung erstellen")
            }
            Text(
                "Keine E-Mail hinterlegt. Erstelle eine Briefbewerbung oder ergänze die E-Mail im Entwurf.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onDraft, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text("Entwurf")
            }
            OutlinedButton(onClick = onLetter, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text("Nur Anschreiben")
            }
        }

        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = onOpenAd,
            enabled = !busy && job.adUrl != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Stellenanzeige in der App") }
        if (!job.inNotepad) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onAddToNotepad,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.BookmarkAdd, contentDescription = null)
                Text(" Im Notizblock merken")
            }
        }
        if (job.inNotepad && onRemoveBookmark != null) {
            TextButton(onClick = onRemoveBookmark, enabled = !busy) { Text("Aus Notizblock entfernen") }
        }
        if (!job.seen) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onSeen, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Check, contentDescription = null)
                Text(" Als gesehen markieren")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (link != null) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                    }
                },
                enabled = link != null,
                modifier = Modifier.weight(1f),
            ) { Text("Im Browser") }
            OutlinedButton(
                onClick = { if (link != null) clipboard.setText(AnnotatedString(link)) },
                enabled = link != null,
                modifier = Modifier.weight(1f),
            ) { Text("Link kopieren") }
        }

        if (description.isNotBlank()) {
            Spacer(Modifier.height(16.dp))
            Text("Beschreibung", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Text(
                    description,
                    Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Spacer(Modifier.height(16.dp))
            Text(
                "Die vollständige Beschreibung steht in der Stellenanzeige.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (llmConfigured) "Bewerbung senden?" else "Ohne KI fortfahren?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        buildString {
                            append("An: " + (primaryEmail ?: "—") + "\n\n")
                            if (!llmConfigured) {
                                append("Die KI steht für Anschreiben derzeit nicht zur Verfügung. Die App verwendet den Vorlagentext. ")
                                append("Nur Entwurf speichert ohne zu senden. Mit Vorlage senden verschickt den Vorlagentext wie bisher.")
                            } else {
                                append("Anschreiben und Mailtext werden erzeugt und sofort per SMTP gesendet. ")
                                append("Fällt das konfigurierte LLM aus, wird nichts gesendet: die Bewerbung bleibt als Entwurf liegen.")
                            }
                            if (applied) append("\n\nAchtung: Auf diese Stelle hast du dich bereits beworben.")
                            if (!job.active) append("\n\nAchtung: Die Stelle ist als nicht aktiv markiert.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (hideEmail) SmtpPrivacyNotice()
                    if (smtpCleartext) {
                        Text(
                            "SMTP ist ohne Verschlüsselung eingestellt. Passwort, Mail und Anhänge gehen im Klartext.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                if (llmConfigured) {
                    TextButton(onClick = {
                        confirm = false
                        onApply()
                    }) { Text("Jetzt senden") }
                } else {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                        TextButton(onClick = {
                            confirm = false
                            onDraft()
                        }) { Text("Nur Entwurf") }
                        TextButton(onClick = {
                            confirm = false
                            onApply()
                        }) { Text("Mit Vorlage senden") }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("Abbrechen") }
            },
        )
    }
}

/** Numeric work-type ids have no label in the list payload. Hide them instead of showing "1". */
internal fun workTypeLabel(code: String?): String {
    val value = code?.trim().orEmpty()
    if (value.isEmpty() || value.all { it.isDigit() }) return ""
    return value
}

internal fun distanceLabel(distance: Double?): String {
    if (distance == null) return ""
    return if (distance < 1.0) "unter 1 km" else "ca. ${distance.toInt()} km"
}

internal fun dateLabel(raw: String?): String {
    val value = raw?.trim().orEmpty()
    val parts = value.take(10).split("-")
    return if (parts.size == 3 && parts[0].length == 4) {
        "${parts[2]}.${parts[1]}.${parts[0]}"
    } else {
        value
    }
}
