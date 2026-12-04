# OpenJobnet Android — Plan v3 (lokal, ohne Daemon)

Stand 2026-11-30. Ersetzt Plan v2. Gilt für dieses Repo.

## 1. Scope

| Bereich | Funktion | Quelle |
|---|---|---|
| Jobs | Liste, Suche, Detail, gesehen | Jobnet `jobagent/list`, `jobagent/seen/{id}` |
| Bewerbung | Anschreiben + Mailtext per LLM, Editor, 1-Klick-Versand, Sammelversand | lokal: LLM-API, SMTP |
| Anschreiben | nur Text erzeugen, ohne Versand, bearbeiten/neu erzeugen | lokal |
| Dokumente | Dateien im App-Speicher, als CV markieren, zu Jobnet hochladen, teilen, löschen | lokal + Jobnet `user/upload` |
| Bewerbungsliste | offen/gesendet, Detail, bearbeiten, löschen, Export (PDF/ZIP) | lokal |
| Notizen/Nachrichten | Liste, Detail, senden | Jobnet `notepad/*`, `message/*` |
| Konto | Info, Abmelden | Jobnet `user/info` |
| Theme | System/Hell/Dunkel, Akzent Grün/Blau | lokal |

**Nicht enthalten:** OpenJobnet-Daemon, EURES/BA/andere Portale, Browser-Automation, Hintergrund-Automatik, IMAP/Bounce-Auswertung, Jobnet-Portalbewerbung (kein Apply-Endpunkt).

## 2. Datenmodell (JSON in `filesDir`, atomar geschrieben)

`drafts.json`
```
CoverDraft(
  id: UUID-String, kind: Application|Letter,
  job: JobSnapshot(id,title,company,location,link,description),
  recipient, subject, letterText, mailText,
  style: Standard|Kurz|Foermlich|Persoenlich,
  status: Draft|Sending|Sent|Failed,
  createdAt, updatedAt, sentAt?, error?,
  cvDocumentId?
)
```
`documents.json`
```
LocalDocument(id, name, mime, size, createdAt, uploadedToJobnet, isCv)
```
Dateien: `filesDir/documents/<id>-<name>`. Max. 15 MB pro Datei.

`SettingsStore` (SharedPreferences): Profil (Name, Straße, PLZ, Ort, Telefon, E-Mail, Kurzprofil), LLM (Base-URL, Modell, Key verschlüsselt), SMTP (Host, Port, SSL/STARTTLS, User, Passwort verschlüsselt, From-Name, From-Adresse), DIN-Layout, Theme, Akzent.

`SecretStore` (EncryptedSharedPreferences, separat): `smtp_password`, `llm_api_key`. Keine Secrets in Logs, Exporten oder `drafts.json`.

## 3. Verträge

### Jobnet (`https://api.job-server.net/v1/`, Bearer)
- `login`, `refresh_token`, `jobagent/list`, `jobagent/seen/{id}`
- `notepad/list`, `notepad/{id}`, `notepad/{id}/documentation`, `notepad/archive/{id}`
- `message/list`, `message/{id}`, `message/send`
- `user/info`, `user/upload` (Multipart-Feld `upload_doc`)

Job-Detail kommt aus dem Listenobjekt (`raw`). Es gibt keinen Detail-Endpunkt.

### LLM (OpenAI-kompatibel)
`POST {baseUrl}/chat/completions`, Bearer-Key.
Body: `{model, messages:[system,user], temperature:0.4}`.
Antwort: `choices[0].message.content`. Inhalt mit Markern:
```
### ANSCHREIBEN
<Anrede bis Gruß>
### E-MAIL
<kurzer Mailtext>
```
Fehlt der Key oder schlägt der Call fehl: lokales Template (Brief + Mail) als Fallback; Fehler wird angezeigt, Entwurf bleibt bearbeitbar.

### SMTP
JavaMail (`com.sun.mail:android-mail`), Port 465 SSL oder 587 STARTTLS.
Anhang: Anschreiben-PDF + gewählter CV (PDF). Kein Versand ohne Empfänger, Betreff und SMTP-Konfiguration. Fehler landen als `Failed` am Entwurf, nie als Crash.

### Export
- Einzeln: PDF via SAF `CreateDocument` oder Teilen.
- Mehrere/alle: ZIP (PDFs + `index.csv`) via SAF.
- PDF: `android.graphics.pdf.PdfDocument`, A4 595×842 pt.

## 4. E-Mail-Empfänger
Nur Jobnet-Daten: rekursiv alle String-Werte in `JobModel.raw` nach E-Mail-Adressen scannen (`email`, `contact`, `bewerbung`, `karriere` bevorzugt), No-Reply/Datenschutz filtern. Kein Seitenabruf, keine Konstruktion. Immer manuell überschreibbar. Sammelversand nimmt nur Jobs mit Empfänger; Übersprungene werden gezählt und angezeigt.

