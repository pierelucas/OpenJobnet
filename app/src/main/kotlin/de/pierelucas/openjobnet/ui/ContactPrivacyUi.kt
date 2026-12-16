package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.session.ContactPrivacy

@Composable
fun SmtpPrivacyNotice() {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Text(
            "Deine Absenderadresse kann über den SMTP-Server weiterhin sichtbar sein. " +
                "Wechsle den Absender oder nutze ein separates E-Mail-Konto statt deines privaten Kontos.",
            Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun ContactPrivacyCard(
    value: ContactPrivacy,
    onChange: (ContactPrivacy) -> Unit,
    mail: Boolean,
    compact: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(!compact) }
    val summary = when {
        value.hidePhone && value.hideEmail -> "Telefon und E-Mail ausgeblendet"
        value.hidePhone -> "Telefon ausgeblendet"
        value.hideEmail -> "E-Mail ausgeblendet"
        else -> "Telefon und E-Mail anzeigen"
    }
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Meine Kontaktdaten", style = MaterialTheme.typography.titleMedium)
                    Text(if (expanded) "Gilt für alle Bewerbungen per Brief und E-Mail." else summary,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (compact) TextButton({ expanded = !expanded }) { Text(if (expanded) "Fertig" else "Ändern") }
            }
            if (expanded) {
                PrivacySwitch("Telefonnummer verbergen", value.hidePhone) { onChange(value.copy(hidePhone = it)) }
                PrivacySwitch("E-Mail-Adresse verbergen", value.hideEmail) { onChange(value.copy(hideEmail = it)) }
            }
            if (value.active && (expanded || !mail)) {
                Text("Gilt für Anschreiben, Mailtext und erstellten Jobnet-Lebenslauf. Eigene Anhänge bitte selbst prüfen.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (mail && value.hideEmail) {
                Spacer(Modifier.height(8.dp))
                SmtpPrivacyNotice()
            }
        }
    }
}

@Composable
private fun PrivacySwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}
