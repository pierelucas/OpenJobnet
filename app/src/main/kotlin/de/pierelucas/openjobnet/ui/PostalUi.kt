package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.pierelucas.openjobnet.AppViewModel
import de.pierelucas.openjobnet.Route
import de.pierelucas.openjobnet.postal.*
import de.pierelucas.openjobnet.session.ApplicantProfile

@Composable
private fun Toggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, change)
    }
}

@Composable
private fun Options(value: PrintOptions, change: (PrintOptions) -> Unit) {
    Toggle("Farbdruck", value.color) { change(value.copy(color = it)) }
    Toggle("Beidseitig drucken", value.duplex) { change(value.copy(duplex = it)) }
    Toggle("C4-Umschlag erzwingen", value.c4) { change(value.copy(c4 = it)) }
}

@Composable
fun PostalSettings(vm: AppViewModel) {
    val access = vm.postalAccess
    var expanded by remember { mutableStateOf(false) }
    var user by remember { mutableStateOf(access.user) }
    var key by remember { mutableStateOf("") }
    var test by remember { mutableStateOf(access.test) }
    var options by remember { mutableStateOf(vm.printDefaults) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Briefversand · LetterXpress", style = MaterialTheme.typography.titleMedium)
            Text(if (!access.configured) "Noch nicht eingerichtet" else if (access.test) "Testmodus" else "Live · kostenpflichtig")
            TextButton({ expanded = !expanded }) { Text(if (expanded) "Schließen" else "Briefversand einrichten") }
            if (expanded) {
                Text("Den API-Schlüssel findest du bei LetterXpress unter Funktionen → Zugangsdaten → LXP API.")
                OutlinedTextField(user, { user = it }, label = { Text("Benutzername") }, singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text(if (access.configured) "Neuer API-Schlüssel" else "API-Schlüssel") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                Toggle("Testmodus", test) { test = it }
                Text(if (test) "Testaufträge landen im Warenkorb." else "Live-Aufträge werden kostenpflichtig gedruckt und verschickt.",
                    color = if (test) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Text("Vorgaben für neue Briefe", style = MaterialTheme.typography.titleSmall)
                Options(options) { options = it }
                Button({ vm.savePostal(user, key, test, options); key = "" }, enabled = !vm.postalBusy &&
                    user.isNotBlank() && (key.isNotBlank() || access.configured && user.trim() == access.user)) { Text("Briefversand speichern") }
                OutlinedButton(vm::checkBalance, enabled = !vm.postalBusy && access.configured && key.isBlank() &&
                    user == access.user && test == access.test) { Text("Verbindung und Guthaben prüfen") }
                TextButton({ uri.openUri("https://www.letterxpress.de/") }) { Text("Konto und Guthaben ↗") }
                if (access.configured) TextButton({ vm.savePostal("", "", true, options); user = ""; key = ""; test = true },
                    enabled = !vm.postalBusy) { Text("Zugang entfernen") }
                PostalFeedback(vm)
            }
        }
    }
}

@Composable
fun PostalFeedback(vm: AppViewModel) {
    if (vm.postalBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    else vm.postalMessage?.let { Text(it, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Delivery(vm: AppViewModel, postal: Postal, profile: ApplicantProfile, readOnly: Boolean, company: String, description: String) {
    var address by remember { mutableStateOf<Address?>(null) }
    var cancel by remember { mutableStateOf(false) }
    val auth = vm.postalAccess
    if (!readOnly) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            listOf("E-Mail", "Brief").forEachIndexed { index, name ->
                SegmentedButton(selected = postal.enabled == (index == 1), enabled = !vm.postalBusy,
                    onClick = { vm.editPostal(postal.copy(enabled = index == 1)) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(name) }
            }
        }
    }
    if (!postal.enabled) return
    fun settings(page: String) {
        vm.saveEditor()
        vm.navigate(Route.Settings)
        vm.openSettingsPage(page)
    }
    val order = postal.order
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Brief · Deutschland", style = MaterialTheme.typography.titleMedium)
            if (order != null) {
                Text(postal.summary, color = MaterialTheme.colorScheme.primary)
                Text("LetterXpress · " + (order.id?.let { "#$it" } ?: order.reference))
                if (order.test && order.id != null && postal.locked) {
                    TextButton(vm::copyTestDraft, enabled = !vm.postalBusy) { Text("Als neuen Entwurf übernehmen") }
                }
                if (postal.locked) {
                    Row {
                        TextButton({ vm.updateOrder(false) }, enabled = !vm.postalBusy) { Text("Aktualisieren") }
                        if (order.cancellable(System.currentTimeMillis())) TextButton({ cancel = true }, enabled = !vm.postalBusy) { Text("Stornieren") }
                    }
                }
            }
            if (!readOnly) {
                Text(when {
                    !auth.configured -> "Druckvorschau ohne Konto möglich"
                    auth.test -> "Testmodus · nur in den Warenkorb"
                    else -> "Live · kostenpflichtiger Versand"
                }, color = MaterialTheme.colorScheme.primary)
                if (!auth.configured) TextButton({ settings(SettingsPages.SEND) }) { Text("Briefversand einrichten") }
            }
            HorizontalDivider()
            Text("Empfänger", style = MaterialTheme.typography.labelLarge)
            Text(postal.address.lines.joinToString("\n").ifBlank { company })
            if (!readOnly) TextButton({ address = postal.address.let { if (it.company.isBlank()) it.copy(company = company) else it } }) {
                Text(if (postal.address.confirmed) "Adresse bestätigt · Ändern" else "Adresse ergänzen und prüfen")
            }
            if (!readOnly) {
                Text("Absender · " + if (profile.hasAddress) listOf(profile.name, profile.street, profile.addressLine).joinToString(", ") else "unvollständig")
                TextButton({ settings(SettingsPages.PROFILE) }) { Text("Profil bearbeiten") }
            }
            PostalFeedback(vm)
        }
    }
    address?.let { a ->
        ModalBottomSheet(onDismissRequest = { address = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Bewerbungsanschrift", style = MaterialTheme.typography.titleLarge)
                Text("Bitte mit der Stellenanzeige abgleichen. Der Arbeitsort kann abweichen.")
                @Composable fun field(label: String, value: String, change: (String) -> Address) {
                    OutlinedTextField(value, { address = change(it).copy(confirmed = false) }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text(label) })
                }
                remember(description, company) { suggestedAddress(description, company) }?.let { suggestion ->
                    TextButton({ address = suggestion }) { Text("Aus Stellenanzeige übernehmen") }
                }
                field("Firma", a.company) { a.copy(company = it) }
                field("Abteilung / Kontakt (optional)", a.department) { a.copy(department = it) }
                field("Straße und Hausnummer", a.street) { a.copy(street = it) }
                field("PLZ", a.zip) { a.copy(zip = it) }
                field("Ort", a.city) { a.copy(city = it) }
                Button({
                    vm.editPostal(postal.copy(address = a.copy(confirmed = true)))
                    address = null
                }, Modifier.fillMaxWidth(), enabled = a.valid) { Text("Adresse bestätigen") }
            }
        }
    }
    if (cancel) AlertDialog(onDismissRequest = { cancel = false }, title = { Text("Auftrag stornieren?") },
        confirmButton = { TextButton({ cancel = false; vm.updateOrder(true) }) { Text("Stornieren") } },
        dismissButton = { TextButton({ cancel = false }) { Text("Zurück") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintControls(vm: AppViewModel, postal: Postal, enabled: Boolean, save: () -> Unit) {
    var options by remember { mutableStateOf<PrintOptions?>(null) }
    OutlinedCard(onClick = { options = postal.options }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Druck & Versand ändern", style = MaterialTheme.typography.titleMedium)
            Text(postal.options.label)
            Text("DIN 5008 B · Normalbrief · Preis vor Freigabe", style = MaterialTheme.typography.bodySmall)
        }
    }
    options?.let { current ->
        ModalBottomSheet(onDismissRequest = { options = null }) {
            Column(Modifier.padding(16.dp)) {
                Text("Druck & Versand", style = MaterialTheme.typography.titleLarge)
                Options(current) { options = it }
                Button({ vm.editPostal(postal.copy(options = current)); options = null }) { Text("Übernehmen") }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton({ vm.preparePostal(false) }, enabled = enabled) { Text("Druckvorschau") }
        TextButton(save, enabled = enabled) { Text("Speichern") }
    }
    Button({ vm.preparePostal(true) }, Modifier.fillMaxWidth(), enabled = enabled) { Text("Brief prüfen") }
    PostalFeedback(vm)
}

@Composable
fun PostalReview(vm: AppViewModel, r: AppViewModel.Review) {
    Dialog(onDismissRequest = { if (!vm.postalBusy) vm.dismissReview() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Brief prüfen", style = MaterialTheme.typography.headlineSmall)
                    TextButton(vm::dismissReview, enabled = !vm.postalBusy) { Text("Zurück") }
                }
                val postal = r.editor.postal
                Text(postal.address.lines.joinToString(", "))
                Text("${r.print.pages} S. · " + postal.options.label, style = MaterialTheme.typography.bodySmall)
                var index by remember(r) { mutableIntStateOf(0) }
                var ready by remember(r, index) { mutableStateOf(false) }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    PrintPage(r.print, index) { ready = it }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    TextButton({ index-- }, enabled = index > 0) { Text("Vorherige") }
                    Text("${index + 1} / ${r.print.pages}")
                    TextButton({ index++ }, enabled = index + 1 < r.print.pages) { Text("Nächste") }
                }
                if (r.price != null && r.balance != null) {
                    Text("LetterXpress · Guthaben ${euro(r.balance)} · Preis ${euro(r.price)}")
                    Text(if (r.auth.test) "Testmodus · Unterlagen in den Warenkorb hochladen. Kein Postversand."
                        else "Alle Unterlagen werden an LetterXpress zum Druck und Postversand übertragen.")
                    if (!r.auth.test && r.balance < r.price) Text("Guthaben reicht nicht aus.")
                    Button(vm::submitPostal, Modifier.fillMaxWidth(), enabled = ready && !vm.postalBusy && (r.auth.test || r.balance >= r.price)) {
                        Text(if (r.auth.test) "Testauftrag übertragen" else "Kostenpflichtig senden · ${euro(r.price)}")
                    }
                } else Text("Druckvorschau · kein Versand")
                PostalFeedback(vm)
            }
        }
    }
}

@Composable
private fun PrintPage(print: PrintFile, index: Int, ready: (Boolean) -> Unit) {
    var page by remember(print, index) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var error by remember(print, index) { mutableStateOf(false) }
    LaunchedEffect(print, index) {
        ready(false)
        try {
            page = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val fd = android.os.ParcelFileDescriptor.open(print.file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                fd.use {
                    android.graphics.pdf.PdfRenderer(fd).use { renderer ->
                        renderer.openPage(index).use { source ->
                            val bitmap = android.graphics.Bitmap.createBitmap(1190, 1684, android.graphics.Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            source.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmap
                        }
                    }
                }
            }
            ready(true)
        } catch (_: java.io.IOException) { error = true }
          catch (_: IllegalArgumentException) { error = true }
    }
    when {
        error -> Text("Seite kann nicht angezeigt werden. Bitte Anlagen prüfen.")
        page == null -> CircularProgressIndicator()
        else -> androidx.compose.foundation.Image(page!!.asImageBitmap(), "Seite ${index + 1}", Modifier.fillMaxSize())
    }
}