## 5. DIN-Layouts (A4)
1. **DIN 5008** — Absenderblock oben links, Empfänger bei 50 mm, Datum rechts, Betreff fett, Fließtext.
2. **DIN 5008 Form B** — Absenderzeile über Empfänger, Datum rechts.
3. **DIN 5008 kompakt** — 20-mm-Ränder, kleinere Abstände, einseitig.

Ränder: links 25 mm, rechts 20 mm, oben 45 mm (kompakt 20 mm), unten 25 mm. Schrift: Sans, 11 pt, Zeilenabstand 1,25.

## 6. Dateien

```
api/Dto.kt                     JobModel, RawRow, Login, UserSummary (Daemon-Typen raus)
api/JobnetClient.kt            unverändert + uploadDocument
local/Draft.kt                 CoverDraft, JobSnapshot, Enums, JSON-Helfer
local/DraftStore.kt            laden/speichern/löschen, Mutex, atomar
local/DocumentStore.kt         importieren, lesen, löschen, CV markieren
local/SecretStore.kt           SMTP-/LLM-Secrets
local/ExportService.kt         PDF erstellen, ZIP + CSV, SAF schreiben
letter/DinLetter.kt            Layoutdefinition + PDF-Renderer + Text-Normalisierung
letter/LetterGenerator.kt      Prompt, LLM-Call, Antwort-Parser, Fallback-Template
letter/EmailFinder.kt          rekursiver Raw-Scan + Filter
mail/SmtpSender.kt             JavaMail, SSL/STARTTLS, Anhänge
session/SettingsStore.kt       Profil, LLM, SMTP, DIN, Theme
AppViewModel.kt                State, Aktionen, Batch-Fortschritt
ui/AppRoot.kt                  Navigation + Bottom-Navigation
ui/LoginScreen.kt              Anmeldung
ui/JobsScreen.kt               Liste, Suche, Detail
ui/ComposeScreen.kt            Entwurf-Editor, Stil, PDF-Vorschau, Senden
ui/ApplicationsScreen.kt       Bewerbungen/Anschreiben, Filter, Auswahl, Export/Löschen
ui/DocumentsScreen.kt          lokale Dokumente, Import, CV, Jobnet-Upload
ui/SettingsScreen.kt           Profil, LLM, SMTP, Darstellung
ui/PreviewScreen.kt            PdfRenderer-Vorschau
ui/Components.kt               Karten, Chips, Banner, EmptyState
ui/theme/*                     unverändert
```

Entfernt: `api/DaemonClient.kt`, Daemon-DTOs, Daemon-Screens, Daemon-Token, Daemon-URL.

## 7. Flows
- **1-Klick:** Job → Empfänger prüfen → LLM/Template → Entwurf speichern → SMTP senden → Status `Sent`.
- **Nur erstellen:** gleicher Weg ohne SMTP, Status `Draft`.
- **Nur Anschreiben:** `kind=Letter`, keine Mailadresse nötig.
- **Alle Jobs:** Dialog (nur erstellen / erstellen+senden), sequenziell, Fortschritt `n/m`, abbrechbar; Jobs ohne Empfänger werden übersprungen und am Ende gemeldet.
- **Neu erzeugen:** Variante wählen (Standard, Sachlich-förmlich, Kurz & modern, Quereinstieg, Ausbildung, Aushilfe / Minijob) oder Freitext-Anweisung; ersetzt Text nach Bestätigung.
- **Bearbeiten:** Letter- und Mailtext frei editierbar, Autosave beim Verlassen/Regenerieren.
- **Löschen:** nur nach Bestätigung; gesendete und offene gleich behandelt.
- **Export:** Auswahlmodus in Liste, einzeln/ausgewählt/alle.

## 8. UI
Bottom-Navigation: Jobs, Bewerbungen, Anschreiben, Dokumente, Konto. Einstellungen über Top-Bar.
Detail/Editor als Vollbild mit Zurück. Material 3, Karten, Chips, Snackbar, Fortschrittsbalken. Leere Zustände mit klarer nächster Aktion. Dark/Light/System.

## 9. Akzeptanz
1. Login, Jobs laden, Suche, Detail, gesehen.
2. Job ohne Netzwerkdaten: Empfänger manuell setzbar; Entwurf erzeugbar.
3. LLM konfiguriert: Anschreiben + Mailtext; ohne Key: Template, kein Crash.
4. PDF entspricht gewähltem DIN-Layout, A4, Anschreiben + Anhang.
5. 1-Klick sendet über SMTP; Fehler sichtbar, Entwurf bleibt.
6. Sammelversand mit Fortschritt und Abbruch.
7. Liste offen/gesendet, Detail, Bearbeiten, Regenerieren, Löschen.
8. Export einzeln/ausgewählt/alle als PDF/ZIP.
9. Dokumente importieren, als CV markieren, zu Jobnet hochladen, teilen, löschen.
10. Theme 3 Modi, 2 Akzente, persistiert.
11. `./gradlew :app:testDebugUnitTest :app:assembleDebug` grün; App startet auf Pixel 6a ohne Crash.
