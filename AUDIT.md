# Audit OpenJobnet, 04.12.2026

Stand vorher: `main` = `cb35186`, sauber bis auf die unversionierten `APK.md` und `PLAN-GAP.md`. Kein Stash.
Alle Änderungen liegen uncommitted im Arbeitsbaum. Kein Commit, kein Push.

## Stack

Kotlin 2.4.21, ein Modul `:app`, Jetpack Compose (Material 3, BOM 2026.06.01), eine Activity,
`AppViewModel` als zentraler State (StateFlow, eigener Back-Stack). OkHttp 5.1 + kotlinx.serialization,
JavaMail `android-mail` 1.6.7, `androidx.security:security-crypto` 1.1.0 (EncryptedSharedPreferences).
AGP 9.5.3, Gradle 9.9.3, JDK 21 (aus `~/.local/share/rea/jdk`), minSdk 29, target/compileSdk 36.
Referenz: `reference/apk/de.jobnetzwerk.jobnet-4.666.apk` (Feature-Abgleich steht schon in `PLAN-GAP.md`).

## Ergebnis Build und Tests

| | vorher | nachher |
|---|---|---|
| `testDebugUnitTest` | 32 grün | 46 grün (14 neue Regressionstests) |
| `assembleDebug` | grün | grün |
| `lintDebug` | 24 Warnungen, nur Versionen/KTX/Naming | dieselben, keine neuen |

## Befunde und Behebung

### Hoch

1. **1-Klick sendete evtl. an eine andere Adresse als angezeigt.** Dialog zeigte `contact_data.email`,
   der Entwurf nutzte `EmailFinder.best(raw)`. Jetzt eine Regel für alles: `EmailFinder.forJob()`
   (Kontaktadresse zuerst, wenn sie die Filter besteht), genutzt von Detail, Dialog, Entwurf und Sammelversand.
   Dateien: `letter/EmailFinder.kt`, `api/Dto.kt`, `ui/JobsScreen.kt`, `AppViewModel.kt`.
2. **Demo-/Testmodus war nicht isoliert.** Mit gespeicherter Sitzung liefen Demo-Aktionen gegen das echte
   Konto (Notiz löschen, Nachricht löschen/senden, Status setzen) und SMTP-Versand war möglich.
   Jetzt: Demo macht keinen Jobnet-Aufruf und keinen Mailversand; ein expliziter Login beendet die Demo.
   Datei: `AppViewModel.kt`.
3. **SMTP ohne Hostnamenprüfung.** JavaMail 1.6 prüft bei SSL/STARTTLS nur die Zertifikatskette, nicht den
   Host (MITM möglich). Jetzt `mail.smtp.ssl.checkserveridentity=true`, TLS 1.2/1.3, `Date`-Header.
   Datei: `mail/SmtpSender.kt`.
4. **Löschen/Archivieren konnte einen falschen Server-Eintrag treffen.** Zeilen ohne `id` bekamen den
   Listenindex als Id. Jetzt negative Ids, Schreibaktionen dafür gesperrt. Dateien: `api/JobnetClient.kt`, `AppViewModel.kt`.
5. **Absturzschleife nach Gerätewechsel/Restore.** `allowBackup=false` stoppt auf Android 12+ die
   Geräte-zu-Gerät-Übertragung nicht; `openjobnet_secrets.xml` war nicht ausgeschlossen und ist ohne den
   Keystore-Schlüssel unlesbar, EncryptedSharedPreferences wirft dann in `Application.onCreate`.
   Jetzt: Ausschluss in `data_extraction_rules.xml`/`backup_rules.xml` und `SecurePrefs.kt`, das eine
   unlesbare Datei verwirft (Folge: neu anmelden, SMTP-Passwort/LLM-Key neu eintragen) statt abzustürzen.

### Mittel

6. Abgelaufener Token führte bei `user`, `questionnaire`, Notiz-/Nachrichtendetail zu leeren Screens ohne
   Refresh (`runCatching` schluckte 401). Jetzt `optional {}`, 401 kommt durch. `saveEditor`/`uploadPhoto` melden 401.
7. Refresh mit 400/404/422 galt als „offline“ → tote Sitzung blieb ewig. Jetzt 4xx außer 408/429 = abgelehnt.
8. Nach einem erfolgreichen Schreibzugriff (Nachricht senden, Entwurf, Fragebogen, Profil) konnte ein 401 beim
   Nachladen den ganzen Block wiederholen, also doppelt senden. Nachladen läuft jetzt getrennt (`reloadQuietly`).
9. PDF-Vorschau zeigte nach Änderungen den alten oder halb geschriebenen Stand (gleicher Dateiname, alter Pfad
   blieb gesetzt). Pfad wird vor dem Öffnen geleert, Datei atomar geschrieben. Am Gerät geprüft.
10. Gemini-API-Key stand in der URL (`?key=`), landet so in Fehlermeldungen/Logs. Jetzt Header `x-goog-api-key`.
11. Gemini-Modellliste enthielt Dubletten mit `models/`-Präfix → Aufruf `…/models/models/…` (404).
12. Klartext-HTTP war global erlaubt. Jetzt `network_security_config.xml`: Jobnet-Domains nur https,
    sonst weiter erlaubt (lokales LLM im LAN).
13. In-App-Anzeige: `mailto:`/`tel:`-Links endeten in `ERR_UNKNOWN_URL_SCHEME`. Jetzt an das System übergeben
    (Intent ohne Komponente). WebView wird beim Verlassen zerstört, System-Zurück blättert in der Anzeige.
