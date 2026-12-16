<div align="center">
  <img src="docs/openjobnet-logo.svg" width="96" height="96" alt="OpenJobnet-Logo" />

# OpenJobnet

Stellen lesen, Anschreiben erzeugen, als PDF setzen und selbst versenden.

[![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/10)
[![minSdk](https://img.shields.io/badge/minSdk-29-202124)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Release](https://img.shields.io/github/v/release/pierelucas/OpenJobnet?label=Release&color=1C1F23)](https://github.com/pierelucas/OpenJobnet/releases/latest)
[![Lizenz](https://img.shields.io/badge/Lizenz-MIT-yellow)](LICENSE)

<a href="https://github.com/pierelucas/OpenJobnet/releases/latest"><img src="https://img.shields.io/badge/APK%20herunterladen-neueste%20Version-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="APK herunterladen" /></a>

Deutsch · hell oder dunkel · Akzent Grün oder Blau

</div>

OpenJobnet ist eine Android-App für ein bestehendes Jobnet-Konto. Stellen kommen von `https://api.job-server.net/v1/`. Anschreiben, PDFs und der Mailversand entstehen auf dem Gerät. Es gibt keinen Hintergrunddienst und keinen eigenen Server.

Die Paket-ID `de.pierelucas.openjobnet` lässt sich neben der originalen Jobnet-App installieren.

## Eindrücke

Die Bilder stammen aus dem Debug-Testmodus mit Fantasiedaten (Max Mustermann).

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/01-stellenliste.webp" alt="Stellenliste" />
      <br /><sub>Stellenliste</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/02-stellendetail.webp" alt="Stellendetail" />
      <br /><sub>Stellendetail</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/03-entwurf.webp" alt="Anschreiben-Entwurf" />
      <br /><sub>Anschreiben-Entwurf</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/08-bewerbungen.webp" alt="Bewerbungen" />
      <br /><sub>Bewerbungen</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/04-pdf-form-b.webp" alt="PDF-Vorschau DIN 5008 Form B" />
      <br /><sub>PDF · DIN 5008 Form B</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/05-pdf-modern.webp" alt="PDF-Vorschau Layout Modern" />
      <br /><sub>PDF · Modern</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/06-einstellungen.webp" alt="Einstellungen-Übersicht" />
      <br /><sub>Einstellungen</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/07-layouts.webp" alt="PDF-Layouts in den Einstellungen" />
      <br /><sub>PDF-Layouts</sub>
    </td>
  </tr>
</table>

## Funktionen

| | |
|---|---|
| **Stellen** | Suche nach Titel, Firma und Ort, Filter, Seiten nachladen. Bereits gesendete Bewerbungen sind markiert und fallen bei Sammelaktionen raus. |
| **Stellenanzeige** | Die Anzeige öffnet sich in der App, nicht im Browser. |
| **Bewerbungen** | Die Reiter E-Mail, Brief und Anschreiben zeigen jeweils die Anzahl der Einträge. „Entwürfe für alle Stellen erstellen“ lässt dich vor der Erstellung zwischen E-Mail und Brief wählen. Die App lädt weitere Stellen nach und versendet dabei nichts. |
| **Textvarianten** | Sechs Varianten plus **Automatisch** (nach Stellentitel: Ausbildung, Quereinstieg, Aushilfe/Minijob, sonst Standard). Sachlich-förmlich, Kurz & modern, und die übrigen lassen sich im Editor und in den Einstellungen wählen. |
| **PDF-Layouts** | DIN 5008 Form A (hochgestelltes Anschriftfeld) und Form B (tiefgestellt, Fensterumschlag). Dazu fünf eigene Designs: Modern, Klassisch (Serif), Minimal, Seitenleiste (optional mit Foto) und Kompakt. Optional Akzentfarbe und Schrift; die DIN-Formen bleiben schwarz. Vorschau vor dem Versand. |
| **Dokumente** | Jobnet-Lebenslauf, eigene Lebensläufe und weitere Anlagen, Auswahl pro Entwurf oder als Standard. Unterschrift als Bild und Bewerbungsfoto, falls hinterlegt. |
| **Versand** | Per E-Mail über SMTP oder einzeln als Brief über LetterXpress. E-Mail-Sammelversand mit Abstand (Standard 30 Sekunden) und Obergrenze (Standard 20 je Lauf), beides einstellbar. Export einzeln als PDF oder mehrere als ZIP mit `index.csv`. |
| **KI (optional)** | Ohne Schlüssel gilt die lokale Vorlage. Mit einem OpenAI-kompatiblen, Anthropic- oder Gemini-Zugang (und weiteren HTTPS-Anbietern) formuliert die App den Brief neu. Die Basis-URL muss mit `https://` beginnen. |
| **Konto** | Profil, Fragebogen, Notizblock und Nachrichten der Beratung. |

Die Einstellungen sind in fünf Unterseiten gegliedert: Profil, Anschreiben, KI zum Schreiben, Versand und App.

```text
Jobnet-API  →  Stellenliste  →  Anschreiben  →  PDF  →  SMTP oder LetterXpress
                     │              │
                     │              └── Anhänge: Lebenslauf, Zeugnisse, eigene Dateien
                     └── bereits beworben: Chip, aus Sammelaktionen ausgenommen
```

## Kontaktdaten verbergen

Unter **Einstellungen → Versand → Meine Kontaktdaten** oder direkt im Entwurf über **Ändern** kannst du Telefonnummer und E-Mail-Adresse einzeln verbergen. Die Auswahl wird sofort gespeichert und gilt für alle Bewerbungen per Brief und E-Mail. Deine Profildaten bleiben erhalten.

Die App lässt die gewählten Angaben in Anschreiben, Mailtext und dem erzeugten Jobnet-Lebenslauf weg. Prüfe ältere Freitexte, die PDF-Vorschau und eigene Anhänge vor dem Versand. Die App verändert importierte Dokumente nicht. Für Antworten per Post sollte deine vollständige Anschrift im Profil stehen.

Auch bei ausgeblendeter E-Mail kann der Empfänger deine Absenderadresse über SMTP sehen. Verwende einen anderen Absender oder ein separates Konto, wenn du deine private Adresse schützen möchtest.

## Entwürfe für mehrere Stellen

Für E-Mail berücksichtigt die App aktive Stellen mit E-Mail-Adresse. Für Brief berücksichtigt sie auch Stellen ohne E-Mail und ohne vollständige Postanschrift. Adressvorschläge aus dem Anzeigentext müssen vor dem Versand bestätigt werden.

Pro Stelle und Versandweg legt die Sammelfunktion höchstens einen Entwurf an. So kannst du beide Varianten vorbereiten. Eine gesendete Bewerbung oder ein ungeklärter echter Briefauftrag sperrt die Stelle für weitere Sammelentwürfe. Der E-Mail-Sammelversand überspringt solche Briefaufträge ebenfalls. Briefe gibst du einzeln frei.

## Bewerbung per Brief

1. Im Profil die Absenderadresse ergänzen. Unter **Einstellungen → Versand → Briefversand einrichten** Benutzername und API-Schlüssel aus dem [LetterXpress-Konto](https://www.letterxpress.de/versandwege/api) speichern. Der Testmodus ist anfangs aktiv.
2. Im Bewerbungsentwurf **Brief** wählen und die Anschrift mit der Stellenanzeige abgleichen. Der Arbeitsort kann von der Postanschrift abweichen.
3. Anlagen auswählen und die **Druckvorschau** prüfen. Das Anschreiben verwendet DIN 5008 B. Unterstützt werden A4-PDFs im Hochformat und Bilder. Für Anlagen und Druckdatei gilt jeweils eine Grenze von 12 MB.
4. **Brief prüfen** ruft Preis und Guthaben ab. Im Testmodus lädt die Bestätigung das gesamte PDF in den LetterXpress-Warenkorb hoch. Für Tests nur Beispieldaten verwenden. Die lokale Demo überträgt nichts.
5. Für den echten Versand den Testmodus in den Versandeinstellungen ausschalten und speichern. Erst **Kostenpflichtig senden** beauftragt Druck und Postversand innerhalb Deutschlands.

Den Auftrag im Bewerbungsverlauf öffnen und den Status aktualisieren. Bei unklarer Übermittlung im LetterXpress-Konto nach der angezeigten Referenz suchen. Einen Auftrag nicht doppelt erteilen. Das Löschen eines lokalen Eintrags storniert keinen Auftrag. „Verarbeitet“ bestätigt keinen Zugang beim Empfänger.

## Datenschutz und Sicherheit

Die App speichert Dokumente lokal und überträgt ausgewählte Unterlagen beim Versand. Zugangstoken, SMTP-Passwort, LetterXpress-Zugang und KI-Schlüssel liegen in verschlüsselten Einstellungen (`EncryptedSharedPreferences`), sind von Sicherung und Gerätewechsel ausgeschlossen und stehen nicht in `drafts.json`.

Netzwerkverkehr ist auf HTTPS beschränkt: Cleartext ist systemweit abgeschaltet, LLM-Adressen mit `http://` werden abgewiesen. Die App hat keinen eigenen Server und keinen Hintergrunddienst.

## Installation

1. Unter [Releases](https://github.com/pierelucas/OpenJobnet/releases/latest) die Datei `OpenJobnet-<Version>.apk` herunterladen.
2. Die Datei auf dem Gerät öffnen und die Installation aus dieser Quelle erlauben.
3. Updates installieren sich über die bestehende App, die Daten bleiben erhalten.

Voraussetzung ist Android 10 oder neuer. Die Release-Notes nennen die SHA-256-Prüfsumme der APK und den Fingerprint des Signaturzertifikats (`CN=PiereLucas`).

## Bauen

JDK 21 und ein Android-SDK mit `compileSdk` 36 (`minSdk` 29, `targetSdk` 36).

```bash
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Die Debug-APK liegt unter `app/build/outputs/apk/debug/app-debug.apk`.

## Testmodus

Für einen Debug-Lauf ohne Konto:

```bash
adb shell run-as de.pierelucas.openjobnet touch files/demo.flag
```

Die Datei gilt nur im Debug-Build. Die App startet dann mit lokalen Beispieldaten; Jobnet-Aktionen ohne Sitzung bleiben in der App. Die Datei löschen, um den Login wiederherzustellen. Release-Builds ignorieren das Flag.

## Projekt

| | |
|---|---|
| `app/` | Kotlin, eine Activity, Jetpack Compose |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Schnittstellen und Entscheidungen |
| [BUILD.md](BUILD.md) | Toolchain und Akzeptanz |
| [LICENSE](LICENSE) | MIT-Lizenz |
| `reference/apk/` | Fremde Jobnet-APK, nur lokal, nicht im Git |

## Lizenz

OpenJobnet steht unter der [MIT-Lizenz](LICENSE).
