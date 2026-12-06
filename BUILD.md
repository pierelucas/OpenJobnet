# OpenJobnet Android — Build

Toolchain, Sperren und Akzeptanz. Architektur: [ARCHITECTURE.md](ARCHITECTURE.md). Kein eigener Server, kein Hintergrunddienst. Die APK unter `reference/apk/` dient nur zum Lesen der API-Verträge und liegt nicht im Git.

## Sperren

- Jobnet-HTTP nur über `api.job-server.net`. Chat nur über `wss://chat.job-server.net/`.
- `applicationId` `de.pierelucas.openjobnet`. `minSdk` 29, `compileSdk` 36, `targetSdk` 36.
- Login-JSON exakt `username`, `password`, `type`=`mobile_android`. `encodeDefaults = true`.
- Refresh ist `PUT refresh_token`. Nicht `/authTokens:generate`.
- WebView nur für die Stellenanzeige. Kein erfundener Apply-Pfad.
- Tokens und SMTP-/LLM-Geheimnisse nur in EncryptedSharedPreferences. Backup- und Transferregeln schließen den Store aus.
- Cleartext ist abgeschaltet. LLM-Basis-URLs müssen mit `https://` beginnen.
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

Die App startet dann mit lokalen Beispieldaten (acht Stellen, paginiert). Jobnet-Aktionen ohne Sitzung bleiben in der App und zeigen einen Hinweis. Flag löschen, um den Login zu erzwingen. Release ignoriert die Datei.

## Akzeptanz

- `./gradlew :app:testDebugUnitTest` grün, ohne Netz. MockWebServer prüft Login-Körper, Refresh, `jobagent/list`, 401, Upload-Feld `upload_doc` und Anhangspfad.
- `rg arbeit-im-muehlenkreis app` leer.
- `rg jobnetzwerk.jobnet app` leer.
- Debug-APK installierbar neben `de.jobnetzwerk.jobnet`.
- WebView nur in `WebContentScreen` (Stellenanzeige), Bearer nur an https-Jobnet-Hosts.
