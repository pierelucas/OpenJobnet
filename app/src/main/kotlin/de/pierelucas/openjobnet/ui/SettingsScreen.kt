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
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.letter.LlmProviders
import de.pierelucas.openjobnet.local.SendLimits
import de.pierelucas.openjobnet.session.Accent
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.LetterAccent
import de.pierelucas.openjobnet.session.LetterFont
import de.pierelucas.openjobnet.session.LetterTemplate
import de.pierelucas.openjobnet.session.SmtpSecurity
import de.pierelucas.openjobnet.session.ThemeMode
import de.pierelucas.openjobnet.session.WritingStyle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    vm: de.pierelucas.openjobnet.AppViewModel,
    themeMode: ThemeMode,
    accent: Accent,
    letterTemplate: LetterTemplate,
    letterAccent: LetterAccent,
    letterFont: LetterFont,
    settingsPage: String?,
    defaultStyle: WritingStyle?,
    profile: ApplicantProfile,
    llmConfigured: Boolean,
    llmEnabled: Boolean,
    llmKeySaved: Boolean,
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
    initialSendGapSeconds: Int,
    initialSendMaxPerRun: Int,
    initialSmtpHost: String,
    initialSmtpPort: Int,
    initialSmtpSecurity: SmtpSecurity,
    initialSmtpUser: String,
    initialSmtpFromName: String,
    initialSmtpFromEmail: String,
    onTheme: (ThemeMode) -> Unit,
    onAccent: (Accent) -> Unit,
    onTemplate: (LetterTemplate) -> Unit,
    onPreviewTemplate: () -> Unit,
    onLetterAccent: (LetterAccent) -> Unit,
    onLetterFont: (LetterFont) -> Unit,
    onSettingsPage: (String?) -> Unit,
    onDefaultStyle: (WritingStyle?) -> Unit,
    onProfile: (String, String, String, String, String, String, String, String, String) -> Unit,
    onLlmEnabled: (Boolean) -> Unit,
    onLlm: (String, String, String) -> Unit,
    onLlmProvider: (String) -> Unit,
    onFetchModels: (quiet: Boolean) -> Unit,
    onLanguage: (String) -> Unit,
    onSound: (Boolean) -> Unit,
    onVibration: (Boolean) -> Unit,
    onSendLimits: (String, String) -> Unit,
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
    var availability by remember(profile) { mutableStateOf(profile.availability) }
    var salary by remember(profile) { mutableStateOf(profile.salary) }

    val llmStatus = when {
        !llmEnabled -> "Deaktiviert. Anschreiben verwenden die lokale Vorlage."
        llmConfigured -> "Aktiv und konfiguriert."
        else -> "Für KI-Anschreiben zuerst den Anbieter konfigurieren."
    }
    var llmUrl by remember(initialLlmBaseUrl) { mutableStateOf(initialLlmBaseUrl) }
    var llmModel by remember(initialLlmModel) { mutableStateOf(initialLlmModel) }
    val editedBaseUrl = llmUrl.trim().trimEnd('/')
    var llmKey by remember(editedBaseUrl) { mutableStateOf("") }
    var provider by remember(initialLlmProvider) { mutableStateOf(initialLlmProvider) }
    var modelMenu by remember { mutableStateOf(false) }

    LaunchedEffect(llmEnabled, initialLlmBaseUrl, llmModels.size) {
        if (llmEnabled && llmModels.isEmpty() && initialLlmBaseUrl.isNotBlank()) onFetchModels(true)
    }

    var sendGap by remember(initialSendGapSeconds) { mutableStateOf(initialSendGapSeconds.toString()) }
    var sendMax by remember(initialSendMaxPerRun) { mutableStateOf(initialSendMaxPerRun.toString()) }
    val sendLimitsProblem = SendLimits.validate(sendGap, sendMax)

    var smtpHost by remember(initialSmtpHost) { mutableStateOf(initialSmtpHost) }
    var smtpPort by remember(initialSmtpPort) { mutableStateOf(initialSmtpPort.toString()) }
    var smtpUser by remember(initialSmtpUser) { mutableStateOf(initialSmtpUser) }
    var smtpPassword by remember { mutableStateOf("") }
    var smtpFromName by remember(initialSmtpFromName) { mutableStateOf(initialSmtpFromName) }
    var smtpFromEmail by remember(initialSmtpFromEmail) { mutableStateOf(initialSmtpFromEmail) }
    var smtpSecurity by remember(initialSmtpSecurity) { mutableStateOf(initialSmtpSecurity) }

    Column(Modifier.fillMaxSize()) {
        if (smtpSecurity == SmtpSecurity.None) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    "SMTP ist ohne Verschlüsselung aktiv. Passwort, Mail und Anhänge gehen im Klartext über das Netz. Die Warnung bleibt sichtbar, solange diese Option gewählt ist.",
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
        when (settingsPage) {
            null -> {
                SettingsOverview(
                    summaries = listOf(
                        SettingsPages.PROFILE to (if (profile.name.isBlank()) "Name und Adresse fehlen noch" else profile.name),
                        SettingsPages.LETTER to ((defaultStyle?.label ?: "Automatisch") + " · " + letterTemplate.label),
                        SettingsPages.LLM to llmStatus,
                        SettingsPages.SEND to (if (smtpConfigured) "SMTP konfiguriert" else "E-Mail und Brief einrichten"),
                        SettingsPages.APP to "",
                    ),
                    onOpen = onSettingsPage,
                )
            }
            SettingsPages.PROFILE -> {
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
        OutlinedTextField(
            value = availability,
            onValueChange = { availability = it },
            label = { Text("Frühester Eintritt (optional)") },
            placeholder = { Text("ab sofort, 01.03.2027, 3 Monate Kündigungsfrist") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = salary,
            onValueChange = { salary = it },
            label = { Text("Gehaltsvorstellung (optional)") },
            placeholder = { Text("z. B. 3.200 € brutto im Monat") },
            supportingText = { Text("Steht nur im Anschreiben, wenn die Anzeige danach fragt.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onProfile(name, street, zip, city, phone, email, profileText, availability, salary) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Profil speichern") }

            }
            SettingsPages.LETTER -> {
        Section("Textvariante")
        StyleDropdown(selected = defaultStyle, allowAuto = true, onSelect = onDefaultStyle)
        Text(
            defaultStyle?.hint
                ?: "Wählt je Stelle: Ausbildung, Aushilfe/Minijob oder Quereinstieg am Titel erkannt, sonst Standard",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(18.dp))
        Section("PDF-Layout")
        LetterLayoutPicker(selected = letterTemplate, accent = letterAccent, onSelect = onTemplate)
        Spacer(Modifier.height(6.dp))
        Text(
            letterTemplate.hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        Text("Farbe", style = MaterialTheme.typography.labelMedium)
        if (letterTemplate == LetterTemplate.DinA || letterTemplate == LetterTemplate.DinB) {
            Text(
                "Die DIN-Formen bleiben schwarz. Die Farbe gilt für Modern, Klassisch, Minimal, Seitenleiste.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            AccentDots(selected = letterAccent, onSelect = onLetterAccent)
        }
        Spacer(Modifier.height(10.dp))
        Text("Schrift", style = MaterialTheme.typography.labelMedium)
        FontChips(selected = letterFont, onSelect = onLetterFont)
        Text(
            "Android-Systemschriften (Roboto, Noto Serif). Automatisch: Klassisch mit Serif, sonst serifenlos.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = onPreviewTemplate, modifier = Modifier.fillMaxWidth()) { Text("Vorschau") }
        Text(
            "Zeigt Layout, Farbe, Schrift und Textvariante mit Beispieldaten. Unterschrift und Foto aus den Dokumenten erscheinen, falls vorhanden.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
            }
            SettingsPages.LLM -> {
        Section("KI zum Schreiben (LLM)")
        Row(
            modifier = Modifier.fillMaxWidth()
                .toggleable(value = llmEnabled, role = Role.Switch, onValueChange = onLlmEnabled)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("KI für Anschreiben verwenden", modifier = Modifier.weight(1f))
            Switch(checked = llmEnabled, onCheckedChange = null)
        }
        Text(
            llmStatus,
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
            isError = LlmProviders.validateBaseUrl(llmUrl) != null,
            supportingText = {
                Text(LlmProviders.validateBaseUrl(llmUrl) ?: "Nur https:// ist erlaubt")
            },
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
            placeholder = {
                Text(if (llmKeySaved && editedBaseUrl == initialLlmBaseUrl) "gespeichert – leer lassen" else "sk-…")
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            // Password type: keyboards must not learn or suggest the key.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onLlm(llmUrl, llmModel, llmKey); llmKey = "" },
                modifier = Modifier.weight(1f),
            ) { Text("LLM speichern") }
            OutlinedButton(
                onClick = {
                    onLlm(llmUrl, llmModel, llmKey)
                    llmKey = ""
                    onFetchModels(false)
                },
                enabled = llmEnabled && !llmModelsLoading && editedBaseUrl.isNotBlank() &&
                    LlmProviders.validateBaseUrl(llmUrl) == null,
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

            }
            SettingsPages.SEND -> {
        ContactPrivacyCard(vm.contactPrivacy, vm::updateContactPrivacy, mail = true)
        PostalSettings(vm)
        Section("E-Mail · SMTP")
        Text(
            (if (smtpConfigured) "Konfiguriert. Versand läuft direkt vom Gerät. "
            else "Für E-Mail nötig. Zugangsdaten liegen im Android-Keystore. ") +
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
        if (smtpSecurity == SmtpSecurity.None) {
            Text(
                "Ohne Verschlüsselung gehen Passwort, Mail und Anhänge im Klartext über das Netz.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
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
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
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
                        smtpPort.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 587,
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
        Section("Sammelversand")
        Text(
            "Gilt nur, wenn in der Entwurfsliste mehrere Bewerbungen auf einmal gesendet werden. " +
                "Ein einzelner Versand wartet nie. Die App muss während des Sammelversands geöffnet bleiben.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = sendGap,
            onValueChange = { sendGap = it.filter(Char::isDigit).take(3) },
            label = { Text("Abstand zwischen zwei Mails (Sekunden)") },
            supportingText = { Text("${SendLimits.MIN_GAP_SECONDS} bis ${SendLimits.MAX_GAP_SECONDS}, Standard ${SendLimits.DEFAULT_GAP_SECONDS}. 0 = ohne Wartezeit") },
            isError = sendGap.trim().toIntOrNull()?.let { it !in SendLimits.MIN_GAP_SECONDS..SendLimits.MAX_GAP_SECONDS } != false,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = sendMax,
            onValueChange = { sendMax = it.filter(Char::isDigit).take(3) },
            label = { Text("Höchstzahl Bewerbungen pro Durchgang") },
            supportingText = { Text("${SendLimits.MIN_MAX_PER_RUN} bis ${SendLimits.MAX_MAX_PER_RUN}, Standard ${SendLimits.DEFAULT_MAX_PER_RUN}. Der Rest bleibt Entwurf") },
            isError = sendMax.trim().toIntOrNull()?.let { it !in SendLimits.MIN_MAX_PER_RUN..SendLimits.MAX_MAX_PER_RUN } != false,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        if (sendLimitsProblem != null) {
            Spacer(Modifier.height(4.dp))
            Text(sendLimitsProblem, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onSendLimits(sendGap, sendMax) },
                enabled = sendLimitsProblem == null,
                modifier = Modifier.weight(1f),
            ) { Text("Speichern") }
            OutlinedButton(
                onClick = {
                    sendGap = SendLimits.DEFAULT_GAP_SECONDS.toString()
                    sendMax = SendLimits.DEFAULT_MAX_PER_RUN.toString()
                    onSendLimits(sendGap, sendMax)
                },
                modifier = Modifier.weight(1f),
            ) { Text("Standard") }
        }

            }
            else -> {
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
            }
        }

        Spacer(Modifier.height(18.dp))
        Spacer(Modifier.height(24.dp))
        }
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

/** Keys of the settings sub pages. The open page lives in the view model so the top bar can go back one level. */
object SettingsPages {
    const val PROFILE = "profile"
    const val LETTER = "letter"
    const val LLM = "llm"
    const val SEND = "send"
    const val APP = "app"

    fun title(key: String?): String = when (key) {
        PROFILE -> "Profil"
        LETTER -> "Anschreiben"
        LLM -> "KI zum Schreiben"
        SEND -> "Versand"
        APP -> "App"
        else -> "Einstellungen"
    }

    fun subtitle(key: String): String = when (key) {
        PROFILE -> "Absender und Angaben für den Brief"
        LETTER -> "Textvariante, PDF-Layout, Farbe, Schrift"
        LLM -> "Anbieter, Modell, API-Key"
        SEND -> "Kontaktdaten, E-Mail, Brief und Sammelversand"
        APP -> "Sprache, Hinweise, Darstellung"
        else -> ""
    }
}

@Composable
private fun SettingsOverview(summaries: List<Pair<String, String>>, onOpen: (String?) -> Unit) {
    summaries.forEach { (key, summary) ->
        Card(
            onClick = { onOpen(key) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(SettingsPages.title(key), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        SettingsPages.subtitle(key),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (summary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(summary, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    }
                }
                Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