14. Sammelversand nahm inaktive Stellen mit; fehlgeschlagene Texterzeugung zählte nicht als Fehler.
15. `documents.json` beschädigt → der nächste Import überschrieb sie, alle Dokumente verwaist. Jetzt Sicherung `.corrupt`.
16. Import las die ganze Datei in den Speicher, bevor das 15-MB-Limit griff. Jetzt begrenztes Lesen.
17. `JsonNull` wurde zum Text „null“ (z. B. Name „Max null“, E-Mail „null“).
18. Anhang-Dateinamen in der URL: nur Leerzeichen kodiert (`#`, `?`, Umlaute brachen). Jetzt `addPathSegment`.
19. Ad-Link `http://…` wurde an `https://applicant.jobnews.info` angehängt.

### Niedrig / UX / A11y

20. Vorlagenbrief: nach „Sehr geehrte …,“ klein weiter („mit großem Interesse“, „ich bewerbe mich“).
    Mailtext behauptet keinen Lebenslauf mehr, wenn keiner anhängt.
21. Dokumentnamen behalten Umlaute (vorher „M_ller.pdf“ als Anhangname beim Arbeitgeber).
22. CSV-Export: Formel-Injection aus Fremddaten (`=`, `+`, `-`, `@`) neutralisiert. ZIP-PDFs mit Anlagenliste wie Einzel-PDF.
23. 1-Klick-Dialog warnt bei „bereits beworben“ und „nicht aktiv“. Doppelversand eines gesendeten Entwurfs ist gesperrt.
24. Sendedialog zählt nur noch existierende Anhänge. Anhangszeilen sind komplett antippbar (TalkBack: Checkbox).
25. Passwort-/Key-Felder mit Passwort-Tastatur (keine Vorschläge/Lernen), Empfänger mit E-Mail-Tastatur.
    Warnung bei SMTP „ohne“ Verschlüsselung, Port-Validierung 1–65535.
26. Jobliste: E-Mail-Erkennung nicht mehr pro Recomposition (Regex über das ganze JSON bei jedem Tastendruck).
    „Zurücksetzen“ der Filter auch ohne Filterblock vom Server.
27. „Mehr“ zeigte „Jobnet-Konto nicht geladen“. Konto wird jetzt mitgeladen.
28. Chat-Socket beantwortet den Close-Frame des Servers; `markSeen` tauscht die Detailansicht nicht mehr gegen eine andere Stelle.
29. Doku: `ARCHITECTURE.md`/`BUILD.md` sagten „POST refresh_token“ und „kein WebView“; Code nutzt PUT und eine WebView für die Anzeige.

## Am Gerät geprüft (Pixel 6a, Android 16, Debug-Build per `adb install -r`, Daten blieben erhalten)

Screenshots: `~/openjobnet-audit/` (auch über `/tmp/openjobnet-audit` verlinkt).

- Echter Zugang, nur lesend: Start/Session-Restore, Jobliste, Detail, 1-Klick-Dialog geöffnet und **abgebrochen**,
  Stellenanzeige in der WebView, Notizen-Liste, „Mehr“ mit Konto. Nicht angetippt: gesehen, merken, senden,
  Nachrichtendetail, Chat (könnten Serverzustand ändern).
- Testmodus (`files/demo.flag`, danach wieder entfernt): Demo-Stellen statt echter Daten trotz gespeicherter Sitzung,
  Entwurf erzeugt (lokale Vorlage, kein LLM/SMTP konfiguriert), Vorschau → Text geändert → zweite Vorschau zeigt den neuen Text,
  Senden blockiert mit „Demo-Modus: kein Mailversand“, Anhangszeile per Textantippen umgeschaltet, Entwurf wieder gelöscht,
  SMTP-Warnung bei „ohne“ (nicht gespeichert).
- `logcat -b crash`: keine Einträge für die App.

## Offen aus Runde 1: Entscheidungen von Juelz (t189u)

1. `security-crypto` bleibt, keine Migration. 2. Drosselung: umgesetzt, siehe Runde 2. 3. LLM-Ausfall: umgesetzt, siehe Runde 2.
4. Reset unlesbarer Prefs: bleibt. 5. Nur HTTPS: umgesetzt, siehe Runde 2.
6. Abhängigkeits-Updates (OkHttp 5.5.1, Compose BOM 2026.12.00, compileSdk 37 u. a.) nicht gemacht.
7. Feature-Lücken zur Original-App laut `PLAN-GAP.md` (Push/FCM, strukturierter Lebenslauf-Editor, Server-Entwürfe) unverändert. Videoanruf: siehe unten.

## Runde 2 (2026-12-04, nach Entscheidung von Juelz)

### 1. „Für alle Anschreiben generieren“ und Sammelversand

- Der Knopf „Bewerbung an alle Jobs“ ist weg. Neu: **„Für alle Anschreiben generieren“** (Bewerbungen-Tab). Er erzeugt je einen Entwurf für jede
  *aktive* Stelle ohne Bewerbungsentwurf und mit Adresse, **sendet nichts**. Dialog nennt die Anzahl, übersprungene Stellen ohne Adresse und dass nur die
  geladenen Stellen zählen (z. B. 12 von 54).
- Entwurfsliste: Mehrfachauswahl per Checkbox, „Alle auswählen/Alle abwählen“, in der Auswahlleiste **„Senden“**. Der Bestätigungsdialog nennt die Anzahl,
  den Abstand, die geschätzte Dauer, die Höchstzahl (der Rest bleibt Entwurf) und was übersprungen wird (bereits gesendet, keine gültige Adresse, Vorlagentext nach LLM-Ausfall).
- Rate-Limit: `SendLimiter` (Abstand, Standard 30 s, vor der ersten Mail keine Wartezeit, Zeit des Sendens zählt mit) und `BatchPlanner` (Standard 20 pro Durchgang, älteste zuerst).
  **Einstellungen → „Sammelversand“**: Abstand 0 bis 600 s, Höchstzahl 1 bis 100, Eingabe wird geprüft, „Standard“ setzt zurück.
  Grenzen: 600 s, weil ein Lauf nur bei geöffneter App läuft; 100, damit ein Fehlgriff bei der Auswahl klein bleibt. 0 s schaltet die Wartezeit ab.
