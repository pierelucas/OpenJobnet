package de.pierelucas.openjobnet.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.FilterOption
import de.pierelucas.openjobnet.api.ProfessionOption
import de.pierelucas.openjobnet.api.ProfessionProfile
import de.pierelucas.openjobnet.api.field
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val sections = listOf("Berufsgruppen", "Mobilität", "Arbeitsverhältnisse", "Tätigkeitsebenen")
private val jobLevels = mapOf(1 to "Helfer:innen", 2 to "Fachkräfte", 3 to "Spezialist:innen und Expert:innen")
private val management = mapOf(
    "mnglevhi" to "Helfer:in oder Auszubildende:r",
    "mnglevsa" to "Fachkraft ohne Personalverantwortung",
    "mnglevtp" to "Team- oder Projektleitung",
    "mnglevba" to "Bereichs- oder Abteilungsleitung",
    "mnglevgv" to "Geschäftsleitung oder Vorstand",
)
private val employment = mapOf(
    1 to "Vollzeit", 2 to "Teilzeit", 3 to "Freie Mitarbeit oder Projektarbeit",
    4 to "Provisions- oder Honorarbasis", 5 to "Befristetes Arbeitsverhältnis",
    6 to "Ausbildungsplatz", 7 to "Praktikum", 8 to "Trainee",
    9 to "Homeoffice", 10 to "Geringfügige Beschäftigung oder Werkstudium",
    12 to "Zweiter Arbeitsmarkt", 13 to "Abschlussarbeit",
)

