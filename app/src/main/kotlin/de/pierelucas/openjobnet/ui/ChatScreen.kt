package de.pierelucas.openjobnet.ui

import android.content.Intent
import android.net.Uri
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.chat.ChatContact
import de.pierelucas.openjobnet.chat.ChatLine
import de.pierelucas.openjobnet.chat.chatImageSources

@Composable
fun ChatListScreen(
    contacts: List<ChatContact>,
    connected: Boolean,
    busy: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onOpen: (ChatContact) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader(
            "Berater-Chat",
            actionLabel = "Aktualisieren",
            onAction = onRefresh,
            busy = busy,
        )
        Text(
            if (connected) "Verbunden" else "Nicht verbunden",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            MessageBanner(error, isError = true, onDismiss = onDismiss)
        }
        Spacer(Modifier.height(8.dp))
        if (contacts.isEmpty()) {
            EmptyState(Icons.Default.Person, "Keine Kontakte", "Die Liste kommt über den Chat-Socket, sobald Jobnet sie schickt.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(contacts, key = { it.id }) { contact ->
                    Card(
                        onClick = { onOpen(contact) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(contact.title, fontWeight = FontWeight.SemiBold)
                            if (contact.status.isNotBlank()) {
                                Text(contact.status, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatThreadScreen(
    contact: ChatContact?,
    lines: List<ChatLine>,
    selfId: Int,
    error: String?,
    onSend: (String) -> Boolean,
    onCall: () -> Unit,
    onOpenLink: (String) -> Unit,
    onLoadImage: suspend (String) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val context = LocalContext.current
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader(contact?.title ?: "Chat")
        if (de.pierelucas.openjobnet.session.Features.VIDEO_CALL && contact?.isRtc == true) {
            TextButton(onClick = onCall) { Text("Videoanruf") }
        }
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(lines, key = { it.id }) { line ->
                val mine = selfId != 0 && line.fromId == selfId
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (mine) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        val images = chatImageSources(line.body)
                        if (line.type == de.pierelucas.openjobnet.chat.CHAT_LINE_CALL_LINK) {
                            val link = Regex("""https?://\S+""").find(line.body)?.value
                            Text(
                                "Gesprächslink",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    if (link.isNullOrBlank()) return@TextButton
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
                                        .addCategory(Intent.CATEGORY_BROWSABLE)
                                    runCatching { context.startActivity(intent) }
                                },
                            ) { Text(line.body) }
                        } else if (line.body.isNotBlank() && images.isEmpty()) {
                            val link = Regex("""https?://\S+""").find(line.body)?.value
                            if (link != null) {
                                TextButton(onClick = { onOpenLink(link) }) { Text(line.body) }
                            } else {
                                Text(line.body)
                            }
                        }
                        images.forEach { url ->
                            ChatImage(url, onLoadImage)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                label = { Text("Nachricht") },
                minLines = 1,
            )
            Button(
                onClick = {
                    if (onSend(text)) text = ""
                },
                enabled = text.isNotBlank(),
            ) { Text("Senden") }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ChatImage(url: String, onLoadImage: suspend (String) -> ByteArray?) {
    var bytes by remember(url) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(url) { bytes = onLoadImage(url) }
    val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = "Bild", modifier = Modifier.size(180.dp))
    } else {
        Text("Bild", style = MaterialTheme.typography.bodySmall)
    }
}