- Fortschritt: Banner mit Zähler, „Nächste Mail in n s“, Abbrechen. Bildschirm bleibt während des Versands an. Der Lauf hängt am ViewModel und überlebt Navigation, nicht das Beenden der App.
- Nichts doppelt: je Entwurf Sperre gegen paralleles Senden (`sendingIds`), bereits gesendete Entwürfe werden nie erneut gesendet, Zustand wird direkt vor jeder Mail neu geprüft.
  Versand und Markierung „gesendet“ laufen in `NonCancellable`: ein Abbruch während einer Mail lässt sie zu Ende laufen und markiert sie. Restfenster: App-Kill genau zwischen SMTP-Erfolg und Speichern.
- Einzelversand (Editor, 1-Klick) ohne Wartezeit. Testmodus: derselbe Lauf mit Auswahl, Wartezeit, Fortschritt, Abbruch, aber ohne Mail und ohne Statusänderung („Testlauf“).

### 2. LLM-Ausfall

`LetterGenerator` meldet `llmFailed`, wenn ein LLM konfiguriert ist und scheitert (Netz, HTTP-Fehler, http-Adresse). Dann bleibt die Bewerbung ein **Entwurf** mit Vorlagentext
(`CoverDraft.templateFallback`), mit rotem Hinweis in Liste, Editor und Meldung. Gilt für 1-Klick, „Neu erzeugen und senden“, Sammelgenerieren (hält nach dem ersten Ausfall an)
und Sammelversand (solche Entwürfe werden übersprungen). Freigegeben wird der Entwurf durch Textänderung oder erfolgreiches Neuerzeugen; manueller „Senden“-Knopf im Editor bleibt möglich (Nutzer sieht den Text).
Ohne konfiguriertes LLM bleibt die Vorlage Absicht und wird gesendet. Zusätzlich: Eine unbekannte (eigene) LLM-Adresse verlangt keinen Schlüssel mehr; ein fehlender Schlüssel wurde sonst stillschweigend zur Vorlage.

### 3. Nur HTTPS

