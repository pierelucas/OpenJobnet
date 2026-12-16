package de.pierelucas.openjobnet.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.EditorState
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.local.DocCategory
import de.pierelucas.openjobnet.local.DocKind
import de.pierelucas.openjobnet.local.DraftKind
import de.pierelucas.openjobnet.local.DraftStatus
import de.pierelucas.openjobnet.local.JOBNET_CV_ID
import de.pierelucas.openjobnet.local.LocalDocument
import de.pierelucas.openjobnet.session.WritingStyle
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.foundation.selection.toggleable
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DraftEditorScreen(
    vm: de.pierelucas.openjobnet.AppViewModel,
    profile: de.pierelucas.openjobnet.session.ApplicantProfile,
    draft: CoverDraft,
    editor: EditorState,
    documents: List<LocalDocument>,
    busy: Boolean,
    error: String?,
    profileReady: Boolean,
    smtpReady: Boolean,
    llmConfigured: Boolean = true,
    smtpCleartext: Boolean = false,
    onRecipient: (String) -> Unit,
    onSubject: (String) -> Unit,
    onLetter: (String) -> Unit,
    onMail: (String) -> Unit,
    onStyle: (WritingStyle) -> Unit,
    onInstruction: (String) -> Unit,
    onSave: () -> Unit,
    onRegenerate: (Boolean) -> Unit,
    onSend: () -> Unit,
    onPreview: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    onClearDraftError: () -> Unit,
    onAutosave: () -> Unit,
    onToggleAttachment: (String) -> Unit,
) {
    val privacy = vm.contactPrivacy
    val contacts = remember(profile, privacy) { de.pierelucas.openjobnet.session.ApplicationContacts(profile, privacy) }
    val postal = editor.postal
    val readOnly = draft.isSent || draft.postal.locked
    vm.review?.takeIf { it.editor.draftId == draft.id }?.let { PostalReview(vm, it) }
    var primed by remember(draft.id) { mutableStateOf(false) }
    LaunchedEffect(draft.id, editor.recipient, editor.subject, editor.letterText, editor.mailText) {
        if (readOnly) return@LaunchedEffect
        if (!primed) {
            primed = true
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(800)
        onAutosave()
    }
    var askRegenerate by remember { mutableStateOf(false) }
    var askSend by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val disabled = busy || editor.generating || readOnly
    // Ids of deleted documents stay in old drafts; doSend skips them, so do not count them.
    val validAttachments = editor.attachmentIds.distinct().count { id ->
        id == JOBNET_CV_ID || documents.any { it.id == id }
    }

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
        if (draft.templateFallback && !draft.isSent) {
            MessageBanner(
                "Das LLM war nicht erreichbar, der Text ist nur die Vorlage. Die Bewerbung wurde nicht gesendet und ist " +
                    "vom Sammelversand ausgenommen, bis du den Text änderst oder neu erzeugst.",
                isError = true,
            ) {}
            Spacer(Modifier.height(8.dp))
        }
        if (!draft.error.isNullOrBlank()) {
            MessageBanner(draft.error, isError = true, onDismiss = onClearDraftError)
            Spacer(Modifier.height(8.dp))
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            draft.job.title.ifBlank { "Stelle" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            listOfNotNull(
                                draft.job.company.takeIf { it.isNotBlank() },
                                draft.job.location.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusChip(
                        if (draft.kind == DraftKind.Letter) "Anschreiben" else postal.order?.label ?: statusText(draft),
                        when (draft.status) {
                            DraftStatus.Sent -> MaterialTheme.colorScheme.primary
                            DraftStatus.Failed -> MaterialTheme.colorScheme.error
                            DraftStatus.Draft -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (draft.sentAt != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        (if (postal.enabled) "Beauftragt am " else "Gesendet am ") + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
                            .format(Date(draft.sentAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (!profileReady) {
            Spacer(Modifier.height(8.dp))
            MessageBanner("Profilname fehlt. Ergänze ihn in den Einstellungen.", isError = true) {}
        }
        if (draft.kind == DraftKind.Application) Delivery(vm, postal, profile, readOnly, draft.job.company, draft.job.description)
        if (!readOnly) ContactPrivacyCard(privacy, vm::updateContactPrivacy,
            mail = draft.kind == DraftKind.Application && !postal.enabled, compact = true)
        if (!readOnly && privacy.hideEmail && privacy.hidePhone && !profile.hasAddress) {
            MessageBanner("Für Antworten per Post fehlt deine vollständige Anschrift im Profil.", isError = true) {}
        }
        if (draft.kind == DraftKind.Application && !postal.enabled && !smtpReady) {
            Spacer(Modifier.height(8.dp))
            MessageBanner("SMTP ist noch nicht konfiguriert. Senden ist erst nach dem Einrichten möglich.", isError = true) {}
        }

        if (draft.kind == DraftKind.Application && !postal.enabled) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = editor.recipient,
                onValueChange = onRecipient,
                label = { Text("Empfänger (E-Mail)") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Email,
                    autoCorrectEnabled = false,
                ),
                enabled = !readOnly,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = if (readOnly) draft.subject else contacts.text(editor.subject),
            onValueChange = onSubject,
            label = { Text("Betreff") },
            singleLine = true,
            enabled = !readOnly,
            modifier = Modifier.fillMaxWidth(),
        )

        if (!readOnly) {
            Spacer(Modifier.height(12.dp))
            Text("Variante", style = MaterialTheme.typography.labelMedium)
            StyleDropdown(
                selected = editor.style,
                allowAuto = false,
                enabled = !disabled,
                onSelect = { style -> style?.let(onStyle) },
            )
            Text(
                editor.style.hint + ". Gilt beim nächsten „Neu erzeugen“.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = editor.instruction,
                onValueChange = onInstruction,
                label = { Text("Zusatz-Anweisung (optional)") },
                placeholder = { Text("z. B. Bezug auf Kita-Erfahrung, max. 200 Wörter") },
                minLines = 2,
                enabled = !disabled,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (editor.letterText.isBlank() && editor.mailText.isBlank()) {
                            onRegenerate(false)
                        } else {
                            askRegenerate = true
                        }
                    },
                    enabled = !disabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text(" Neu erzeugen")
                }
                OutlinedButton(
                    onClick = onSave,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Speichern") }
            }
        }

        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = if (readOnly) draft.letterText else contacts.text(editor.letterText),
            onValueChange = onLetter,
            label = { Text("Anschreiben") },
            minLines = 12,
            enabled = !readOnly,
            modifier = Modifier.fillMaxWidth(),
        )
        if (draft.kind == DraftKind.Application && !postal.enabled) {
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = if (readOnly) draft.mailText else contacts.text(editor.mailText),
                onValueChange = onMail,
                label = { Text("E-Mail-Text") },
                minLines = 6,
                enabled = !readOnly,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(14.dp))
        Text(if (postal.enabled) "Bewerbungsunterlagen" else "Anhänge", style = MaterialTheme.typography.labelMedium)
        Text(
            if (postal.enabled) "Das Anschreiben wird zuerst gedruckt. Prüfe alle Seiten vor dem Versand."
            else "Anschreiben-PDF wird immer angehängt. Die Auswahl gilt nur für diesen Entwurf.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        AttachmentRow(
            label = "Jobnet-Lebenslauf (PDF)",
            checked = JOBNET_CV_ID in editor.attachmentIds,
            enabled = !readOnly,
            onToggle = { onToggleAttachment(JOBNET_CV_ID) },
        )
        documents.filter { it.kind != DocKind.Unterschrift }.forEach { document ->
            AttachmentRow(
                label = if (document.category == DocCategory.Other) {
                    "${document.name} · ${document.kind.label}"
                } else {
                    document.name
                },
                checked = document.id in editor.attachmentIds,
                enabled = !readOnly,
                onToggle = { onToggleAttachment(document.id) },
            )
        }
        if (documents.isEmpty()) {
            Text(
                "Eigene Dokumente lassen sich unter Mehr → Dokumente importieren.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(14.dp))
        if (postal.enabled) {
            if (!readOnly) PrintControls(vm, postal, !disabled && !vm.postalBusy, onSave)
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPreview, modifier = Modifier.weight(1f)) {
                Text("PDF-Vorschau")
            }
            OutlinedButton(
                onClick = onSave,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) { Text("Speichern") }
        }

        if (draft.kind == DraftKind.Application && !readOnly && !postal.enabled) {
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { askSend = true },
                enabled = !disabled && editor.recipient.contains('@'),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Send, contentDescription = null)
                Text(" E-Mail senden")
            }
        }

        Spacer(Modifier.height(16.dp))
        OutlinedButton(
            onClick = { askDelete = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text(" Löschen", color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(24.dp))
    }

    if (askRegenerate) {
        AlertDialog(
            onDismissRequest = { askRegenerate = false },
            title = { Text("Text neu erzeugen?") },
            text = { Text("Der bisherige Anschreiben- und Mailtext wird ersetzt. Manuelle Änderungen gehen verloren.") },
            confirmButton = {
                TextButton(onClick = {
                    askRegenerate = false
                    onRegenerate(false)
                }) { Text("Neu erzeugen") }
            },
            dismissButton = { TextButton(onClick = { askRegenerate = false }) { Text("Abbrechen") } },
        )
    }

    if (askSend) {
        AlertDialog(
            onDismissRequest = { askSend = false },
            title = { Text("Jetzt senden?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Empfänger: ${editor.recipient.ifBlank { "—" }}\n\n" +
                            "Gesendet wird der aktuelle Mailtext mit Anschreiben-PDF und " +
                            when (validAttachments) {
                                0 -> "ohne weitere Anhänge."
                                1 -> "1 ausgewählten Anhang."
                                else -> "$validAttachments ausgewählten Anhängen."
                            },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (!llmConfigured) {
                        Text(
                            "Die App sendet den vorliegenden Text. Ohne Änderungen bleibt die Vorlage erhalten.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (privacy.hideEmail) SmtpPrivacyNotice()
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
                TextButton(onClick = {
                    askSend = false
                    onSend()
                }) { Text("Senden") }
            },
            dismissButton = { TextButton(onClick = { askSend = false }) { Text("Abbrechen") } },
        )
    }

    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("Eintrag löschen?") },
            text = { Text(if (draft.postal.order != null) "Nur der lokale Eintrag wird gelöscht. Der Auftrag bei LetterXpress bleibt bestehen."
                else "Der Entwurf und ein eventueller Sendestatus werden entfernt.") },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    onDelete()
                }) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Abbrechen") } },
        )
    }
}

private fun statusText(draft: CoverDraft): String = when (draft.status) {
    DraftStatus.Sent -> "gesendet"
    DraftStatus.Failed -> "Fehler"
    DraftStatus.Draft -> "offen"
}

@Composable
private fun AttachmentRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    // The whole row is the touch target and one checkbox for TalkBack, not only the box.
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .padding(vertical = 2.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}
