package de.pierelucas.openjobnet.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import de.pierelucas.openjobnet.local.DocCategory
import de.pierelucas.openjobnet.local.DocKind
import de.pierelucas.openjobnet.local.LocalDocument
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DocumentsScreen(
    documents: List<LocalDocument>,
    jobnetCvIncluded: Boolean,
    busy: Boolean,
    error: String?,
    onResume: () -> Unit,
    onPreviewCv: () -> Unit,
    onImportCv: (Uri) -> Unit,
    onImportOther: (Uri, DocKind) -> Unit,
    onDelete: (String) -> Unit,
    onToggleIncluded: (String, Boolean) -> Unit,
    onToggleJobnetCv: (Boolean) -> Unit,
    onUpload: (String) -> Unit,
    onShare: (String) -> File?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var deleteTarget by remember { mutableStateOf<LocalDocument?>(null) }
    var otherDialog by remember { mutableStateOf(false) }
    var otherKind by remember { mutableStateOf(DocKind.Zeugnis) }
    val cvPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportCv(uri)
    }
    val otherPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportOther(uri, otherKind)
    }

    val ownCvs = documents.filter { it.category == DocCategory.OwnCv }
    val others = documents.filter { it.category == DocCategory.Other }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SectionHeader("Dokumente")
            if (error != null) {
                MessageBanner(error, isError = true, onDismiss = onDismiss)
                Spacer(Modifier.height(8.dp))
            }
            Text(
                "Dateien bleiben im App-Speicher. Maximal 15 MB pro Datei.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { GroupHeader("Jobnet-Lebenslauf") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Aus dem Jobnet-Profil", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Wird beim Senden als Lebenslauf.pdf erzeugt.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = jobnetCvIncluded, onCheckedChange = onToggleJobnetCv)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onPreviewCv, enabled = !busy) { Text("Vorschau") }
                        OutlinedButton(onClick = onResume, enabled = !busy) { Text("Bearbeiten") }
                    }
                }
            }
        }

        item {
            GroupHeader(
                title = "Eigene Lebensläufe",
                actionLabel = "Importieren",
                onAction = { cvPicker.launch(arrayOf("application/pdf", "image/*", "*/*")) },
            )
        }
        if (ownCvs.isEmpty()) {
            item {
                Text(
                    "Noch kein eigener Lebenslauf. Importiere ein PDF oder Bild.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(ownCvs, key = { it.id }) { document ->
                DocumentCard(
                    document = document,
                    busy = busy,
                    onToggleIncluded = { onToggleIncluded(document.id, it) },
                    onUpload = { onUpload(document.id) },
                    onShare = {
                        shareDocument(context, document, onShare)
                    },
                    onDelete = { deleteTarget = document },
                )
            }
        }

        item {
            GroupHeader(
                title = "Andere Dokumente",
                actionLabel = "Importieren",
                onAction = { otherDialog = true },
            )
        }
        if (others.isEmpty()) {
            item {
                Text(
                    "Zeugnisse, Zertifikate, Foto oder Arbeitsproben.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(others, key = { it.id }) { document ->
                DocumentCard(
                    document = document,
                    busy = busy,
                    onToggleIncluded = { onToggleIncluded(document.id, it) },
                    onUpload = { onUpload(document.id) },
                    onShare = {
                        shareDocument(context, document, onShare)
                    },
                    onDelete = { deleteTarget = document },
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }

    if (otherDialog) {
        AlertDialog(
            onDismissRequest = { otherDialog = false },
            title = { Text("Dokument importieren") },
            text = {
                Column {
                    Text("Art auswählen", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DocKind.entries.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { kind ->
                                    FilterChip(
                                        selected = otherKind == kind,
                                        onClick = { otherKind = kind },
                                        label = { Text(kind.label) },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    otherDialog = false
                    otherPicker.launch(arrayOf("application/pdf", "image/*", "*/*"))
                }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text(" Datei wählen")
                }
            },
            dismissButton = { TextButton(onClick = { otherDialog = false }) { Text("Abbrechen") } },
        )
    }

    deleteTarget?.let { document ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Dokument löschen?") },
            text = { Text("${document.name} wird aus dem App-Speicher entfernt.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDelete(document.id)
                }) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun GroupHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun DocumentCard(
    document: LocalDocument,
    busy: Boolean,
    onToggleIncluded: (Boolean) -> Unit,
    onUpload: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(document.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${sizeText(document.size)} · " +
                            SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(document.createdAt)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = document.includeByDefault, onCheckedChange = onToggleIncluded, enabled = !busy)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (document.category == DocCategory.Other) {
                    StatusChip(document.kind.label, MaterialTheme.colorScheme.primary)
                }
                if (document.uploadedToJobnet) {
                    StatusChip("bei Jobnet", MaterialTheme.colorScheme.primary)
                }
                if (document.includeByDefault) {
                    StatusChip("Anhängen", MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onUpload, enabled = !busy) {
                    Text(if (document.uploadedToJobnet) "Erneut hochladen" else "Zu Jobnet")
                }
                TextButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = null)
                    Text(" Teilen")
                }
                TextButton(onClick = onDelete) {
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private fun shareDocument(context: android.content.Context, document: LocalDocument, onShare: (String) -> File?) {
    val file = onShare(document.id) ?: return
    if (!file.exists()) return
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = document.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Teilen"))
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.GERMANY, "%.1f MB", bytes / 1024f / 1024f)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
