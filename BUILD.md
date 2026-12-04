# OpenJobnet Android — Build

Bindend: [PLAN.md](PLAN.md) und [ARCHITECTURE.md](ARCHITECTURE.md) in diesem Ordner. Kein Website-Frontend. Kein Go-Daemon. APK unter `reference/apk/` nur zum Lesen der API-Annotationen.

## Sperren

- Host nur `api.job-server.net`.
- `applicationId` `de.pierelucas.openjobnet`. `minSdk` 29, `compileSdk` 36, `targetSdk` 35.
- Login-JSON exakt `username`, `password`, `type`=`mobile_android`. `encodeDefaults = true`.
- Refresh ist `PUT refresh_token`. Nicht `/authTokens:generate`.
- WebView nur für die Stellenanzeige. Kein erfundener Apply-Pfad.
- Tokens und SMTP-/LLM-Geheimnisse nur in EncryptedSharedPreferences. `backupRules` schließen den Store aus.
- `files/demo.flag` wirkt nur in Debug-Builds.

## Toolchain

```bash
export JAVA_HOME="$HOME/.local/share/rea/jdk/jdk-21.0.13.1+2"
export ANDROID_HOME="$HOME/.local/share/android-sdk"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Ausgabe: `app/build/outputs/apk/debug/app-debug.apk`.

Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, Compose BOM 2026.06.01, OkHttp 5.1.0, JavaMail `com.sun.mail:android-mail:1.6.7` (`javax.mail`). JDK 21.

## Demo ohne Zugangsdaten

Nur Debug-APK:

```bash
adb shell run-as de.pierelucas.openjobnet touch files/demo.flag
```

Die App startet dann mit drei lokalen Stellen. Jobnet-Aktionen ohne Sitzung bleiben in der App und zeigen einen Hinweis. Flag löschen, um den Login zu erzwingen. Release ignoriert die Datei.

## Akzeptanz

- `./gradlew :app:testDebugUnitTest` grün, ohne Netz. MockWebServer prüft Login-Körper, Refresh, `jobagent/list`, 401, Upload-Feld `upload_doc` und Anhangspfad.
- `rg arbeit-im-muehlenkreis app` leer.
- `rg jobnetzwerk.jobnet app` leer.
- Debug-APK installierbar neben `de.jobnetzwerk.jobnet`.
- WebView nur in `WebContentScreen` (Stellenanzeige), Bearer nur an https-Jobnet-Hosts.

## Plan — Dokumente, Menü, UI-Sätze

Nicht umsetzen, bis ausdrücklich beauftragt. Ist: flache `LocalDocument` ohne Kategorie; Versand hängt nur Anschreiben-PDF plus optional `settings.activeCvId` an (`AppViewModel.doSend`). `CoverDraft.cvDocumentId` wird beim Senden ignoriert. `ResumeScreen` ist der Jobnet-Editor (`GET/PUT user?lang=`), kein Dokument.

### Anlagen

Üblich in DE (BA, Indeed): Anschreiben, Lebenslauf, Zeugnisse (Schul-, Ausbildungs-, Studien-, Arbeits-, Praktikumszeugnis), Zertifikate/Bescheinigungen. Optional: Bewerbungsfoto, Deckblatt, Motivationsschreiben, Arbeitsproben, Referenzen, Anlagenverzeichnis. Anschreiben erzeugt die App, kein Upload.

### Daten

`local/Draft.kt`:

- `enum class DocCategory { JobnetCv, OwnCv, Other }`
- `enum class DocKind { Zeugnis, Zertifikat, Foto, Arbeitsprobe, Sonstiges }` — nur `Other`
- `LocalDocument.category`, `kind`, `includeByDefault`
- `CoverDraft.attachmentIds: List<String>` statt `cvDocumentId`
- `SettingsStore.defaultAttachmentIds` ersetzt `attachCv` + `activeCvId`

Migration beim Laden: fehlende `category` → `OwnCv`, wenn der Name `lebenslauf`/`cv` enthält oder `activeCvId` trifft, sonst `Other`/`Sonstiges`. `cvDocumentId` → `attachmentIds`. Dateien bleiben `filesDir/documents/<id>-<name>`, Meta `documents.json`, Max 15 MB.

`JobnetCv` ist kein Upload. Eine synthetische Zeile, id fest `jobnet-cv`. Auswahl erzeugt beim Senden `Lebenslauf.pdf` aus den geladenen Editorfeldern (`ExportService`). Nicht automatisch `user/upload`.

### Dokumente

`ui/DocumentsScreen.kt`, Oberpunkt Dokumente, drei Gruppen:

1. Jobnet-Lebenslauf — öffnet `ResumeScreen` (laden/speichern bleibt). Schalter „standardmäßig anhängen“.
2. Eigene Lebensläufe — Import, eine Datei als Standard-CV.
3. Andere Dokumente — Import mit `DocKind`.

`includeByDefault` ist die Auswahl für 1-Klick und „auf alles bewerben“.

### Versand

`doSend` und `applyToAll`: Anhänge = Anschreiben-PDF, dann gewählte Lebensläufe, dann andere, Reihenfolge der Auswahl. 1-Klick/`applyToAll` nehmen `defaultAttachmentIds`. `DraftEditorScreen` (`ComposeScreen.kt`): Mehrfachauswahl, speichert `attachmentIds` nur an diesem Entwurf; Senden nutzt die, nicht die Standardliste. Leere Auswahl ist erlaubt (nur Anschreiben-PDF).

### Menü

Ein Punkt Bewerbungen. `ApplicationsScreen`: Chip Bewerbungen | Anschreiben (`DraftKind`). `Route.Letters` nicht mehr in Navigation oder Mehr. Bottom-Nav unverändert: Jobs, Bewerbungen, Notizen, Nachrichten, Mehr.

### Zurück

`AppViewModel.navigate`: Stack nur für die fünf Tabs leeren. Alles andere `push`, auch Dokumente, Konto, Einstellungen, Profil, Datenschutz, Impressum. `AppRoot`: Pfeil wenn `backStack` nicht leer. `back()` poppt zum Aufrufer, nicht hart nach Jobs.

### Sätze raus

Produkttexte streichen, keine Ersatzfloskel:

- `LoginScreen.kt`: „Jobnet-API. Kein Webportal.“, „Zugang wie in der Jobnet-App…“
- `AccountScreen.kt`: „Kein Daemon, keine Portale.“
- `MoreScreen.kt`: „Keine Portale, kein Browser-Zwang, kein Daemon.“
- `SettingsScreen.kt`: Daemon/Portale/Browser-Satz
- `AppRoot.kt`: Demo-Zeile auf „Demo“ kürzen

### Akzeptanz

- Drei Kategorien, Import landet in der gewählten, >15 MB abgewiesen.
- Jobnet-Editor lädt und speichert weiter über `user?lang=`.
- 1-Klick und Alle hängen die Standardauswahl an. Entwurf überschreibt nur sich.
- SMTP-Reihenfolge: Anschreiben, Lebenslauf, andere.
- Ein Menüpunkt Bewerbungen mit Umschalter Anschreiben.
- Jeder Nicht-Tab hat Zurück zum Aufrufer.
- `rg -n "Daemon|Webportal|kein Browser" app/src` leer.
- `./gradlew :app:testDebugUnitTest :app:assembleDebug` grün. Serialization-Test deckt Migration ab.
- Liste und Detail zeigen „Beworben“ nur bei gesendetem Antrag derselben `job.id`.
- „Auf alle bewerben“ lässt diese Stellen aus und zählt sie als übersprungen.
- Fünf Templates, Auswahl bleibt nach Neustart, Vorschau zeigt das gewählte Layout.

### Beworben

`beworben` = `CoverDraft` mit `kind=Application` und `status=Sent` für dieselbe `job.id`. Offener Entwurf zählt nicht.

- `JobCard` und `JobDetailScreen`: Chip „Beworben“, wenn die Id in der Menge liegt. Menge aus `state.drafts` in `AppRoot` übergeben.
- `applyToAll`: diese Ids ausnehmen und als übersprungen zählen. Bestehende offene Entwürfe derselben Stelle weiter nicht doppelt anlegen.

### Anschreiben-Templates

DIN 5008:2020 ist Empfehlung, nicht Pflicht. Form A: Kopf 27 mm, Anschrift höher. Form B: Kopf 45 mm, Anschrift für Fensterumschlag, üblich für Bewerbungen. Ränder links 25 mm, rechts 20 mm, unten ca. 20 mm. Schrift 11–12 pt, einzeilig. Betreff fett, ohne das Wort „Betreff“. Datum rechts, Form `09.10.2026`. Anrede mit Komma, Gruß ohne Komma, darunter Anlagen. Modern heißt gleicher Kopf wie der Lebenslauf, nicht ein anderes Raster: Name zentriert oder Kontaktleiste, Lesereihenfolge bleibt DIN.

Ist-Enum `DinLayout` stimmt nicht mit der Norm überein (`Standard` ist 45 mm, `FormB` ist 30 mm). Ersetzen durch `LetterTemplate` in `session/SettingsStore.kt`, Migration: `Standard`→`DinB`, `FormB`→`DinA`, `Compact`→`Compact`.

Fünf Vorlagen in `letter/DinLetter.kt`, A4 595×842 pt, `MM = 72/25.4`:

| Id | Kopf | Abweichung |
|---|---|---|
| `DinB` | 45 mm, Absender links | Norm-Standard, Voreinstellung |
| `DinA` | 27 mm, Absender links | mehr Text auf einer Seite |
| `ModernCenter` | Name zentriert, Kontaktzeile, Linie | danach Anschrift links, Datum rechts |
| `ModernBar` | oben Leiste: Name, Telefon, E-Mail, Akzentlinie | Körper wie `DinB` |
| `Compact` | Ränder 20/18/16 mm | kein DIN-Fenster, nur wenn der Text sonst umbricht |

Alle: Betreff fett, Datum rechts, Gruß, drei Zeilen Unterschrift, Zeile „Anlagen“. Keine zweite Schriftfamilie.

Einstellungen: Chips plus „Vorschau“. Vorschau rendert Musterprofil und Musterstelle nach `cacheDir/template-preview.pdf` und öffnet die vorhandene `PreviewScreen`. Auswahl gilt für Export, Versand und neue PDFs. Persistenz in `SettingsStore`.
