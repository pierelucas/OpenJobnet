# OpenJobnet Android — Architektur

Stand: 2026-11-30. Gilt für dieses Repo. Es enthält nur die Android-App.

Jobnet-Daten nur über `https://api.job-server.net/v1/`. Kein Host `arbeit-im-muehlenkreis.de`, WebView nur für die Stellenanzeige, kein Daemon, keine Portale, kein Hintergrund-Lauf. Bewerbungstext, PDF und Versand entstehen lokal (LLM, SMTP, App-Speicher).

Bindender Funktionsplan: [PLAN.md](PLAN.md).

Fremde APK: `reference/apk/de.jobnetzwerk.jobnet-4.666.apk`. Nur Vertrag, nicht einbetten, nicht als `applicationId` nutzen.

## 1. Entscheidungen

| Thema | Entscheidung |
|---|---|
| Sprache | Kotlin. Ein Modul `:app`. |
| SDK | `minSdk` 29, `compileSdk` 36, `targetSdk` 35. |
| ID | `de.pierelucas.openjobnet`. Nicht `de.jobnetzwerk.jobnet`. |
| HTTP | OkHttp + kotlinx.serialization. Timeout 30 s. |
| UI | Eine Activity, Jetpack Compose, Material 3. WebView nur für die Stellenanzeige; Bearer nur an https-Jobnet-Hosts (`isJobnetUrl`). |
| Theme | System/Hell/Dunkel, Akzent Grün oder Blau, persistiert. |
| Sitzung | Access-Token, Refresh-Token, `expires_at` in EncryptedSharedPreferences. Nie Log, nie Backup. |
| Login | `POST login`, JSON `username`, `password`, `type`=`mobile_android`. |
| Refresh | `PUT refresh_token` (POST beantwortet der Server mit 405), Körper `token`, `type` leer. 401: ein Refresh, ein Retry, danach Logout. Refresh-Antwort 4xx (außer 408/429) beendet die Sitzung. |
| Bewerben | Kein Apply-POST. Versand nur per lokalem SMTP an eine Adresse aus den Jobdaten. |
| Texte | OpenAI-kompatibles `POST {base}/chat/completions`. Ohne Key oder bei Fehler: lokale Vorlage. |
| PDF | `android.graphics.pdf.PdfDocument`, A4, Layouts Standard / Form B / Kompakt. |
| Persistenz | `filesDir/drafts.json`, `filesDir/documents.json`, Dateien unter `filesDir/documents/`. Atomar über Temp-Datei. Kein Room. |
| Geheimnisse | `SecretStore`: SMTP-Passwort und LLM-Key, getrennt von den Einstellungen. |

## 2. Jobnet

Basis `https://api.job-server.net/v1/`. Bearer ab dem ersten authentifizierten Aufruf.

| Bereich | Pfad |
|---|---|
| Login | `POST login` |
| Refresh | `PUT refresh_token` |
| Jobs | `GET jobagent/list`, `POST jobagent/seen/{id}` |
| Notizen | `notepad/list`, `notepad/{id}`, `notepad/{id}/documentation`, `notepad/archive/{id}` |
| Nachrichten | `message/list`, `message/{id}`, `message/send`, `message/{id}/attachment/{datei}` |
| Konto | `GET user/info` |
| Upload | `POST user/upload`, Multipart-Feld `upload_doc` |

`jobLink` und `originalUrl` sind Text. Nicht laden. Es gibt keinen Job-Detail- und keinen Apply-Endpunkt. Die Stellenbeschreibung steht im Listenobjekt (`raw`).

Empfänger nur aus `raw`, per `EmailFinder`. No-Reply, Datenschutz, eigene Jobnet-Domains und Dateiendungen werden verworfen. Immer manuell überschreibbar. Sammelversand überspringt Jobs ohne Adresse oder mit bestehendem Entwurf.

## 3. Aufbau

```
api/            JobnetClient, DTOs
session/        TokenStore, SettingsStore, SecretStore
local/          Draft, DraftStore, DocumentStore, ExportService
letter/         DinLetter, LetterGenerator, EmailFinder
mail/           SmtpSender (JavaMail, javax.mail)
ui/             Screens, Theme
AppViewModel    State, Navigation, Versand, Batch
```

Ein Prozess. Kein WorkManager. Demo-Daten nur im Debug-Build, wenn `files/demo.flag` existiert. Release ignoriert die Datei.

## 4. Oberflächen

Bottom-Navigation: Jobs, Bewerbungen, Anschreiben, Dateien, Konto. Einstellungen über die Top-Bar. Detail, Editor und PDF-Vorschau im Vollbild, System-Zurück über den Back-Stack.

Offene Entwürfe sind editierbar und werden nach kurzer Pause gespeichert. Gesendete Einträge sind nur lesbar und löschbar. Export einzeln als PDF, mehrere oder alle als ZIP mit `index.csv`.

## 5. Akzeptanz

- Installierbar neben der Jobnet-APK.
- Kein String `arbeit-im-muehlenkreis` im Modul.
- Ohne Login kein API-Call außer `POST login` und `PUT refresh_token`.
- 401 führt zu einem Refresh und einem Retry, nicht zu einer Web-Anmeldung.
- Tokens nicht in Logcat, Export oder `drafts.json`.
- `./gradlew :app:testDebugUnitTest :app:assembleDebug` grün.