`network_security_config.xml`: `cleartextTrafficPermitted=false` global, keine Ausnahmen. LLM-Adresse wird beim Speichern, beim Modellabruf und beim Erzeugen geprüft
(„Nur https:// ist erlaubt, die Adresse beginnt mit http://“, auch live im Eingabefeld). Ollama/LM-Studio-Vorgaben entfernt (nur http im LAN). Anzeige-Links und Chat-Bilder mit `http://` werden auf `https://` angehoben, WebView ohne Mixed Content.

### Geänderte/neue Dateien (Runde 2)

Neu: `local/BatchPlanner.kt` (SendLimits, SendLimiter, BatchPlanner), `res/xml/network_security_config.xml` (neu gefasst), Tests `local/BatchPlannerTest.kt`, `letter/LlmFailureTest.kt`.
Geändert: `AppViewModel.kt` (generateForAll, sendSelected, GenOutcome, Sperren, saveSendLimits), `ui/ApplicationsScreen.kt`, `ui/AppRoot.kt` (Banner, Screen-an), `ui/SettingsScreen.kt`, `ui/ComposeScreen.kt`, `ui/JobsScreen.kt`,
`local/Draft.kt`, `session/SettingsStore.kt`, `letter/LetterGenerator.kt`, `letter/LlmCatalog.kt`, `api/JobnetUrls.kt`, `api/Dto.kt`, `chat/ChatFrames.kt`, `ui/ExtraScreens.kt`.

### Tests und Lint (Runde 2)

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`: **64 Tests grün** (Limiter mit Fake-Uhr: erste Mail sofort, Abstand in 1-s-Schritten, Sendezeit zählt mit, 0 s, Bruchteile;
Planer: Auswahl, Höchstzahl, älteste zuerst, übersprungen nach Grund; Grenzen; HTTPS-Prüfung; LLM-Ausfall mit MockWebServer; Serialisierung alter Dateien). Lint: 0 Fehler, 23 Warnungen (nur Versions-/KTX-Hinweise).

### Am Gerät (Pixel 6a, Testmodus `demo.flag`, Screenshots `~/openjobnet-audit/runde2/`)

Generieren-Dialog und Lauf, Mehrfachauswahl, Sendedialog (Standard 30 s / mit Limit: „3 von 4, 1 bleibt Entwurf“), Testlauf mit Countdown und Fortschritt, Abbruch mitten im Lauf,
Einstellungen mit ungültigem Wert (700 s: roter Fehler, Speichern gesperrt) und gespeichert (4 s / 3), http-LLM-Adresse abgelehnt, https-Adresse unerreichbar: Sammelgenerieren stoppt nach dem ersten Ausfall,
Entwurf mit roter Warnung, Sendedialog „0 Bewerbungen“ mit Hinweis, 1-Klick bei LLM-Ausfall landet als Entwurf mit Banner, Textänderung hebt die Sperre auf.
Danach: `drafts.json`, `documents.json`, `openjobnet_settings.xml` aus der Sicherung zurückgespielt (SHA-256 identisch), `demo.flag` entfernt, Start im echten Modus (nur lesend): Jobliste lädt über https, kein Absturz, keine Cleartext-Fehler.

### 4. Videoanruf der Original-App (nur gelesen, nichts aufgerufen)

Quelle: `reference/apk/de.jobnetzwerk.jobnet-4.666.apk`, statisch mit jadx dekompiliert (nach `/tmp/openjobnet-audit/jadx`), Manifest/Layouts mit `aapt2`. Nichts ausgeführt, kein Endpoint aufgerufen.

- **Wofür:** Chat-Kontakte (Berater) sprechen mit dem Nutzer per Videokonferenz. Technik ist **BigBlueButton (BBB)**, ein Webdienst. Die App enthält **kein WebRTC** (keine `org.webrtc`-Klassen) und meldet beim Chat-Start `{"chat":{"a":"init","rtc_supported":"false"}}` (`q3.b`), also „ich kann RTC nicht selbst“.
- **Wer startet:** beide Seiten. Nutzer: Chat-Thread → Menü `bbbCall` (`k20`/`g20`) sendet `{"chat":{"a":"open_bbb","with":["c<rosterId>"],"stamp":…}}`. Das Menü gibt es nur, wenn der Kontakt `is_rtc` hat und das Konto das Modul `bbb` freigibt (`kt2`). Der Anrufer kann auch die Gegenseite sein (Berater); dann kommt Push.
- **Ablauf eingehend (App zu):** FCM-Push mit `type=bbb` und `payload` → `MyFirebaseMessagingService` startet `IncomeCallActivity` (Vollbild über Sperrbildschirm, `showWhenLocked`, `turnScreenOn`, Klingelton in Endlosschleife, Vibration). `BBBModel`: `full_name`, `from_id`, `to_id`, `photo`, `link`, `video_link`.
  Vier Knöpfe (Layout-IDs): *audio* öffnet `link`, *video* öffnet `video_link` (beide als `ACTION_VIEW` im Browser/Custom Tab, **nicht in der App**), *message* öffnet eine Schnellantwort-Liste und sendet über einen eigenen kurzen WebSocket (`wss://chat.job-server.net/ws/jwt/<to_id>/`, Token-Frame, dann `init`, `status`, `send` an `c<from_id>`), *reject* schließt nur die Activity (**keine Meldung an den Server**).
- **Ablauf bei offenem Chat:** Das Socket liefert `chat.bbb` (HTML mit `<a href>`). `w20` nimmt den ersten Link, `ChatCore` zeigt Klingelton/Vibration und einen Dialog (`chat_bbb_dialog`, Knöpfe agree/reject); Annehmen öffnet den Link im Browser. Chat-Nachrichten mit „jobnet.live“ sind antippbar, „Videoanruf wurde beendet“ ist eine Systemzeile; beide erzeugen **keine** Push-Notification.
- **Berechtigungen der Original-App:** `RECORD_AUDIO`, `CAMERA`, `WAKE_LOCK`, `VIBRATE`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `POST_NOTIFICATIONS`. Mikrofon/Kamera für den Anruf braucht der **Browser**, nicht die App (Kamera in der App ist für Chat-Fotos).
- **Push-Abhängigkeit:** Ein Anruf bei geschlossener App kommt nur über FCM (`POST fcm_token`, Typ `bbb`). Ohne Push sieht man Anrufe nur, solange das Socket offen ist.
- **Stand OpenJobnet (bereits im Code!):** `ChatFrames.kt` (`chatOpenCallFrame`, `chatCallLink`, `rtc_supported=false`), `Route.Call`, `CallScreen.kt`, Chat-Menü „Videoanruf“ bei `isRtc`. Annehmen ruft aber `openJobAd(link)` auf und öffnet den Link in der **eigenen WebView**.
  Deshalb: (a) WebView hat keinen `WebChromeClient.onPermissionRequest`, die App hat weder `CAMERA` noch `RECORD_AUDIO` im Manifest, ein BBB-Raum in der WebView bekommt also kein Mikrofon/Kamera; (b) nur `link`, nie `video_link`; (c) kein Eingang für `bbb`-Push; (d) Ablehnen sagt dem Server nichts (wie im Original).
- **Aufwand/Risiko für „richtig“:** Minimal (ca. 0,5 Tag): Annehmen per `ACTION_VIEW` im Browser öffnen wie das Original (Audio und Video getrennt anbieten), kein Mikrofon-Handling nötig. WebView-Variante (ca. 1–2 Tage): Permission-Flow, `onPermissionRequest` nur für den BBB-Host, Foreground-Hinweis, Fehler bei verweigerter Freigabe; Risiko Gerätevielfalt/WebView-Version.
  Eingehende Anrufe bei geschlossener App brauchen FCM (Firebase-Projekt, `google-services.json`, Token-Registrierung `POST fcm_token`, `POST_NOTIFICATIONS`, Full-Screen-Intent): ca. 3–5 Tage plus Datenschutz-/Store-Folgen, widerspricht der bisherigen Entscheidung „Push bleibt draußen“.
  Schnellantworten brauchen die serverseitigen Übersetzungs-IDs 11439/11440/11478–11481/1139 und einen zweiten Socket: ca. 1 Tag, geringer Nutzen. Unklar bleibt ohne Live-Test: genaue Form des eingehenden `bbb`-Frames im Socket (der Parser nimmt wie das Original den ersten Link in `chat.bbb`).

### Offen nach Runde 2

1. Soll „Annehmen“ im Videoanruf wie im Original im Browser öffnen statt in der WebView (empfohlen, Aufwand klein)?
2. SMTP „ohne Verschlüsselung“ bleibt wählbar (mit Warnung). „Nur HTTPS“ betrifft HTTP; SMTP-Klartext wegnehmen?
3. Beim Sammelgenerieren zählen nur die geladenen Stellen. Soll der Lauf weitere Seiten nachladen?
4. Ohne konfiguriertes LLM wird der Vorlagentext weiter automatisch gesendet (1-Klick). Auch das sperren?

## Runde 3 (2026-12-04, nach t190u)

### Umsetzung

1. **Videoanruf aus.** Neues Flag `Features.VIDEO_CALL = false` (`session/Features.kt`). Der Code (`CallScreen`, `startCall`/`acceptCall`/`declineCall`, `chatOpenCallFrame`) bleibt. Das Menü „Videoanruf“ ist ausgeblendet, `startCall` ist ein No-Op, eingehende `chat.bbb`-Frames erzeugen **keinen** Klingeldialog und keinen Absturz (unbrauchbares HTML ohne Link wird ignoriert). Stattdessen eine unauffällige Chat-Zeile `type=bbb_link` mit https-Link; Antippen öffnet den Link per `ACTION_VIEW` im Browser. Ohne zuordenbaren Kontakt gibt es nur eine kurze Info-Zeile mit dem Link. Parser liest optional `from_id`/`to_id`.

2. **SMTP ohne Verschlüsselung.** Bleibt wählbar. Solange „ohne“ gewählt ist, bleibt oben in den Einstellungen ein rotes Banner stehen (scrollt nicht weg); unter den Chips bleibt der bisherige Hinweis. Kurzer Klartext-Hinweis auch im 1-Klick-, Sammelversand- und Editor-Sendedialog.

3. **Nachladen vor „Für alle Anschreiben generieren“.** Zuerst restliche Seiten der Stellensuche (nur GET, 500 ms Pause zwischen den Seiten, abbrechbar, Banner „Lade Stellen: k / n“). Stoppbedingungen in `JobPager` (testbar): kein `nextOffset`, wiederholter/rückläufiger Offset, leere Seite, keine neuen IDs, max. 50 Extra-Seiten, max. 1000 Stellen. Bei Limit oder Fehler geht es mit dem bereits Geladenen weiter. Im Testmodus paginiert `DemoData` (Seite 2, 8 Demo-Stellen), `loadMoreJobs` und Aktualisieren funktionieren dort ebenfalls.

4. **Kein LLM eingerichtet (Warnung, Vorlagentext nur nach Wahl).**
   - 1-Klick und Sammelversand: Dialog mit Hinweis, dass kein LLM eingerichtet ist und der Vorlagentext verwendet wird. Knöpfe: **Abbrechen**, **Nur Entwurf**, **Mit Vorlage senden** (im Testmodus: „Mit Vorlage (Test)“). „Nur Entwurf“ erzeugt bzw. belässt Entwürfe ohne Versand. „Mit Vorlage senden“ verhält sich wie bisher (Sammel mit Rate-Limit).
   - Sammelgenerieren: nur **Abbrechen** und **Fortfahren**. Begründung: dieser Schritt sendet nie; „Mit Vorlage senden“ wäre hier irreführend und vermischte Generieren mit Versand. Eine einmalige Warnung reicht.
   - LLM-Ausfall bleibt getrennt: automatischer Entwurf mit `templateFallback`, kein Versand, kein „Mit Vorlage senden“ in diesem Pfad.
   - Neues Feld `CoverDraft.usedLlm` (null bei alten Dateien). `needsTemplateWarning` greift, wenn kein LLM konfiguriert ist und mindestens ein zu sendender Entwurf nicht nachweislich vom LLM stammt.

5. **Ollama/LM-Studio** bleiben entfernt.

### Tests

`./gradlew :app:testDebugUnitTest :app:assembleDebug` und `:app:lintDebug` grün.
70 Unit-Tests, 0 Fehler (neu: `JobPager`, `needsTemplateWarning`, Demo-Pagination, `callLinkChatLine`/`resolveCallLinkContact`, `usedLlm`-Serialisierung).
Lint: 0 Errors, 24 Warnings (wie zuvor, plus typische Library/Target-Hinweise).

### Gerätetest (Pixel 6a, Testmodus, Screenshots `~/openjobnet-audit/runde3/`)

Stellenliste startet mit **2 von 8**, „Weitere Stellen“ lädt Seite 2 (4 von 8), Aktualisieren setzt auf 2 von 8 zurück.
Generieren-Dialog nennt das Nachladen und die fehlende LLM-Konfiguration, Knöpfe Abbrechen/Fortfahren.
Lauf: Banner „Lade Stellen: 6 / 8“ (Screenshot 06), danach 7 Entwürfe erstellt, 1 übersprungen (Teamleitung ohne Adresse). Stellenliste anschließend „8 Stellen“.
Sendedialog ohne LLM: 9 zu senden, Warnung, **Abbrechen / Nur Entwurf / Mit Vorlage (Test)**. „Nur Entwurf“ schließt ohne Testlauf.
1-Klick: Titel „Kein LLM eingerichtet“, dieselben drei Knöpfe.
Einstellungen: „ohne“ gewählt (nicht gespeichert) → Banner oben bleibt sichtbar, Hinweis unter den Chips bleibt.
SMTP nicht gespeichert. Testdaten danach aus `bak3` zurückgespielt, SHA-256 identisch:

- drafts.json `caeaa59c66f3674cd66bc2df7d79bf0c03cd67782fd8717a2eabac09a7b68fe4`
- documents.json `4f53cda18c2baa0c0354bb5f9a3ecbe5ed12ab4d8e11ba873c2f11161202b945`
- openjobnet_settings.xml `f0376397c2a6af027c9aa4ae5a0d56fbfadc934fc50b6d32abc5d88d68d1029d`

`demo.flag` entfernt. Start im echten Modus (nur lesend): Jobliste „12 von 54“, kein Absturz.

Eingehende BBB-Frames am Gerät nicht ausgelöst (kein Chat-Socket im Testmodus); Absicherung über Unit-Tests und den Parser.

### Offen nach Runde 3

1. Der Generieren-Dialog zählt vor dem Nachladen („Für 2 Stellen …“), der zweite Absatz erklärt das Nachladen. Soll die Zahl schon die noch nicht geladenen Seiten schätzen?
2. Wann soll `Features.VIDEO_CALL` eingeschaltet werden (dann wieder Menü und Klingeldialog; Link öffnet bereits im Browser)?

## Runde 4: Anschreiben-Vorlagen und Varianten

### Vorher

- Lokale Vorlage und LLM-Prompt kannten nur drei Stile (Kürzer, Förmlicher, Persönlicher). „Persönlicher“ ließ das Modell Eigenschaften behaupten, die nicht im Profil stehen.
- Anrede immer „Sehr geehrte Damen und Herren“, auch wenn die Anzeige eine Ansprechperson nennt.
- Titel und Firma gingen unbereinigt in den Text („(m/w/d)“, Zeilenumbrüche, Postleitzahl vor dem Ort). Fehlende Felder erzeugten Lücken oder doppelte Leerzeichen.
- Eintrittsdatum und Gehaltsvorstellung gab es im Profil nicht; das Modell ließ sich dazu nichts sagen.
- Mail-Begleittext einheitlich, ohne Bezug zur Variante.

### Neu

- Zentrale, reine Vorlagen-Engine `letter/LetterTemplates.kt` (ohne Android-Typen, testbar): Bereinigung (`clean`, `jobTitle`, `placeName`), Betreff, Anrede, Variantenwahl, Brief- und Mailtext, Nachbearbeitung von LLM-Text.
- Sechs Varianten (`WritingStyle`): **Standard**, **Sachlich-förmlich**, **Kurz & modern**, **Quereinstieg**, **Ausbildung**, **Aushilfe / Minijob**. Jede hat Label, Hinweis, LLM-Direktive, Wortlimit und eine eigene Mail.
- Struktur jedes Briefs: Bezug zur Stelle, Qualifikation, Verfügbarkeit (und Gehalt nur, wenn Profil-Feld gefüllt **und** Anzeige danach fragt), Gesprächswunsch. Keine erfundenen Fakten, Firmenname bewusst nicht im Fließtext (Artikel bei/der/dem nicht zuverlässig), Ort nur als „in Ort“.
- Anrede: „Sehr geehrte Frau X / Sehr geehrter Herr X“ nur, wenn neben einem Kontaktwort (Ansprechpartner, Kontakt, Rückfragen an …) genau eine Person mit Anrede steht; sonst „Sehr geehrte Damen und Herren“; Kurz & modern und Aushilfe: „Guten Tag,“. Im LLM-Pfad wird die Anrede vorgegeben und nach der Antwort erzwungen (Brief und Mail).
- Automatische Vorauswahl (Standardeinstellung „Automatisch“): nur aus dem Stellentitel (Titel beginnt mit „Ausbildung“/„Duales Studium“ bzw. enthält Azubi/Auszubildende/„Ausbildung zum/zur/als …“ → Ausbildung; Quereinsteiger → Quereinstieg; Aushilfe/Aushilfskraft/Minijob/geringfügig/450-,538-,556-Euro → Aushilfe), Minijob zusätzlich in den ersten 400 Zeichen der Beschreibung. Sonst Standard. Beschreibungstext sonst bewusst nicht ausgewertet („mit abgeschlossener Ausbildung“ wäre Fehlalarm).
- Profil: neue optionale Felder „Frühester Eintritt“ und „Gehaltsvorstellung“ (`profile_availability`, `profile_salary`).
- UI schlank: **ein** Dropdown „Anschreiben-Variante“ in den Einstellungen (mit „Automatisch“), **ein** Dropdown „Variante“ im Editor (ersetzt die Stil-Chips). Kein weiterer Bildschirm.
- LLM-Prompt: System-Prompt mit DIN 5008, Sie-Form, Anti-Floskel-Liste, festem Aufbau, Mail ≤ 60 Wörter; Nutzer-Prompt mit Variante (Label, Direktive, Wortlimit), Anrede, bereinigten Stellendaten und nur den vorhandenen optionalen Feldern.

### Kompatibilität

Gespeicherte Entwürfe und Einstellungen tragen den Enum-Namen (`Standard`, `Formal`, `Short`). Das alte `Personal` und unbekannte Werte werden zu Standard (`WritingStyle.parse`). Fehlt `letter_style_default`, gilt „Automatisch“. Start mit den echten Daten der Testgeräts ohne Absturz bestätigt.

### Tests

92 Unit-Tests, 0 Fehler (neu: `LetterTemplatesTest` mit rund 20 Fällen für fehlende Felder, „null“-Strings, doppelte Leerzeichen, Anrede, Auto-Variante, Gehalt nur bei Nachfrage, Migration `Personal`; `LlmPromptTest` für Prompt-Inhalt, erzwungene Anrede, leere LLM-Antwort → lokale Vorlage der Variante). Lint: 0 Errors, 24 Warnings (unverändert).

### Gerätetest (Pixel 6a, Testmodus, Screenshots `~/openjobnet-audit/vorlagen/`)

Einstellungen: neue Profilfelder, Dropdown mit sieben Einträgen (Automatisch + sechs), Auswahl wird gespeichert (`letter_style_default`). Editor: Dropdown „Variante“, Wechsel auf Aushilfe / Minijob und „Neu erzeugen“ ergibt den kurzen Text mit „Guten Tag,“ auch bei leerem Profil ohne Lücken. DIN-Vorschau unverändert. Daten danach aus `bak4` zurückgespielt, SHA-256 identisch (drafts `bf56a900…8c853`, documents `4f53cda1…b945`, settings `f0376397…029d`), `demo.flag` entfernt.

### Offen nach Runde 4

1. Eintritt/Gehalt aus dem Jobnet-Lebenslauf vorbelegen (lesend möglich, sofern das Feld dort existiert)?
2. Ansprechpartner-Erkennung ist bewusst konservativ; bei Zweifel neutrale Anrede.
3. „Guten Tag,“ für Kurz & modern und Aushilfe akzeptabel oder lieber immer „Sehr geehrte Damen und Herren“?
4. Initiativbewerbung nicht aufgenommen (Jobnet-Stellen sind immer konkrete Anzeigen).

## Runde 5: PDF-Layouts, DIN 5008 Form A/B und Einstellungen (t192u)

### Vorher

- `DinLetter.kt` kannte drei Vorlagen (Standard, FormB, Compact) mit festen Ablageorten; Form A fehlte, Form B war nur angenähert (Zusatzzone aus 5 × 4,23 mm statt 17,7 mm, kein Informationsblock, keine Folgeseiten-Kopfzeile). Seitenumbruch rein zeilenweise, lange Firmenzeilen wurden abgeschnitten, Foto und Unterschrift gab es nicht.
- Einstellungen: eine lange Seite mit allen Feldern, Vorlagen-Chips in der Mitte.

### Neu: sieben Layouts (`LetterTemplate`, Enum-Namen unverändert bzw. ergänzt)

| Layout (Enum) | Beschreibung |
|---|---|
| DIN 5008 Form B (`DinB`, Standard) | tiefgestelltes Anschriftfeld, Briefkopf 45 mm, Info-Block ab 50 mm, schwarz, Roboto |
| DIN 5008 Form A (`DinA`) | hochgestelltes Anschriftfeld, Briefkopf 27 mm, Info-Block ab 32 mm |
| Modern (`ModernBar`) | getönte Kopfleiste mit Name in Akzentfarbe, Akzentlinie, Anschrift bei 50 mm |
| Klassisch (`ModernCenter`) | zentrierter Kopf in Serif (Noto Serif, OFL), Akzentlinie |
| Minimal (`Minimal`) | kleiner Name oben links, viel Weißraum, 10,5 pt, Zeilenabstand 1,35 |
| Seitenleiste (`Sidebar`) | getönte Spalte links (58 mm) mit Foto (falls vorhanden), Name und Kontaktblock, Datum oben rechts; auf Folgeseiten kleine Namensleiste |
| Kompakt (`Compact`) | schmale Ränder (20/18/16 mm), Absender als eine Zeile, für lange Briefe |

Optional: Akzentfarbe (5 Töne: Graphit, Blau, Grün, Bordeaux, Petrol; Standard Graphit = alter Look) und Schrift (Automatisch/Serifenlos/Serif). Beides wirkt nur auf die eigenen Designs, die DIN-Formen bleiben schwarz. Schriften sind ausschließlich Android-Systemschriften (Roboto: Apache 2.0, Noto Serif: OFL), keine neuen Abhängigkeiten.

### DIN-Konformität (DIN 5008:2020, rein berechnet in `letter/LetterGeometry.kt`, durch `LetterGeometryTest` abgesichert)

| Maß | Form A | Form B |
|---|---|---|
| Briefkopf-Höhe / Anschriftfeld oben | 27 mm | 45 mm |
| Anschriftfeld (B × H) | 85 × 40 mm | 85 × 45 mm |
| Zusatz-/Vermerkzone | 12,7 mm (Rücksendeangabe 8 pt, unterstrichen) | 17,7 mm |
| Anschriftzone | 27,3 mm, bis 6 Zeilen à 4,23 mm | 27,3 mm |
| Info-Block (Datum, Telefon, E-Mail, Anzeige-ID) | ab 32 mm, x = 125 mm, max. 75 mm breit | ab 50 mm, gleiche x/Breite |
| Falzmarken | 87 mm / 192 mm (5 mm lang) | 105 mm / 210 mm |
| Lochmarke | 148,5 mm, 4 mm | 148,5 mm, 4 mm |
| Betreff (ohne „Betreff:“, fett) | 80,46 mm | 98,46 mm (zwei Leerzeilen unter Feld/Info-Block) |
| Rand links / rechts | 25 / 20 mm (Anschriftfeld ab 20 mm, Text ab 25 mm) | wie A |

Das Bezugszeichenzeilen-Feld entfällt seit 2020; das Datum steht im Info-Block. Seitenumbruch (`Paginator`): gierig, Witwen/Waisen (2 Zeilen), Betreff/Anrede bleiben beim Text, Schlussblock (Gruß, Unterschrift, Anlagen) wird nicht getrennt, Platz vor Blöcken entfällt am Seitenanfang. Folgeseiten: Rand oben 25 mm, graue Kopfzeile „Name · Betreff · Seite X von N“, Falz-/Lochmarken auf jeder Seite. Fenster-Eignung: DL/C6/5 mit Form A/B passend zur Fensterlage; C5 ebenfalls (Lochmarke 148,5 mm = Mittelfalz). Das Layout „Seitenleiste“ ist nicht fensterkompatibel.

### Neu: Einstellungsstruktur

Übersicht mit fünf Karten (Titel, Untertitel, Kurzstatus), jede öffnet eine Unterseite; Systemzurück und Pfeil gehen erst zur Übersicht, dann hinaus (`UiState.settingsPage`):

1. **Profil**: Absender, Adresse, Kontakt, Eintritt/Gehalt (auch Basis für den Brief).
2. **Anschreiben**: Textvariante (Dropdown), PDF-Layout (Thumbnail-Karten, 3 pro Zeile, Schemazeichnung per Compose-Canvas), Farbe (Punkte, nur bei eigenen Designs), Schrift (Chips), Button „Vorschau“.
3. **KI zum Schreiben**: LLM-Konfiguration.
4. **Versand**: SMTP und Sammelversand.
5. **App**: Sprache, Hinweise, Darstellung.

Keine Funktion entfernt. Die Vorschau rendert den echten PDF-Pfad mit Beispieldaten, dem gewählten Layout, Akzent, Schrift **und** der gewählten Textvariante (Automatisch → Standard) samt Foto/Unterschrift, falls vorhanden.

### Weitere Änderungen

- Neue Dokumentart `Unterschrift (Bild)` (am Ende des Enums, rückwärtskompatibel); das neueste Dokument dieser Art wird in allen Layouts unter den Gruß gesetzt, das neueste `Foto` erscheint im Layout Seitenleiste. Unterschrift ist aus der Anlagenauswahl ausgeblendet.
- Info-Block und Empfängeranschrift: fehlende Felder entfallen ohne Lücke („Unternehmen“ als Rückfall, Ort wird ergänzt, wenn er in der Firmenzeile fehlt, lange Zeilen werden umbrochen oder verkleinert, nie die Straße gestrichen). Anlagenliste: Überschrift „Anlagen“, ein Dateiname pro Zeile.
- Export (Einzel-PDF, ZIP, Vorschau, Versand) nutzt überall `settings.pdfStyle()` + `letterAssets()`.

### Kompatibilität

Gespeicherte Werte sind Enum-Namen. `LetterTemplate.parse` kennt die alten Schlüssel (Standard/FormB → DinB, Compact → Compact), unbekannte oder fehlende Werte ergeben DinB; Akzent/Schrift fehlen → Graphit/Automatisch. Bestehende Entwürfe sind unverändert (`drafts.json` unberührt) und exportieren mit dem gewählten Layout. Hinweis: Die Layouts „Modern“ und „Klassisch“ (früher `ModernBar`/`ModernCenter` als Chips) sehen jetzt anders aus (Leiste getönt bzw. Serif).

### Tests und Lint

133 Unit-Tests, 0 Fehler (neu: `LetterGeometryTest` Maße in mm/pt für Form A und B, Betreffposition, Ränder, Falz-/Lochmarken, Fenster-Lage; `PaginatorTest` 10 Fälle inkl. Witwen/Waisen, überlange Blöcke, Folgeseiten; `LetterLinesTest` Fallbacks für leere Felder, Info-Block, Schlussblock; `PdfStyleTest` Migration alter Einstellungen, Paletten, Schrift-Auto, sieben Layouts, `DocKind`-Kompatibilität, `sampleJob`). Lint: 0 Errors, 27 Warnings (24 bisherige + 3 Stil-Hinweise „UseKtx“ in `DinLetter.kt`).

### Gerätetest (Pixel 6a, Testmodus `demo.flag`, nur Demo-Daten)

Beispiel-PDFs je Layout (lang = 2 Seiten, kurz, lange Namen; mit Foto und Unterschrift) in `~/openjobnet-audit/pdf/`, PNG-Renderings (pdftoppm, 70 dpi) in `~/openjobnet-audit/pdf/png/`, Einstellungs-Screenshots (nur Demo-Daten) in `~/openjobnet-audit/pdf/ui/`. Zusätzlich Akzent-/Schrift-Varianten (`ModernBar-Bordeaux-Serif`, `Minimal-Teal`, `Sidebar-Green`) und Randfälle (`empty-*` = leeres Profil ohne Foto/Unterschrift, `longname-*` = sehr langer Absendername).

Geprüft: Übersicht und alle fünf Unterseiten, Layoutwahl, Farb- und Schriftwahl, Vorschau (Layout, Akzent, Textvariante „Ausbildung“ korrekt gekoppelt, mit Foto und Unterschrift), Rücksprung Unterseite → Übersicht → Stellenliste, PDF-Vorschau im Editor je Layout. Export über den Android-Speicherdialog: Einzel-PDF ist byte-identisch zur Editor-Vorschau (`pdf/export-test/single-export.pdf`), „Alle als ZIP“ enthält je Entwurf PDF + TXT und `index.csv` (`pdf/export-test/export.zip`); die dabei auf dem Gerät unter Downloads angelegten Testdateien wurden wieder gelöscht (vorhandene Dateien dort unberührt).

Nachgebessert während des Tests: Empfängerblock der eigenen Designs bricht sehr lange Firmenzeilen jetzt bis zu 7 Zeilen um, statt die erste Zeile mit „…“ zu kürzen; Übersichtskarte „App“ ohne doppelte Zeile.

Wiederherstellung: Daten aus `bak5` zurückgespielt, Demo-Dokumente und `demo.flag` entfernt, SHA-256 identisch (drafts `f5b87778…dc11`, documents `4f53cda1…b945`, settings `f0376397…029d`); Start im echten Modus ohne Absturz, Migration bestätigt (gespeichertes Layout „Modern“ bleibt gewählt, Hashes danach unverändert).

### Offen nach Runde 5

1. Sieben Layouts (je Einstellungsseite ein Raster) behalten oder auf fünf reduzieren (z. B. ohne Kompakt und Minimal)?
2. Foto nur im Layout Seitenleiste, Unterschrift in allen Layouts über neue Dokumentart „Unterschrift (Bild)“: so gewünscht?
3. „Ihre Anzeige: Jobnet, ID n“ im Info-Block der DIN-Formen nur, wenn eine ID vorliegt; passt das?
4. Layout „Seitenleiste“ ist nicht fensterumschlagtauglich (Hinweis steht in der App).
5. Kein eigenes C5-Layout; Falzmarken gelten für DL/C6/5 (Z-Falz), bei C5 dient die Lochmarke 148,5 mm als Mittelfalz.
6. Layouts „Modern“ und „Klassisch“ sehen gegenüber früher anders aus (getönte Leiste, Serif).
7. Drei Lint-Stilhinweise „UseKtx“ in `DinLetter.kt` (bewusst nicht per Baseline versteckt).
