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
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.api.RawRow

@Composable
fun MessagesScreen(
    rows: List<RawRow>,
    type: Int,
    busy: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onType: (Int) -> Unit,
    onOpen: (RawRow) -> Unit,
    onCompose: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("Nachrichten", actionLabel = "Aktualisieren", onAction = onRefresh, busy = busy)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val labels = listOf("Posteingang", "Gesendet", "Entwürfe")
            labels.forEachIndexed { index, label ->
                FilterChip(
                    selected = type == index,
                    onClick = { onType(index) },
                    label = { Text(label) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = onCompose, enabled = !busy) {
            androidx.compose.material3.Icon(Icons.Default.Edit, contentDescription = null)
            Text(" Neue Nachricht")
        }
        Spacer(Modifier.height(6.dp))
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        Box(Modifier.weight(1f)) {
        if (rows.isEmpty()) {
            EmptyState(Icons.Default.Email, "Keine Nachrichten", "Nachrichten der Jobnet-Beratung erscheinen hier.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(rows, key = { index, row -> "${row.id}-$index" }) { _, row ->
                    Card(
                        onClick = { onOpen(row) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(row.title, fontWeight = FontWeight.SemiBold)
                            if (row.subtitle.isNotBlank()) {
                                Text(
                                    row.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (row.body.isNotBlank()) {
                                Text(
                                    row.body.take(120),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun MessageDetailScreen(
    row: RawRow?,
    type: Int,
    error: String?,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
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
            EmptyState(Icons.Default.Email, "Nachricht lädt", "Bitte einen Moment.")
            return
        }
        Text(row.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (row.subtitle.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(row.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Text(
                row.body.ifBlank { "Kein Text" },
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (type == 2 && onEdit != null) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Bearbeiten") }
        }
        if (type != 1) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                Text(if (type == 2) "Entwurf löschen" else "Nachricht löschen")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
