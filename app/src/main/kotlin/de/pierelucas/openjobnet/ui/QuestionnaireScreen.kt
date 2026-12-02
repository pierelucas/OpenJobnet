package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List

data class PollOption(val id: Int, val text: String)

data class PollQuestion(
    val id: Int,
    val text: String,
    val multi: Boolean,
    val options: List<PollOption>,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuestionnaireScreen(
    questionnaire: JsonObject?,
    answers: Map<Int, Set<Int>>,
    texts: Map<Int, String>,
    busy: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onToggle: (Int, Int, Boolean) -> Unit,
    onText: (Int, String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = (questionnaire?.get("title") as? JsonPrimitive)?.content ?: "Fragebogen"
    val intro = (questionnaire?.get("intro_text") as? JsonArray)?.mapNotNull { entry ->
        val obj = entry as? JsonObject ?: return@mapNotNull null
        val header = (obj["header"] as? JsonPrimitive)?.content.orEmpty()
        val body = (obj["body"] as? JsonPrimitive)?.content.orEmpty()
        (header + "\n" + body).trim().takeIf { it.isNotBlank() }
    }.orEmpty()
    val questions = parsePolls(questionnaire)
    val finalText = (questionnaire?.get("final_text") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.content }
        .orEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        SectionHeader(title, actionLabel = "Neu laden", onAction = onRefresh, busy = busy)
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        if (questionnaire == null) {
            EmptyState(
                Icons.Default.List,
                "Fragebogen lädt",
                "Jobnet stellt den Fragebogen bereit, sobald Angaben offen sind.",
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRefresh, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Erneut laden")
            }
            return
        }
        intro.forEach { block ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Text(block, Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
        }

        questions.forEachIndexed { index, question ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "${index + 1}. ${question.text}",
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        if (question.multi) "Mehrfachauswahl" else "Eine Antwort",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (question.options.isEmpty()) {
                        OutlinedTextField(
                            value = texts[question.id].orEmpty(),
                            onValueChange = { onText(question.id, it) },
                            label = { Text("Antwort") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            question.options.forEach { option ->
                                val selected = answers[question.id]?.contains(option.id) == true
                                if (question.multi) {
                                    androidx.compose.foundation.layout.Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = selected,
                                            onCheckedChange = {
                                                onToggle(question.id, option.id, true)
                                            },
                                        )
                                        Text(option.text, style = MaterialTheme.typography.bodySmall)
                                    }
                                } else {
                                    androidx.compose.foundation.layout.Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = selected,
                                            onClick = { onToggle(question.id, option.id, false) },
                                        )
                                        Text(option.text, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (finalText.isNotEmpty()) {
            Text(
                finalText.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
        }
        Button(
            onClick = onSubmit,
            enabled = !busy && questions.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Antworten senden") }
        Spacer(Modifier.height(24.dp))
    }
}

private fun parsePolls(questionnaire: JsonObject?): List<PollQuestion> {
    val array = questionnaire?.get("questions") as? JsonArray ?: return emptyList()
    return array.mapNotNull { entry ->
        val obj = entry as? JsonObject ?: return@mapNotNull null
        val id = (obj["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@mapNotNull null
        val type = (obj["answer_type"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val text = (obj["question"] as? JsonPrimitive)?.content
            ?: (obj["label"] as? JsonPrimitive)?.content
            ?: "Frage $id"
        val options = (obj["answer_options"] as? JsonArray)?.mapNotNull { option ->
            val optionObj = option as? JsonObject ?: return@mapNotNull null
            val optionId = (optionObj["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@mapNotNull null
            PollOption(optionId, (optionObj["answer"] as? JsonPrimitive)?.content.orEmpty())
        }.orEmpty()
        PollQuestion(id = id, text = text, multi = type == 4, options = options)
    }
}
