# OpenJobnet Android — Architektur

Stand: 2026-12-06. Gilt für dieses Repo. Es enthält nur die Android-App.

Jobnet-Daten nur über `https://api.job-server.net/v1/`. Chat über `wss://chat.job-server.net/ws/jwt/`. Kein Host `arbeit-im-muehlenkreis.de`, WebView nur für die Stellenanzeige, kein Daemon, keine Portale, kein Hintergrund-Lauf. Bewerbungstext, PDF und Versand entstehen lokal (Vorlage oder LLM, SMTP oder LetterXpress, App-Speicher).

Fremde APK: `reference/apk/de.jobnetzwerk.jobnet-4.666.apk`. Nur Vertrag, nicht einbetten, nicht als `applicationId` nutzen.

## 1. Entscheidungen

| Thema | Entscheidung |
|---|---|
| Sprache | Kotlin. Ein Modul `:app`. |
| SDK | `minSdk` 29, `compileSdk` 36, `targetSdk` 36. Version `0.5.0`. |
| ID | `de.pierelucas.openjobnet`. Nicht `de.jobnetzwerk.jobnet`. |
| HTTP | OkHttp + kotlinx.serialization. Jobnet-Timeout 30 s. Nur HTTPS (`cleartextTrafficPermitted=false`). |
| UI | Eine Activity, Jetpack Compose, Material 3. WebView nur für die Stellenanzeige; Bearer nur an https-Jobnet-Hosts (`isJobnetUrl`). |
| Theme | System/Hell/Dunkel, Akzent Grün oder Blau, persistiert. |
| Sitzung | Access-Token, Refresh-Token, `expires_at` in EncryptedSharedPreferences. Nie Log, nie Backup. |
| Login | `POST login`, JSON `username`, `password`, `type`=`mobile_android`. |
| Refresh | `PUT refresh_token` (POST beantwortet der Server mit 405), Körper `token`, `type` leer. 401: ein Refresh, ein Retry, danach Logout. Refresh-Antwort 4xx (außer 408/429) beendet die Sitzung. |
| Bewerben | Kein Apply-POST. E-Mail über SMTP oder einzelner Inlandsbrief über LetterXpress v3. Der SMTP-Sammelversand überspringt Briefentwürfe. |
| Texte | Sechs Varianten plus Automatisch (nach Stellentitel). OpenAI-kompatibles `POST {base}/chat/completions`, Basis-URL nur `https://`. Ohne Key oder bei Fehler: lokale Vorlage. |
| PDF | `android.graphics.pdf.PdfDocument`, A4. DIN 5008 Form A und Form B plus fünf Designs (Modern, Klassisch, Minimal, Seitenleiste, Kompakt). Optional Akzentfarbe und Schrift; DIN bleibt schwarz. Unterschrift und Foto aus lokalen Dokumenten, falls vorhanden. |
| Persistenz | `filesDir/drafts.json`, `filesDir/documents.json`, Dateien unter `filesDir/documents/`. Atomar über Temp-Datei. Kein Room. |
| Geheimnisse | `SecretStore`: SMTP-Passwort, LetterXpress-Zugang und LLM-Key, getrennt von den Einstellungen. Von Sicherung und Gerätewechsel ausgeschlossen. |
| Versandlimit | Sammelversand mit Abstand (Standard 30 s) und Obergrenze (Standard 20 je Lauf). Einzelsendungen ohne diese Grenze. |

## 2. Jobnet

Basis `https://api.job-server.net/v1/`. Bearer ab dem ersten authentifizierten Aufruf.

| Bereich | Pfad |
|---|---|
| Login | `POST login` |
| Refresh | `PUT refresh_token` |
| Passwort | `POST user/password_recovery` |
| Jobs | `GET jobagent/list`, `POST jobagent/seen/{id}` |
| Notizen | `notepad/list`, `notepad/{id}`, `notepad/{id}/documentation`, `notepad/archive/{id}`, `POST notepad`, `DELETE notepad/{id}` |
| Nachrichten | `message/list`, `message/{id}`, `message/send`, `message/{id}/attachment`, `POST message/draft`, `PUT message/draft/{id}` |
| Konto | `GET user/info`, `GET user/counts`, `GET`/`PUT user`, `POST user/change_password`, `DELETE user` |
| Upload | `POST user/upload` (Feld `upload_doc`), `POST user/photo` |
| Fragebogen | `GET questionnaire`, `POST questionnaire/answer` |
| Texte | `GET user/privacy_policy` |
| Chat | `wss://chat.job-server.net/ws/jwt/` |

