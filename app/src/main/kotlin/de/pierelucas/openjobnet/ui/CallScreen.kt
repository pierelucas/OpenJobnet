package de.pierelucas.openjobnet.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun CallScreen(
    name: String,
    photo: String,
    link: String,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val context = LocalContext.current
    DisposableEffect(link) {
        val tone = runCatching {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80).also { it.startTone(ToneGenerator.TONE_PROP_BEEP, 180) }
        }.getOrNull()
        val vibrator = context.getSystemService(Vibrator::class.java)
        runCatching {
            vibrator?.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        onDispose { tone?.release() }
    }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("Videoanruf", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        Text(name.ifBlank { "Unbekannter Anrufer" }, style = MaterialTheme.typography.titleLarge)
        if (photo.startsWith("http")) {
            Spacer(Modifier.height(8.dp))
            Text("Foto liegt vor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAccept, enabled = link.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Annehmen")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onDecline, modifier = Modifier.fillMaxWidth()) {
            Text("Ablehnen")
        }
    }
}
