package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person

private data class ResumeField(val key: String, val label: String, val multiline: Boolean = false)

private val personalFields = listOf(
    ResumeField("firstname", "Vorname"),
    ResumeField("lastname", "Nachname"),
    ResumeField("birthdate", "Geburtsdatum"),
    ResumeField("address", "Straße und Hausnummer"),
    ResumeField("plz", "PLZ"),
    ResumeField("ort", "Ort"),
    ResumeField("email", "E-Mail"),
    ResumeField("phone", "Telefon"),
    ResumeField("handy", "Mobil"),
)

private val wishFields = listOf(
    ResumeField("berufswun", "Berufswunsch"),
    ResumeField("berufswun_headline", "Kurzbeschreibung"),
    ResumeField("einsraum", "Einsatzraum"),
    ResumeField("gehalt", "Gehaltswunsch"),
    ResumeField("zusqual", "Qualifikationen und Erfahrung", multiline = true),
    ResumeField("note", "Notizen für die Beratung", multiline = true),
)

@Composable
fun ResumeScreen(
    resume: JsonObject?,
    busy: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onSave: (JsonObject) -> Unit,
    onDismiss: () -> Unit,
) {
    val values = remember(resume) {
        val map = mutableStateMapOf<String, String>()
        personalFields.forEach { map[it.key] = resume.string(it.key) }
        wishFields.forEach { map[it.key] = resume.string(it.key) }
        map
    }
    val flags = remember(resume) {
        val map = mutableStateMapOf<String, Boolean>()
        listOf("temporary_work", "directcontact", "job_placement").forEach { key ->
            map[key] = (resume?.get(key) as? JsonPrimitive)?.content?.let { it == "true" || it == "1" } ?: false
        }
        map
    }
    var availability by remember(resume) {
        mutableStateOf(
            ((resume?.get("availability") as? JsonObject)?.get("date") as? JsonPrimitive)?.content.orEmpty(),
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        SectionHeader("Profil und Lebenslauf", actionLabel = "Neu laden", onAction = onRefresh, busy = busy)
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        if (resume == null) {
            EmptyState(
                Icons.Default.Person,
                "Profil lädt",
                "Die Daten kommen direkt aus Jobnet. Ohne Verbindung bleibt die Ansicht leer.",
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRefresh, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Erneut laden")
            }
            return
        }

        Text("Persönliche Daten", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        personalFields.forEach { field ->
            OutlinedTextField(
                value = values[field.key].orEmpty(),
                onValueChange = { values[field.key] = it },
                label = { Text(field.label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }

        Text("Wünsche", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        wishFields.forEach { field ->
            OutlinedTextField(
                value = values[field.key].orEmpty(),
                onValueChange = { values[field.key] = it },
                label = { Text(field.label) },
                minLines = if (field.multiline) 3 else 1,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = availability,
            onValueChange = { availability = it },
            label = { Text("Verfügbar ab") },
            placeholder = { Text("TT.MM.JJJJ") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(14.dp))
        Text("Rahmenbedingungen", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        switchRow("Zeitarbeit", flags["temporary_work"] == true) { flags["temporary_work"] = it }
        switchRow("Direktkontakt durch Arbeitgeber erlaubt", flags["directcontact"] == true) { flags["directcontact"] = it }
        switchRow("Vermittlung gewünscht", flags["job_placement"] == true) { flags["job_placement"] = it }

        Spacer(Modifier.height(14.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("Hinweis", fontWeight = FontWeight.SemiBold)
                Text(
                    "Beim Speichern werden nur geänderte Felder an Jobnet gesendet. " +
                        "Lebenslauf-Dateien lädst du unter „Dateien“ hoch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                val original = resume
                val patch = buildJsonObject {
                    personalFields.forEach { field ->
                        val value = values[field.key].orEmpty().trim()
                        if (value != original.string(field.key)) put(field.key, value)
                    }
                    wishFields.forEach { field ->
                        val value = values[field.key].orEmpty().trim()
                        if (value != original.string(field.key)) put(field.key, value)
                    }
                    listOf("temporary_work", "directcontact", "job_placement").forEach { key ->
                        val before = (original[key] as? JsonPrimitive)?.content?.let { it == "true" || it == "1" } ?: false
                        if (before != flags[key]) put(key, flags[key] == true)
                    }
                    val beforeDate = ((original["availability"] as? JsonObject)?.get("date") as? JsonPrimitive)?.content.orEmpty()
                    if (availability.trim() != beforeDate) {
                        put(
                            "availability",
                            buildJsonObject {
                                put("date", availability.trim())
                                put("unit", "date")
                                put("value", 1)
                            },
                        )
                    }
                }
                onSave(patch)
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Bei Jobnet speichern") }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun JsonObject?.string(key: String): String =
    ((this?.get(key)) as? JsonPrimitive)?.content.orEmpty()