@Composable
fun ProfessionProfileScreen(
    profile: ProfessionProfile?,
    dirty: Boolean,
    busy: Boolean,
    error: String?,
    onChange: (ProfessionProfile) -> Unit,
    onSave: () -> Unit,
    onRefresh: () -> Unit,
    onDismissError: () -> Unit,
    findProfessions: suspend (String, String?, Set<Int>, Boolean) -> List<ProfessionOption>,
    findLocations: suspend (String) -> List<FilterOption>,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var professionPicker by rememberSaveable { mutableStateOf(false) }
    var locationPicker by rememberSaveable { mutableStateOf(false) }
    var clearOccupations by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismissError)
        }
        if (profile == null) {
            if (!busy) TextButton(onClick = onRefresh) { Text("Berufsprofil laden") }
            return@Column
        }
        ProfileSections(tab, onSelect = { tab = it })
        HorizontalDivider()
        key(tab) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    0 -> {
                        item {
                            Text(
                                "${profile.occupations.size} von ${ProfessionProfile.LIMIT} Berufen ausgewählt",
                                Modifier.padding(top = 12.dp),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text("Der Jobagent verwendet diese Auswahl für „Für mich“.")
                            Button(
                                enabled = !busy,
                                onClick = { professionPicker = true },
                            ) { Text(if (profile.occupations.size < ProfessionProfile.LIMIT) "Beruf hinzufügen" else "Berufsauswahl bearbeiten") }
                        }
                        items(profile.occupations) { row ->
                            val code = row.field("group").orEmpty()
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(row.field("name") ?: code, style = MaterialTheme.typography.titleSmall)
                                    if (code.isNotBlank()) Text(code, style = MaterialTheme.typography.bodySmall)
                                    if (code.isNotBlank()) {
                                        ProfileChoice(
                                            "Berufserfahrung", row.field("rating")?.toIntOrNull() ?: 0,
                                            mapOf(0 to "Keine", 1 to "Bis zu 2 Jahre", 2 to "Mehr als 2 Jahre"), !busy,
                                        ) { onChange(profile.setExperience(code, it)) }
                                    }
                                    TextButton(enabled = !busy, onClick = {
                                        onChange(profile.changeOccupations(profile.occupations.filterNot { it == row }))
                                    }) { Text("Entfernen") }
                                }
                            }
                        }
                        item {
                            if (profile.occupations.isNotEmpty()) {
                                TextButton(enabled = !busy, onClick = { clearOccupations = true }) { Text("Auswahl leeren") }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text("Frei definierte Jobagenten", style = MaterialTheme.typography.titleMedium)
                            Text("Eigene Suchausdrücke kannst du im Jobnet-Portal bearbeiten.")
                            TextButton(onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.arbeit-im-muehlenkreis.de/"))
                                runCatching { context.startActivity(intent) }
                            }) { Text("Jobnet-Portal öffnen") }
                        }
                    }
                    1 -> {
                        item {
                            Text("Einsatzorte", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                            if (profile.locations.isEmpty()) Text("Keine Einsatzorte ausgewählt")
                        }
                        items(profile.locations) { row ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(row.field("name") ?: row.field("code").orEmpty(), Modifier.weight(1f))
                                TextButton(enabled = !busy, onClick = {
                                    onChange(profile.set("location_groups", JsonArray(profile.locations.filterNot { it == row })))
                                }) { Text("Entfernen") }
                            }
                        }
                        item {
                            OutlinedButton(enabled = !busy, onClick = { locationPicker = true }) { Text("Ort hinzufügen") }
                            ProfileChoice("Umzugsbereitschaft", profile.number("ready_move"), mapOf(0 to "Keine Angabe", 1 to "Ja", 2 to "Nein"), !busy) {
                                onChange(profile.set("ready_move", JsonPrimitive(it)))
                            }
                            ProfileChoice(
                                "Reisebereitschaft", profile.number("ready_travel"),
                                mapOf(0 to "Keine Angabe", 1 to "Uneingeschränkt", 2 to "Zeitweise", 3 to "Nein"), !busy,
                            ) { onChange(profile.set("ready_travel", JsonPrimitive(it))) }
                        }
                    }
                    2 -> {
                        item { Text("Gewünschte Arbeitsverhältnisse", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
                        items(employment.entries.toList()) { (id, label) ->
                            ProfileCheck(label, id in profile.workingConditions, !busy) { checked ->
                                val updated = if (checked) profile.workingConditions + id else profile.workingConditions - id
                                onChange(profile.set("working_conditions", JsonArray(updated.sorted().map(::JsonPrimitive))))
                            }
                        }
                        item {
                            HorizontalDivider()
                            ProfileCheck("Zeitarbeit ausschließen", profile.checked("temporary_work"), !busy) {
                                onChange(profile.set("temporary_work", JsonPrimitive(it)))
                            }
                            ProfileCheck("Personalvermittler ausschließen", profile.checked("job_placement"), !busy) {
                                onChange(profile.set("job_placement", JsonPrimitive(it)))
                            }
                        }
                    }
                    else -> {
                        item {
                            Text("Anforderungsniveau", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                            jobLevels.forEach { (id, label) ->
                                val key = id.toString()
                                ProfileCheck(label, profile.checked("job_levels", key, default = true), !busy) { checked ->
                                    onChange(profile.set("job_levels", JsonObject(profile.objectAt("job_levels") + (key to JsonPrimitive(checked)))))
                                }
                            }
                        }
                        item {
                            Text("Verantwortungsbereich", style = MaterialTheme.typography.titleMedium)
                            management.forEach { (key, label) ->
                                ProfileCheck(label, profile.checked("management_levels", key), !busy) { checked ->
                                    onChange(profile.set("management_levels", JsonObject(profile.objectAt("management_levels") + (key to JsonPrimitive(checked)))))
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (dirty) Text("Ungespeicherte Änderungen", style = MaterialTheme.typography.labelMedium)
            Button(enabled = dirty && !busy, onClick = onSave, modifier = Modifier.fillMaxWidth()) {
                Text("Änderungen speichern")
            }
        }
    }
    if (profile != null && professionPicker) {
        ProfessionPicker(
            profile = profile,
            onApply = { selection ->
                onChange(profile.changeOccupations(selection))
                professionPicker = false
            },
            onDismiss = { professionPicker = false },
            lookup = findProfessions,
        )
    }
    if (profile != null && locationPicker) {
        LocationPicker(
            onAdd = { onChange(profile.addLocation(it)); locationPicker = false },
            onDismiss = { locationPicker = false },
            lookup = findLocations,
        )
    }
    if (profile != null && clearOccupations) {
        AlertDialog(
            onDismissRequest = { clearOccupations = false },
            title = { Text("Berufsauswahl leeren?") },
            text = { Text("Die Änderung wird beim Speichern an Jobnet übertragen.") },
            confirmButton = { TextButton(onClick = {
                onChange(profile.changeOccupations(emptyList()))
                clearOccupations = false
            }) { Text("Auswahl leeren") } },
            dismissButton = { TextButton(onClick = { clearOccupations = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun ProfileCheck(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.weight(1f))
    }
}

@Composable
private fun ProfileChoice(title: String, value: Int, options: Map<Int, String>, enabled: Boolean, onChange: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.padding(top = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Box {
            OutlinedButton(enabled = enabled, onClick = { expanded = true }) { Text(options[value] ?: "Keine Angabe") }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (id, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        expanded = false
                        onChange(id)
                    })
                }
            }
        }
    }
}

@Composable
private fun ProfileSections(selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        sections.chunked(2).forEachIndexed { row, labels ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { column, label ->
                    val index = row * 2 + column
                    FilterChip(
                        selected = selected == index, onClick = { onSelect(index) },
                        label = { Text(label) }, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfessionPicker(
    profile: ProfessionProfile,
    onApply: (List<JsonElement>) -> Unit,
    onDismiss: () -> Unit,
    lookup: suspend (String, String?, Set<Int>, Boolean) -> List<ProfessionOption>,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedJson by rememberSaveable { mutableStateOf(JsonArray(profile.occupations).toString()) }
    val selection = remember(selectedJson) { Json.parseToJsonElement(selectedJson) as JsonArray }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showSelected by rememberSaveable { mutableStateOf(false) }
    var path by remember { mutableStateOf(emptyList<ProfessionOption>()) }
    var entries by remember { mutableStateOf(emptyList<ProfessionOption>()) }
    var levels by remember { mutableStateOf(jobLevels.keys) }
    var training by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val trimmed = query.trim()
    LaunchedEffect(trimmed, path, levels, training, retry) {
        busy = true
        failed = false
        entries = emptyList()
        try {
            if (trimmed.isNotBlank()) delay(300)
            val hits = if (training && trimmed.isBlank()) emptyList()
            else lookup(trimmed, path.lastOrNull()?.id, levels, training)
            entries = if (trimmed.isBlank()) hits else hits.flatMap(::matchingLeaves).distinctBy { it.code }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Berufe auswählen", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("Abbrechen") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !showSelected, onClick = { showSelected = false }, label = { Text("Katalog") })
                    FilterChip(
                        selected = showSelected, onClick = { showSelected = true },
                        label = { Text("Auswahl (${selection.size}/${ProfessionProfile.LIMIT})") },
                    )
                }
                if (!showSelected) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it; path = emptyList() },
                        label = { Text("Beruf oder Kennziffer") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (training) "Ausbildungsberufe" else "Berufsgruppen", Modifier.weight(1f))
                        TextButton(onClick = { showFilters = !showFilters }) {
                            Text(if (showFilters) "Filter schließen" else "Filter")
                        }
                    }
                    if (showFilters) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = !training, onClick = { training = false; path = emptyList() }, label = { Text("Berufsgruppen") })
                            FilterChip(selected = training, onClick = { training = true; path = emptyList() }, label = { Text("Ausbildungsberufe") })
                            jobLevels.forEach { (id, label) ->
                                FilterChip(
                                    selected = id in levels, enabled = !training && (id !in levels || levels.size > 1),
                                    onClick = { levels = if (id in levels) levels - id else levels + id; path = emptyList() },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    if (path.isNotEmpty()) {
                        TextButton(onClick = { path = path.dropLast(1) }) { Text("Eine Ebene zurück") }
                        Text(path.last().name, style = MaterialTheme.typography.titleSmall)
                    }
                }
                HorizontalDivider()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (showSelected) {
                        if (selection.isEmpty()) Text("Noch keine Berufe ausgewählt.", Modifier.padding(top = 12.dp))
                        LazyColumn {
                            items(selection) { row ->
                                ListItem(
                                    headlineContent = { Text(row.field("name") ?: row.field("group").orEmpty()) },
                                    trailingContent = {
                                        TextButton(onClick = {
                                            selectedJson = JsonArray(selection.filterNot { it == row }).toString()
                                        }) { Text("Entfernen") }
                                    },
                                )
                                HorizontalDivider()
                            }
                        }
                    } else when {
                        busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        failed -> TextButton(onClick = { retry++ }) { Text("Katalog erneut laden") }
                        training && trimmed.isBlank() -> Text("Gib einen Ausbildungsberuf ein.", Modifier.padding(top = 12.dp))
                        entries.isEmpty() -> Text("Keine Berufe gefunden.", Modifier.padding(top = 12.dp))
                        else -> key(trimmed, path, levels, training) {
                            LazyColumn {
                                items(entries) { option ->
                                    val selected = selection.any { it.field("group") == option.code }
                                    val enabled = !option.selectable || selected || selection.size < ProfessionProfile.LIMIT
                                    ListItem(
                                        modifier = if (option.selectable) {
                                            Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox) { checked ->
                                                val current = Json.parseToJsonElement(selectedJson) as JsonArray
                                                selectedJson = if (checked) {
                                                    JsonArray(profile.changeOccupations(current).addOccupation(option).occupations).toString()
                                                } else {
                                                    JsonArray(current.filterNot { it.field("group") == option.code }).toString()
                                                }
                                            }
                                        } else Modifier.clickable { path = path + option },
                                        headlineContent = { Text(option.name) },
                                        supportingContent = {
                                            Text(if (option.selectable) option.code else "Berufsgruppe öffnen")
                                        },
                                        trailingContent = {
                                            if (option.selectable) Checkbox(selected, onCheckedChange = null, enabled = enabled)
                                            else Text("›", style = MaterialTheme.typography.titleLarge)
                                        },
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Button(
                    onClick = { onApply(selection) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                ) { Text("Auswahl übernehmen") }
            }
        }
    }
}

private fun matchingLeaves(option: ProfessionOption): List<ProfessionOption> =
    if (option.selectable) listOf(option) else option.children.flatMap(::matchingLeaves)

@Composable
private fun LocationPicker(onAdd: (FilterOption) -> Unit, onDismiss: () -> Unit, lookup: suspend (String) -> List<FilterOption>) {
    var query by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<FilterOption>()) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(query, retry) {
        failed = false
        entries = emptyList()
        busy = query.trim().length >= 2
        if (!busy) return@LaunchedEffect
        try {
            delay(300)
            entries = lookup(query.trim())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Einsatzort hinzufügen") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Ort oder Postleitzahl") }, singleLine = true)
                when {
                    busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    failed -> TextButton(onClick = { retry++ }) { Text("Ortssuche wiederholen") }
                    query.trim().length >= 2 && entries.isEmpty() -> Text("Keine Orte gefunden.")
                    else -> LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(entries) { entry ->
                            TextButton(onClick = { onAdd(entry) }) { Text(entry.name) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}