`jobLink` und `originalUrl` sind Text. Nicht laden. Es gibt keinen Job-Detail- und keinen Apply-Endpunkt. Die Stellenbeschreibung steht im Listenobjekt (`raw`).

Empfänger nur aus `raw`, per `EmailFinder`. No-Reply, Datenschutz, eigene Jobnet-Domains und Dateiendungen werden verworfen. Immer manuell überschreibbar. Die Sammelerstellung vergleicht Quelle, Stellen-ID und Versandweg. E-Mail verlangt eine Zieladresse, Brief erlaubt fehlende Adressen. Bereits versandte Bewerbungen und ungeklärte produktive Briefaufträge sperren beide Wege bei der Sammelerstellung.

Vor „Entwürfe für alle Stellen erstellen“ werden restliche Listenseiten nachgeladen (`GET`, Pause 500 ms, höchstens 50 Extra-Seiten bzw. 1000 Stellen).

## 3. Aufbau

```
api/            JobnetClient, DTOs
session/        TokenStore, SettingsStore, SecretStore
local/          Draft, DraftStore, DocumentStore, ExportService, BatchPlanner
letter/         DinLetter, LetterGeometry, LetterLines, LetterTemplates,
                LetterGenerator, EmailFinder, LlmCatalog, ResumePdf
mail/           SmtpSender (JavaMail, javax.mail)
chat/           ChatSocket, ChatFrames
ui/             Screens, Theme
AppViewModel    State, Navigation, Versand, Batch
```

Ein Prozess. Kein WorkManager. Demo-Daten nur im Debug-Build, wenn `files/demo.flag` existiert. Release ignoriert die Datei.

## 4. Oberflächen

Bottom-Navigation: Jobs, Bewerbungen, Notizen, Nachrichten, Mehr. Unter Mehr liegen unter anderem Dokumente, Konto, Berater-Chat, Fragebogen und der Jobnet-Lebenslauf. Einstellungen über die Top-Bar, in fünf Unterseiten: Profil, Anschreiben, KI zum Schreiben, Versand, App. Detail, Editor und PDF-Vorschau im Vollbild, System-Zurück über den Back-Stack.

Offene Entwürfe sind editierbar und werden nach kurzer Pause gespeichert. Gesendete Einträge sind nur lesbar und löschbar. Export einzeln als PDF, mehrere oder alle als ZIP mit `index.csv`.

## 5. Akzeptanz

- Installierbar neben der Jobnet-APK.
- Kein String `arbeit-im-muehlenkreis` im Modul.
- Ohne Login kein API-Call außer `POST login`, `PUT refresh_token` und `POST user/password_recovery`.
- 401 führt zu einem Refresh und einem Retry, nicht zu einer Web-Anmeldung.
- Tokens nicht in Logcat, Export oder `drafts.json`.
- `./gradlew :app:testDebugUnitTest :app:assembleDebug` grün.

## Briefversand

Der eigene HTTPS-Client für `api.letterxpress.de/v3` sendet die Authentifizierung im JSON-Body auch bei GET und DELETE. Er verwendet weder Jobnet-Token noch automatische Wiederholungen oder Weiterleitungen. Die Preisabfrage enthält nur Druckoptionen und Seitenzahl. Das vollständige PDF geht erst nach Freigabe an den Dienst. Die lokale Demo blockiert alle LetterXpress-Aufrufe.

`CoverDraft.postal` enthält die bestätigte Adresse, Druckoptionen und die Auftragsreferenz. Vor dem POST wird der unklare Zustand persistiert. Eine fehlende Antwort führt zur manuellen Statusabfrage per Dateiname. Testaufträge bleiben vom Versandstatus getrennt. Die Vorschau verwendet die temporäre Datei aus PDFBox, der Upload dieselben Bytes.
