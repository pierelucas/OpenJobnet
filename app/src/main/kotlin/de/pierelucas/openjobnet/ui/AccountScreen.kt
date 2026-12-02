package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.UserSummary

@Composable
fun AccountScreen(
    account: UserSummary?,
    busy: Boolean,
    error: String?,
    draftCount: Int,
    sentCount: Int,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onNotepad: () -> Unit,
    onMessages: () -> Unit,
    onLogout: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("Konto", actionLabel = "Aktualisieren", onAction = onRefresh, busy = busy)
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Jobnet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                LabeledValue("Name", account?.name ?: "nicht geladen")
                LabeledValue("E-Mail", account?.email ?: "nicht geladen")
                Spacer(Modifier.height(8.dp))
                StatusChip(
                    if (account != null) "verbunden" else "nicht geladen",
                    if (account != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Lokal", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row {
                    LabeledValue("Bewerbungen", draftCount.toString(), Modifier.weight(1f))
                    LabeledValue("Gesendet", sentCount.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Entwürfe, PDFs und Dokumente liegen im App-Speicher.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onNotepad, modifier = Modifier.weight(1f)) { Text("Notizen") }
                    OutlinedButton(onClick = onMessages, modifier = Modifier.weight(1f)) { Text("Nachrichten") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onSettings) { Text("Einstellungen") }
            }
        }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
            Text("Abmelden")
        }
        Spacer(Modifier.height(16.dp))
    }
}
