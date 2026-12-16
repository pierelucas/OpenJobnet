<div align="center">
  <img src="docs/openjobnet-logo.svg" width="80" height="80" alt="OpenJobnet" />

# OpenJobnet

**Bewerbungen auf Android automatisiert vorbereiten und per E-Mail oder Brief verschicken.**

[![APK herunterladen](https://img.shields.io/badge/Android_APK-herunterladen-17634d?style=for-the-badge&logo=android&logoColor=white)](https://github.com/pierelucas/OpenJobnet/releases/latest)
[![Release](https://img.shields.io/github/v/release/pierelucas/OpenJobnet?style=for-the-badge&label=Release&color=21483e)](https://github.com/pierelucas/OpenJobnet/releases/latest)

Android 10+ · Deutsch · [MIT-Lizenz](LICENSE)

[Einrichten](#schnellstart) · [E-Mail](#versand-per-e-mail) · [Brief](#versand-per-brief) · [Datenschutz](#kontaktdaten-und-datenschutz) · [Entwicklung](#entwicklung)

</div>

OpenJobnet erstellt für jede passende Jobnet-Stelle einen Entwurf mit Anschreiben, Begleitmail und deinen ausgewählten Anlagen. **E-Mails kannst du gesammelt über dein Postfach senden. Briefe gibst du nach der Druckvorschau einzeln frei.** LetterXpress übernimmt Druck, Kuvertierung und Postversand innerhalb Deutschlands.

| Entwürfe erstellen | E-Mails auswählen | Brief prüfen |
| :---: | :---: | :---: |
| ![Dialog zur Sammelerstellung mit ausgewähltem Versandweg Brief](docs/screenshots/0.5/entwerfen.webp) | ![Drei ausgewählte E-Mail-Bewerbungen mit der Aktion Senden](docs/screenshots/0.5/mail.webp) | ![Druckvorschau mit Empfänger, Druckoptionen und der ersten von zwei Seiten](docs/screenshots/0.5/vorschau.webp) |

<sub>Aufgenommen auf einem Pixel 6a mit OpenJobnet 0.5.0 und fiktiven Demodaten. Die Bilder lassen sich für die Detailansicht öffnen.</sub>

## Schnellstart

1. **Installieren.** Lade die signierte Datei `OpenJobnet-<Version>.apk` aus dem [neuesten Release](https://github.com/pierelucas/OpenJobnet/releases/latest) herunter. Öffne sie auf deinem Android-Gerät und erlaube bei Bedarf die Installation aus dieser Quelle. Melde dich mit deinem bestehenden Jobnet-Konto an.
2. **Profil ausfüllen.** Hinterlege unter **Einstellungen → Profil** deinen Namen, deine Postanschrift und ein Kurzprofil. Optional ergänzt du Verfügbarkeit und Gehaltswunsch.
3. **Unterlagen auswählen.** Unter **Mehr → Dokumente** legst du Lebenslauf, Zeugnisse und weitere Anlagen ab. Lege eine Standardauswahl fest oder wähle die Dateien für jeden Entwurf einzeln.
4. **Versand einrichten.** Unter **Einstellungen → Versand** verbindest du dein E-Mail-Konto über SMTP, dein LetterXpress-Konto oder beides. Für Entwürfe und die Druckvorschau brauchst du noch kein Versandkonto.
5. **Erste Bewerbung prüfen.** Öffne eine Stelle und tippe auf **Entwurf**. Wähle **E-Mail** oder **Brief**, prüfe Empfänger, Text und Anlagen und öffne die Vorschau.

## Mehrere Bewerbungen vorbereiten

Öffne **Bewerbungen → Entwürfe für alle Stellen erstellen**. Im Dialog siehst du, wie viele der geladenen Stellen infrage kommen. Die App lädt weitere Ergebnisse nach und erstellt die Entwürfe. **Dabei wird nichts versendet.**

| | E-Mail | Brief |
|---|---|---|
| Berücksichtigte Stellen | Aktive Stellen mit E-Mail-Adresse | Alle aktiven Stellen, auch ohne E-Mail oder vollständige Anschrift |
| Empfänger | Adresse aus der Anzeige, manuell änderbar | Adressvorschlag aus der Anzeige oder manuelle Eingabe, Bestätigung erforderlich |
| Unterlagen | Anschreiben als PDF und separate Anhänge | Eine gemeinsame Druckdatei mit Anschreiben und Anlagen |
| Versand | Einzeln, per 1-Klick oder als bestätigter Sammelversand | Einzelfreigabe nach Prüfung von Seiten, Preis und Guthaben |

Von acht aktiven Stellen in der Demo haben sieben eine E-Mail-Adresse. Für eine dieser sieben hast du schon einen E-Mail-Entwurf. Sind alle Stellen noch offen und bisher keine Briefentwürfe vorhanden, erstellt die App **sechs neue E-Mail-Entwürfe** oder **acht Briefentwürfe**.

Die Reiter **E-Mail**, **Brief** und **Anschreiben** zeigen jeweils die Anzahl der Einträge. Filtere Bewerbungen nach **Alle**, **Offen** oder **Gesendet**. Über **Nur Anschreiben** erstellst du ein eigenständiges Schreiben ohne Versandauftrag.

- Die App überspringt Stellen, für die es bereits einen Entwurf auf dem gewählten Versandweg gibt. Du kannst beide Varianten vorbereiten und im Editor den Versandweg wechseln.
- Bereits verschickte Bewerbungen und ungeklärte echte Briefaufträge sperren die Stelle für weitere Sammelentwürfe. Der E-Mail-Sammelversand überspringt solche Briefaufträge ebenfalls.
- Einzelne Anschreiben lassen sich als PDF exportieren. Für mehrere Einträge gibt es einen ZIP-Export mit PDFs, Textdateien und einer Übersicht in `index.csv`.

## Versand per E-Mail

Unter **Einstellungen → Versand → E-Mail · SMTP** trägst du Server, Port, Benutzername, Passwort und Absender ein. Wähle die von deinem Anbieter unterstützte Verschlüsselung **SSL** oder **STARTTLS**. Mit **Testmail** prüfst du die Verbindung.

- **1-Klick bewerben** erstellt nach deiner Bestätigung die Unterlagen und startet den Versand direkt aus der Stellenansicht. Voraussetzung ist eine hinterlegte Empfängeradresse.
- **Einzeln senden** lässt dir Zeit, Anschreiben, Begleitmail und Anhänge vor dem Versand zu bearbeiten.
- **Sammelversand** startet unter **Bewerbungen → E-Mail**. Markiere die gewünschten Einträge und tippe auf **Senden**. Vor der Bestätigung siehst du die Anzahl und die voraussichtliche Wartezeit.

Standardmäßig versendet die App höchstens **20 E-Mails pro Durchgang** mit **30 Sekunden Abstand**. Beide Werte sind einstellbar. Lass die App währenddessen geöffnet. Überzählige Entwürfe bleiben für den nächsten Durchgang erhalten. Einzelsendungen haben keine Wartezeit.

## Versand per Brief

| Postanschrift bestätigen | Druck festlegen | Kontaktdaten auswählen |
| :---: | :---: | :---: |
| ![Briefentwurf mit bestätigter Anschrift und Absender aus dem Profil](docs/screenshots/0.5/brief.webp) | ![Druckoptionen für Farbe, beidseitigen Druck und C4-Umschlag](docs/screenshots/0.5/druck.webp) | ![Schalter für Telefon und E-Mail mit Hinweis zur SMTP-Absenderadresse](docs/screenshots/0.5/kontakt.webp) |

1. **LetterXpress verbinden.** Erstelle den API-Schlüssel in deinem [LetterXpress-Konto](https://www.letterxpress.de/versandwege/api) unter **Funktionen → Zugangsdaten → LXP API**. Speichere Benutzername und Schlüssel unter **Einstellungen → Versand → Briefversand einrichten**. Prüfe Verbindung und Guthaben.
2. **Adresse abgleichen.** Vergleiche Firma, Abteilung, Straße, PLZ und Ort mit der Bewerbungsanschrift in der Anzeige. Der Arbeitsort kann davon abweichen. Bestätige die Adresse im Entwurf.
3. **Druck wählen.** Das Anschreiben verwendet DIN 5008 Form B. Wähle Schwarzweiß oder Farbe, ein- oder beidseitigen Druck und bei Bedarf einen C4-Umschlag. Unterstützt werden A4-PDFs im Hochformat und Bilder. Die Anlagen zusammen und die fertige Druckdatei dürfen jeweils höchstens 12 MB groß sein.
4. **Alle Seiten prüfen.** Blättere in der Druckvorschau durch Anschreiben, Lebenslauf und Anlagen. **Brief prüfen** ruft bei eingerichtetem Konto den Preis und das Guthaben ab. Vor dem Auftrag prüft die App den Preis erneut.

> [!IMPORTANT]
> **Der LetterXpress-Testmodus ist anfangs aktiv.** Ein bestätigter Testauftrag überträgt die vollständige PDF in den Warenkorb des Anbieters. Verwende dafür Beispieldaten. Für den Postversand schaltest du den Testmodus aus und speicherst die Änderung. Erst **Kostenpflichtig senden** erteilt den echten Auftrag.

Öffne die Bewerbung, um den **Status zu aktualisieren**. Eine Stornierung ist innerhalb der ersten 15 Minuten möglich, sofern der Auftrag noch nicht verarbeitet wurde. Das Löschen des lokalen Eintrags storniert keinen Auftrag. Der Status „Verarbeitet“ bestätigt keine Zustellung.

Bei einem Verbindungsabbruch kann der Auftrag bereits vorliegen. Die App wiederholt den kostenpflichtigen Versand nicht automatisch. Aktualisiere den Status und prüfe bei Bedarf die angezeigte Referenz im LetterXpress-Konto.

## Anschreiben und Unterlagen

- **Lokale Vorlagen** funktionieren ohne KI-Konto. Wähle Standard, Sachlich-förmlich, Kurz & modern, Quereinstieg, Ausbildung oder Aushilfe / Minijob. **Automatisch** wählt die Variante anhand des Stellentitels.
- **Optionale KI** formuliert Anschreiben und Begleitmail anhand von Profil, Stelle und Zusatzanweisung. Unterstützt werden OpenAI-kompatible HTTPS-Endpunkte, Anthropic und Gemini. Fällt die eingerichtete KI aus, bleibt der Vorlagentext zur Prüfung im Entwurf. Die Sammelerstellung stoppt, und die betroffene Bewerbung wird nicht automatisch verschickt.
- **Sieben PDF-Layouts** stehen für Anschreiben zur Auswahl. Neben den DIN-Formen A und B gibt es Modern, Klassisch, Minimal, Seitenleiste und Kompakt. Schrift, Akzentfarbe, Foto und Unterschrift lassen sich je nach Layout anpassen.
- **Lebenslauf und Anlagen** kannst du pro Bewerbung zusammenstellen. Nutze den erzeugten Jobnet-Lebenslauf oder importiere eigene Dateien.

## Kontaktdaten und Datenschutz

Unter **Einstellungen → Versand → Meine Kontaktdaten** oder direkt im Entwurf über **Ändern** verbirgst du Telefonnummer und E-Mail-Adresse unabhängig voneinander. Die Auswahl wird sofort gespeichert und gilt für beide Versandwege. Für Antworten per Post sollte deine vollständige Anschrift im Profil stehen.

Die App lässt die gewählten Angaben in Anschreiben, Begleitmail und erzeugtem Jobnet-Lebenslauf weg. Die KI erhält verborgene Profilfelder wie leere Felder. Ein zusätzlicher Filter entfernt typische Hinweise auf fehlende Kontaktdaten. Prüfe vor dem Versand auch Freitexte und selbst importierte Dokumente. Eigene Dateien bleiben unverändert.

> [!NOTE]
> Beim Mailversand kann deine Absenderadresse über SMTP weiterhin sichtbar sein. Wechsle den Absender oder nutze ein separates Konto, wenn du deine private Adresse schützen möchtest.

OpenJobnet speichert Entwürfe und Dokumente lokal. Zugangstoken, SMTP-Passwort, LetterXpress-Zugang und KI-Schlüssel liegen verschlüsselt auf dem Gerät und sind von Sicherung und Gerätewechsel ausgeschlossen. Die App betreibt keinen eigenen Server und keinen Hintergrunddienst.

| Dienst | Welche Daten werden übertragen? |
|---|---|
| Jobnet | Anmeldung, Stellen, Profildaten und Kommunikation mit der Beratung |
| Optionaler KI-Anbieter | Für die Texterstellung ausgewählte Profilangaben, Stelleninformationen und Zusatzanweisung |
| SMTP-Anbieter | Absender, Empfänger, Mailinhalt und ausgewählte Anhänge |
| LetterXpress | Für die Preisabfrage Seitenzahl und Druckoptionen, bei Auftragsfreigabe die vollständige Druckdatei |

## Weitere Jobnet-Funktionen

<details>
<summary>Stellensuche, Profile, Beratung und weitere Screenshots</summary>

| Stellen finden | Bewerbung starten | Layout wählen |
| :---: | :---: | :---: |
| ![Stellenvorschläge mit Suche und Filtern](docs/screenshots/0.5/jobs.webp) | ![Stellendetails mit 1-Klick-Bewerbung und Entwurf](docs/screenshots/0.5/stelle.webp) | ![Auswahl der sieben PDF-Layouts](docs/screenshots/0.5/layouts.webp) |

- **Jobs** bietet persönliche Vorschläge und eine allgemeine Stellensuche. Suche nach Titel, Firma oder Ort, filtere Treffer, öffne Anzeigen in der App und merke Stellen im Notizblock.
- **Mehr** führt zu Jobnet-Profil, Berufsprofil, Einsatzorten, Verfügbarkeit, Fragebogen, Dokumenten und Kontoverwaltung.
- **Postfach und Berater-Chat** bündeln die Kommunikation mit deiner Beratung.
- **Darstellung** unterstützt das Systemdesign, einen hellen oder dunklen Modus sowie Grün oder Blau als Akzentfarbe.

</details>

## Installation und Updates

Die App benötigt Android 10 oder neuer. Die Paket-ID `de.pierelucas.openjobnet` erlaubt die parallele Installation neben der originalen Jobnet-App. Installiere Updates über die bestehende Release-Version, damit lokale Daten erhalten bleiben. Die [Release-Hinweise](https://github.com/pierelucas/OpenJobnet/releases/latest) enthalten den deutschen Changelog, die SHA-256-Prüfsumme der APK und den Fingerabdruck des Signaturzertifikats.

## Entwicklung

Kotlin · Jetpack Compose · Material 3 · JDK 21 · Android SDK 36 · `minSdk 29`

```bash
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Die Debug-APK liegt unter `app/build/outputs/apk/debug/app-debug.apk`.

<details>
<summary>Lokale Demo ohne Jobnet-Konto starten</summary>

Installiere eine Debug-APK mit der Standard-Paket-ID auf einem Testgerät. Setze das Demo-Flag und starte die App neu.

```bash
adb shell run-as de.pierelucas.openjobnet mkdir -p files
adb shell run-as de.pierelucas.openjobnet touch files/demo.flag
adb shell am force-stop de.pierelucas.openjobnet
adb shell am start -n de.pierelucas.openjobnet/.MainActivity
```

Die Demo verwendet lokale Beispieldaten und simuliert den E-Mail-Sammelversand. Sie überträgt keine LetterXpress-Aufträge. Das unterscheidet sie vom Testmodus des Briefdienstes. Entferne das Flag mit `adb shell run-as de.pierelucas.openjobnet rm files/demo.flag` und starte die App neu, um zur Anmeldung zurückzukehren. Release-Builds ignorieren das Flag.

</details>

[Build-Anleitung](BUILD.md) · [Architektur und Schnittstellen](ARCHITECTURE.md) · [MIT-Lizenz](LICENSE)
