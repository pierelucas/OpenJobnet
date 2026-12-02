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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.letter.LlmProviders
import de.pierelucas.openjobnet.session.Accent
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.LetterTemplate
import de.pierelucas.openjobnet.session.SmtpSecurity
import de.pierelucas.openjobnet.session.ThemeMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    themeMode: ThemeMode,
    accent: Accent,
    letterTemplate: LetterTemplate,
    profile: ApplicantProfile,
    llmConfigured: Boolean,
    smtpConfigured: Boolean,
    initialLlmBaseUrl: String,
    initialLlmModel: String,
    initialLlmProvider: String,
    llmModels: List<String>,
    llmModelsLive: Boolean?,
    llmModelsLoading: Boolean,
    language: String,
    notificationSound: Boolean,
    notificationVibration: Boolean,
    initialSmtpHost: String,
    initialSmtpPort: Int,
    initialSmtpSecurity: SmtpSecurity,
    initialSmtpUser: String,
    initialSmtpFromName: String,
    initialSmtpFromEmail: String,
    onTheme: (ThemeMode) -> Unit,
    onAccent: (Accent) -> Unit,
    onTemplate: (LetterTemplate) -> Unit,
    onPreviewTemplate: (LetterTemplate) -> Unit,
    onProfile: (String, String, String, String, String, String, String) -> Unit,
    onLlm: (String, String, String) -> Unit,
    onLlmProvider: (String) -> Unit,
    onFetchModels: (quiet: Boolean) -> Unit,
    onLanguage: (String) -> Unit,
    onSound: (Boolean) -> Unit,
    onVibration: (Boolean) -> Unit,
    onSmtp: (String, Int, SmtpSecurity, String, String, String, String) -> Unit,
    onTestSmtp: () -> Unit,
) {
    var name by remember(profile) { mutableStateOf(profile.name) }
    var street by remember(profile) { mutableStateOf(profile.street) }
    var zip by remember(profile) { mutableStateOf(profile.zip) }
    var city by remember(profile) { mutableStateOf(profile.city) }
    var phone by remember(profile) { mutableStateOf(profile.phone) }
    var email by remember(profile) { mutableStateOf(profile.email) }
    var profileText by remember(profile) { mutableStateOf(profile.profileText) }

    var llmUrl by remember(initialLlmBaseUrl) { mutableStateOf(initialLlmBaseUrl) }
    var llmModel by remember(initialLlmModel) { mutableStateOf(initialLlmModel) }
    var llmKey by remember { mutableStateOf("") }
    var provider by remember(initialLlmProvider) { mutableStateOf(initialLlmProvider) }
    var modelMenu by remember { mutableStateOf(false) }

    LaunchedEffect(initialLlmBaseUrl, llmModels.size) {
        if (llmModels.isEmpty() && initialLlmBaseUrl.isNotBlank()) onFetchModels(true)
    }

    var smtpHost by remember(initialSmtpHost) { mutableStateOf(initialSmtpHost) }
    var smtpPort by remember(initialSmtpPort) { mutableStateOf(initialSmtpPort.toString()) }
    var smtpUser by remember(initialSmtpUser) { mutableStateOf(initialSmtpUser) }
    var smtpPassword by remember { mutableStateOf("") }
    var smtpFromName by remember(initialSmtpFromName) { mutableStateOf(initialSmtpFromName) }
    var smtpFromEmail by remember(initialSmtpFromEmail) { mutableStateOf(initialSmtpFromEmail) }
    var smtpSecurity by remember(initialSmtpSecurity) { mutableStateOf(initialSmtpSecurity) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Section("Profil")
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Vor- und Nachname") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = street,
            onValueChange = { street = it },
            label = { Text("Straße und Hausnummer") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = zip,
                onValueChange = { zip = it },
                label = { Text("PLZ") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = city,
                onValueChange = { city = it },
                label = { Text("Ort") },
                singleLine = true,
                modifier = Modifier.weight(2f),
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = phone,
            onValueChange = { phone = it },
            label = { Text("Telefon (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Eigene E-Mail (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = profileText,
            onValueChange = { profileText = it },
            label = { Text("Kurzprofil / Qualifikationen") },
            placeholder = { Text("Beruf, Erfahrung, Stärken. Wird für LLM und Vorlage genutzt.") },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onProfile(name, street, zip, city, phone, email, profileText) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Profil speichern") }

        Spacer(Modifier.height(18.dp))
        Section("KI zum Schreiben (LLM)")
        Text(
            if (llmConfigured) "Konfiguriert. Ohne LLM wird eine lokale Vorlage verwendet."
            else "Optional. Ohne LLM wird eine lokale Vorlage verwendet.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Text("Anbieter", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LlmProviders.all.forEach { item ->
                FilterChip(
                    selected = provider == item.id,
                    onClick = {
                        provider = item.id
                        if (item.baseUrl.isNotBlank()) llmUrl = item.baseUrl
                        onLlmProvider(item.id)
                    },
                    label = { Text(item.label) },
                )
            }
        }
        val current = LlmProviders.byId(provider)
        if (!current?.hint.isNullOrBlank()) {
            Text(
                current?.hint.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = llmUrl,
            onValueChange = { llmUrl = it },
            label = { Text("Base-URL") },
            placeholder = { Text("https://api.openai.com/v1") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Column {
            OutlinedTextField(
                value = llmModel,
                onValueChange = { llmModel = it },
                label = { Text("Modell") },
                placeholder = { Text("gpt-4.1-mini") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { modelMenu = true }, enabled = llmModels.isNotEmpty()) {
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = "Modelle",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                llmModels.take(60).forEach { name ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            llmModel = name
                            modelMenu = false
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = llmKey,
            onValueChange = { llmKey = it },
            label = { Text("API-Key") },
            placeholder = { Text(if (llmConfigured) "gespeichert – leer lassen" else "sk-…") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onLlm(llmUrl, llmModel, llmKey); llmKey = "" },
                modifier = Modifier.weight(1f),
            ) { Text("LLM speichern") }
            OutlinedButton(
                onClick = { onLlm(llmUrl, llmModel, llmKey); onFetchModels(false) },
                enabled = !llmModelsLoading,
                modifier = Modifier.weight(1f),
            ) {
                if (llmModelsLoading) {
                    CircularProgressIndicator(Modifier.height(16.dp), strokeWidth = 2.dp)
                } else {
                    Text("Modelle laden")
                }
            }
        }
        if (llmModels.isNotEmpty()) {
            Text(
                if (llmModelsLive == true) {
                    "${llmModels.size} Modelle vom Anbieter – tippe auf den Pfeil im Feld „Modell“."
                } else {
                    "${llmModels.size} Vorschläge – „Modelle laden“ holt die aktuelle Liste."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(18.dp))
        Section("SMTP")
        Text(
            (if (smtpConfigured) "Konfiguriert. Versand läuft direkt vom Gerät. "
            else "Für den Versand nötig. Zugangsdaten liegen im Android-Keystore. ") +
                "Gmail braucht ein App-Passwort; Microsoft 365 OAuth wird nicht unterstützt.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = smtpHost,
            onValueChange = { smtpHost = it },
            label = { Text("Server") },
            placeholder = { Text("smtp.example.org") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = smtpPort,
                onValueChange = { smtpPort = it.filter { ch -> ch.isDigit() } },
                label = { Text("Port") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            Column(Modifier.weight(2f)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmtpSecurity.entries.forEach { security ->
                        FilterChip(
                            selected = smtpSecurity == security,
                            onClick = {
                                smtpSecurity = security
                                smtpPort = when (security) {
                                    SmtpSecurity.Ssl -> "465"
                                    SmtpSecurity.StartTls -> "587"
                                    SmtpSecurity.None -> "25"
                                }
                            },
                            label = {
                                Text(
                                    when (security) {
                                        SmtpSecurity.Ssl -> "SSL"
                                        SmtpSecurity.StartTls -> "STARTTLS"
                                        SmtpSecurity.None -> "ohne"
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = smtpUser,
            onValueChange = { smtpUser = it },
            label = { Text("Benutzer") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = smtpPassword,
            onValueChange = { smtpPassword = it },
            label = { Text("Passwort") },
            placeholder = { Text(if (smtpConfigured) "gespeichert – leer lassen" else "") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = smtpFromName,
            onValueChange = { smtpFromName = it },
            label = { Text("Absender-Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = smtpFromEmail,
            onValueChange = { smtpFromEmail = it },
            label = { Text("Absender-Adresse") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    onSmtp(
                        smtpHost,
                        smtpPort.toIntOrNull() ?: 587,
                        smtpSecurity,
                        smtpUser,
                        smtpPassword,
                        smtpFromName,
                        smtpFromEmail,
                    )
                    smtpPassword = ""
                },
                modifier = Modifier.weight(1f),
            ) { Text("SMTP speichern") }
            OutlinedButton(onClick = onTestSmtp, modifier = Modifier.weight(1f)) {
                Text("Testmail")
            }
        }

        Spacer(Modifier.height(18.dp))
        Section("Sprache und Hinweise")
        Text("Sprache der Jobnet-Daten", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = language == "de", onClick = { onLanguage("de") }, label = { Text("Deutsch") })
            FilterChip(selected = language == "en", onClick = { onLanguage("en") }, label = { Text("English") })
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ton bei Nachrichten", fontWeight = FontWeight.Medium)
                Text(
                    "Gilt für Hinweise der App.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = notificationSound, onCheckedChange = onSound)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Vibration bei Nachrichten", fontWeight = FontWeight.Medium)
                Text(
                    "Gilt für Hinweise der App.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = notificationVibration, onCheckedChange = onVibration)
        }

        Spacer(Modifier.height(18.dp))
        Section("Darstellung")
        Text("Farbschema", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = themeMode == mode,
                    onClick = { onTheme(mode) },
                    label = {
                        Text(
                            when (mode) {
                                ThemeMode.System -> "System"
                                ThemeMode.Light -> "Hell"
                                ThemeMode.Dark -> "Dunkel"
                            },
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Akzent", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Accent.entries.forEach { item ->
                FilterChip(
                    selected = accent == item,
                    onClick = { onAccent(item) },
                    label = { Text(if (item == Accent.Green) "Grün" else "Blau") },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Briefvorlage", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LetterTemplate.entries.forEach { template ->
                FilterChip(
                    selected = letterTemplate == template,
                    onClick = { onTemplate(template) },
                    label = { Text(template.label) },
                )
            }
        }
        Text(
            letterTemplate.hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { onPreviewTemplate(letterTemplate) }) {
            Text("Vorschau")
        }

        Spacer(Modifier.height(18.dp))
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}
