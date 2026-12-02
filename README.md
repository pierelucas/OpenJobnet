<div align="center">

# OpenJobnet

Stellen lesen, Anschreiben erzeugen, als PDF setzen und selbst versenden.

[![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/10)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![minSdk](https://img.shields.io/badge/minSdk-29-202124)](app/build.gradle.kts)

Deutsch · hell oder dunkel · Akzent Grün oder Blau

</div>

OpenJobnet ist eine Android-App für ein bestehendes Jobnet-Konto. Jobdaten kommen von `https://api.job-server.net/v1/`. Texte, PDFs und der Mailversand entstehen auf dem Gerät. Es gibt keinen Hintergrunddienst und keinen eigenen Server.

---

## Was sie kann

| | |
|---|---|
| **Stellen** | Suche, Filter, Seiten, Entfernung und Datum. Bereits gesendete Bewerbungen sind markiert. |
| **Stellenanzeige** | Die Anzeige öffnet sich in der App, nicht im Browser. |
| **Bewerbungen** | Entwurf, 1-Klick oder alle passenden Stellen. Anschreiben und Bewerbungen sitzen in einem Menü. |
| **Anschreiben** | Fünf Vorlagen, von DIN 5008 Form B bis kompakt. Vorschau vor dem Versand. |
| **Dokumente** | Jobnet-Lebenslauf, eigene Lebensläufe und weitere Anlagen. Auswahl pro Entwurf oder als Standard. |
| **Konto** | Profil, Fragebogen, Notizblock und Nachrichten der Beratung. |

Ohne KI-Schlüssel schreibt die App eine lokale Vorlage. Mit einem OpenAI-kompatiblen, Anthropic- oder Gemini-Zugang formuliert sie den Brief neu. Gesendet wird nur, wenn SMTP eingerichtet ist und die Stelle eine Adresse enthält.

## Ablauf

```text
Jobnet-API  →  Stellenliste  →  Anschreiben  →  PDF  →  SMTP
                     │              │
                     │              └── Anhänge: Lebenslauf, Zeugnisse, eigene Dateien
                     └── bereits beworben: Chip, aus „Auf alle bewerben“ ausgenommen
```

Dateien bleiben im App-Speicher. Tokens, SMTP-Passwort und KI-Schlüssel liegen in verschlüsselten Einstellungen und werden nicht gesichert.

## Bauen

JDK 17 und ein Android-SDK mit `compileSdk` 36.

```bash
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Die Debug-APK liegt unter `app/build/outputs/apk/debug/app-debug.apk`. Sie lässt sich neben der originalen Jobnet-App installieren. Die Paket-ID ist `de.pierelucas.openjobnet`.

Für einen Debug-Lauf ohne Konto:

```bash
adb shell run-as de.pierelucas.openjobnet touch files/demo.flag
```

Die Datei gilt nur im Debug-Build. Löschen stellt den Login wieder her.

## Projekt

| | |
|---|---|
| `app/` | Kotlin, eine Activity, Jetpack Compose |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Schnittstellen und Entscheidungen |
| [BUILD.md](BUILD.md) | Toolchain und Akzeptanz |
| [PLAN.md](PLAN.md) | Funktionsumfang |
| `reference/apk/` | Fremde Jobnet-APK, nur lokal, nicht im Git |

`minSdk` 29, `targetSdk` 36, Version `0.1.0`.
