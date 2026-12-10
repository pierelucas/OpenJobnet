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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.UserCounts
import de.pierelucas.openjobnet.api.UserSummary

@Composable
fun MoreScreen(
    account: UserSummary?,
    counts: UserCounts?,
    busy: Boolean,
    demo: Boolean,
    draftCount: Int,
    documentCount: Int,
    onResume: () -> Unit,
    onProfessionProfile: () -> Unit,
    onQuestionnaire: () -> Unit,
    onDocuments: () -> Unit,
    onChat: () -> Unit = {},
    onAccount: () -> Unit,
    onLegal: () -> Unit,
    onRefresh: () -> Unit,
    onChangePassword: (String, String, String) -> Unit,
    onDeleteAccount: () -> Unit,
    onLogout: () -> Unit,
) {
    var passwordDialog by remember { mutableStateOf(false) }
    var deleteDialog by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        SectionHeader("Mehr", actionLabel = "Aktualisieren", onAction = onRefresh, busy = busy && !demo)

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    account?.name?.takeIf { it.isNotBlank() } ?: "Jobnet-Konto",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    account?.email ?: if (demo) "Demo-Modus" else "nicht geladen",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LabeledValue("Stellen", counts?.all?.toString() ?: "–", Modifier.weight(1f))
                    LabeledValue("Nachrichten", counts?.messagesUnread?.toString() ?: "–", Modifier.weight(1f))
                    LabeledValue("Notizen", counts?.notepad?.toString() ?: "–", Modifier.weight(1f))
                    LabeledValue("Chat", counts?.chat?.toString() ?: "–", Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LabeledValue("Bewerbungen", draftCount.toString(), Modifier.weight(1f))
                    LabeledValue("Dateien", documentCount.toString(), Modifier.weight(1f))
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        ActionRow("Profil", "Daten, Wünsche und Verfügbarkeit bei Jobnet", onResume)
        Spacer(Modifier.height(8.dp))
        ActionRow("Berufsprofil", "Berufe, Einsatzorte und Einstellungen für den Jobagenten", onProfessionProfile)
        Spacer(Modifier.height(8.dp))
        ActionRow("Fragebogen", "Angaben für die Vermittlung", onQuestionnaire)
        Spacer(Modifier.height(8.dp))
        ActionRow("Dokumente", "Anhänge für Bewerbungen", onDocuments)
        Spacer(Modifier.height(8.dp))
        ActionRow("Berater-Chat", "Direktnachrichten an die Beratung", onChat)
        Spacer(Modifier.height(8.dp))
        ActionRow("Konto", "Verbindung und lokale Daten", onAccount)
        Spacer(Modifier.height(8.dp))
        ActionRow("Datenschutz und Impressum", "Texte von Jobnet", onLegal)

        Spacer(Modifier.height(18.dp))
        Text("Sicherheit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { passwordDialog = true },
            enabled = !busy && !demo,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Passwort ändern") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { deleteDialog = true },
            enabled = !busy && !demo,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Konto löschen") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
            Text("Abmelden")
        }

        Spacer(Modifier.height(24.dp))
    }

    if (passwordDialog) {
        ChangePasswordDialog(
            onDismiss = { passwordDialog = false },
            onSave = { old, new, confirm ->
                passwordDialog = false
                onChangePassword(old, new, confirm)
            },
        )
    }
    if (deleteDialog) {
        AlertDialog(
            onDismissRequest = { deleteDialog = false },
            title = { Text("Konto wirklich löschen?") },
            text = {
                Text(
                    "Das Jobnet-Konto wird dauerhaft gelöscht. Lokale Entwürfe und Dokumente bleiben auf dem Gerät.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteDialog = false
                    onDeleteAccount()
                }) { Text("Löschen") }
            },
            dismissButton = {
                TextButton(onClick = { deleteDialog = false }) { Text("Abbrechen") }
            },
        )
    }
}

@Composable
private fun ChangePasswordDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit,
) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Passwort ändern") },
        text = {
            Column {
                OutlinedTextField(
                    value = old,
                    onValueChange = { old = it },
                    label = { Text("Aktuelles Passwort") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = new,
                    onValueChange = { new = it },
                    label = { Text("Neues Passwort") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Neues Passwort wiederholen") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(old, new, confirm) },
                enabled = old.isNotBlank() && new.isNotBlank() && confirm.isNotBlank(),
            ) { Text("Ändern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
