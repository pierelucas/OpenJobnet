# Allgemeine Jobsuche in OpenJobnet

## Befund und Quellen

- **Original-APK 4.666:** REA verfolgt den Jobagenten bis `GET jobagent/list?type=0` mit Offset und Filter-Map. Beruf, Ort und Arbeitgeber filtern die Jobagent-Liste. Datum und Entfernung sind Sortierungen. In den untersuchten APK-Pfaden fehlt ein eigenständiger Einstieg für die allgemeine Suche. Die Untersuchung war statisch. REA-Evidence: `vb.n` (`ev_c7f177064ea082c0f9da475351ee60e4a0777afde2e3278d0f918eb19c1f9344`), `pl1.i` (`ev_ddaebd4ddb295ad68fc71a350bd8ffe401fbf6914ba485207e950a9e020c1638`).
- **OpenJobnet heute:** `JobnetClient.jobsPage` lädt den Jobagenten. `AppState.visibleJobs` filtert bereits geladene Stellen lokal. `DemoData.page` liefert lokale Beispieldaten bei aktivem Debug-Demo-Modus.
- **Jobnews:** Die [JobZENTRALE Minden-Lübbecke](https://www.arbeit-im-muehlenkreis.de/) bietet als Gast eine Volltextsuche. Das [ausgelieferte JavaScript](https://www.arbeit-im-muehlenkreis.de/js/app.52a81701.js) verwendet die relative API und verweist für Exporte auf `api.job-server.net`. Die Tests unten nutzen den Portal-Host. `sid=mi` bezeichnet den getesteten Portalkontext. Der Bestand umfasst laut Stichprobe auch Stellen außerhalb des Kreises. Abdeckung und Verfügbarkeit anderer Portale sind offen. Eine öffentliche API-Referenz wurde nicht gefunden. [Jobnet beschreibt Schnittstellen als abgestimmte Integrationen](https://jobnet.ag/de/platform-solutions/integrations-interfaces). Technischer Gastzugriff und offizieller Drittclient-Support sind getrennte Fragen.

## Verifizierter Vertrag

```http
GET https://www.arbeit-im-muehlenkreis.de/api/v1/jobnews/form_job_list
    ?sid=mi&jobnews_type=0&fulltext=1&mode=AND&qmode=1&q=Elektriker&page=1&per_page=20
GET https://www.arbeit-im-muehlenkreis.de/api/v1/jobnews/jobinfo
    ?sid=mi&job_id=1057115708
```

- Beide Aufrufe funktionierten ohne Login, Cookies und Authorization. Query-Werte als einzelne URL-Parameter kodieren.
- Suche antwortet mit `amt` (Gesamttreffer), `jobs` (Positionsarrays), `firms` und `profession_filter`. Relevante nullbasierte Indizes je Zeile: `0` Anzeigedatum, `1` ID, `2` Titel, `3` Ort, `4` Firma. Weitere Spalten in V1 ignorieren. Zeile ohne gültige ID oder Titel überspringen, optionale Werte leer tolerieren. Die API liefert bei null Treffern auch `{"message":"keine Jobs"}`. Sonst ist fehlendes oder typfalsches `jobs` bzw. `amt` ein Antwortfehler.
- Ohne `per_page` lieferten „Elektriker“ und „Pflege“ je zehn Zeilen bei 933 bzw. 7.953 Gesamttreffern. Mit `per_page=20` lieferten `page=1` und `page=2` für „Elektriker“ jeweils 20 Zeilen mit unterschiedlichen IDs am Seitenanfang. Werte sind Momentaufnahmen vom 9. Dezember 2026.
- Berufsfacette `location_profession_id=262` reduzierte „Elektriker“ auf 456 Treffer, `idcomp=1666764` auf 19. `GET jobnews/location_query?sid=mi&q=Minden` lieferte u. a. `1206NW31006`. Dieser Ort zusammen mit der Berufsfacette ergab neun Treffer. Die Filter `tmpjob=1`, `recruit=1` und `email_contact=1` werden wie im Webfrontend gesendet. Ohne Suchbegriff lieferte `form_job_list` 55.808 Treffer. Für „Nur geprüfte“ ist kein wirksamer Jobnews-Parameter belegt.
- Detail antwortet mit `date`, `firmname`, `jobinfo`, `location`, `position`. `jobinfo` als HTML behandeln. Die verifizierten Antwortfelder enthalten keinen separaten Anzeigenlink. Der Anzeigenlink kommt aus der im Webfrontend beobachteten Route `/jobnet/ang/showangex.php?sid=mi&jobnews=1&portal=1&idang=<ID>`. Die Stichprobe lieferte dieselbe Anzeige ohne Token.

## Build-Plan

Beide Reiter verwenden dieselbe Stellenansicht und dieselben Bedienabläufe. „Für mich“ bezieht Stellen vom Jobagenten, „Jobsuche“ von Jobnews. Beide nutzen den bestehenden Anmelderahmen der App.

1. **API** – `api/JobnewsClient.kt` mit injizierbarer Basis-URL und OkHttp ohne Cookies oder Jobnet-Authentifizierung. `search(query, filters, page)` und `detail(id)` auf gemeinsame UI-Modelle abbilden. Vor dem Einbau die Filterzuordnung mit echten Abfragen prüfen. Kandidaten aus dem Webfrontend sind `profession_id`, `location_id`, `idcomp` sowie die Antwortfelder `profession_filter` und `firms`. Leere Query für die Ausgangsliste prüfen und Listenmodus (`job_list` oder `form_job_list` ohne Suchbegriff) anhand der Antwort festlegen. Kombinierte Filter und Folgeseite mit derselben Auswahl verifizieren.
2. **State** – Pro Reiter Suchtext, Filter, Treffer, Gesamtzahl, Seitenposition und Fehler getrennt halten. Für Jobnews das bestehende Suchfeld mit Debounce an die API anbinden. Eingabe leeren und Filter zurücksetzen laden wieder Seite 1. Neuere Abfragen brechen ältere ab. Ergebnisse nur für die aktuelle Query und Filterauswahl übernehmen. Nachladen mit denselben Parametern, höchstens ein Request, nach ID deduplizieren. Ende bei leerer oder rein wiederholter Seite oder wenn `page * per_page >= amt`. Fehler lassen geladene Treffer und Retry stehen.
3. **Compose** – In `AppRoot.kt` unter `Route.Jobs` die Reiter **Für mich** (Standard) und **Jobsuche**. In beiden `JobsScreen`, `JobCard`, `JobsFilterDialog` und `JobDetailScreen` wiederverwenden. Gleiche Anordnung für Suchfeld, Filter nach Beruf, Ort und Arbeitgeber, Zurücksetzen, Aktualisieren, Trefferzahl, Liste, leeren Zustand und „Weitere Stellen“. Pro Reiter Eingaben und Scrollposition erhalten. Detail zeigt sofort Listendaten und lädt bereinigten Beschreibungstext nach. Rücknavigation führt zur ursprünglichen Liste.
4. **Aktionen** – Gemeinsame Detailaktionen für Anzeige öffnen, Bewerbung, Entwurf und Brief verwenden. Sichere Anzeigen-URL sowie verfügbare Kontaktdaten aus der Quelle verifizieren. Bestehende Voraussetzungen für Versand und Bestätigung anwenden. Gesehen-Status und Notizblock auch für Jobnews vorsehen. Vor serverseitigen Schreibaktionen den Jobnews-Vertrag und die ID-Zuordnung bestätigen, bei fehlender Unterstützung Status und Merker lokal mit derselben Bedienung speichern. Bewerbungsstatus, Merker und Entwürfe mit Quelle plus Stellen-ID identifizieren. `JobSnapshot` um ein Herkunftsfeld mit Default für alte Entwürfe ergänzen. Die Stapelverarbeitung bleibt an die Jobagent-Liste gebunden.
5. **Abnahme** – MockWebServer prüft kodierte Query, Filter und Folgeseite, fehlende Auth-/Cookie-Header, Positionsarrays, HTTP-/Formatfehler und Detail. State-Tests prüfen veraltete Antworten, Duplikate, Listenende und Retry. Manuell in beiden Reitern Suche und Filter, Aktualisieren, Nachladen, Details, Anzeigenlink, Merker, Gesehen und Bewerbungsaktionen vergleichen. Einen Treffer außerhalb der Profilzuordnung nachweisen. Build mit `./gradlew :app:testDebugUnitTest :app:assembleDebug`.

**Umfang:** Ein Jobnews-Portalkontext, dieselbe Stellenoberfläche und dieselben Einzelstellen-Abläufe. Zusätzliche Portale, ein Gastmodus innerhalb der App und eine Option „nur nicht zugeordnete Stellen“ bleiben eigene Erweiterungen. Eine Stelle darf in beiden Reitern erscheinen.

## Umsetzung und Prüfung

Der Jobnews-Reiter verwendet die gemeinsame Stellenliste, den Filterdialog und die Stellendetails. Notizblock und Gesehen-Status für Jobnews werden lokal gespeichert. Der Jobagent behält seine eigenen Filter und die Stapelverarbeitung. Der Schalter „Nur geprüfte“ ist im Jobagent verfügbar.

`./gradlew :app:assembleDebug :app:testDebugUnitTest` erfolgreich (138 Tests). Auf dem Pixel 6a im Offline-Demo-Modus geprüft: Suchtext und Reiterwechsel, Filterdialog, zweite Seite, zurück zur Trefferliste, Gesehen, Notizblock und Bewerbungsentwurf. Die produktiven Jobnews-Endpunkte wurden separat per HTTP geprüft. Ein Gerätetest mit angemeldetem Jobnet-Konto war nicht möglich.

## Suchpräzision und Bewerbungsdaten

`qmode=1` grenzt die API-Suche auf Stellentitel ein. Bei „Elektriker“ enthielten beide geprüften Seiten mit je 20 Zeilen den Begriff in allen Titeln. Ohne diesen Parameter kamen auf Seite 1 auch Titel wie „Lagerarbeiter“ vor.

Die Anmeldung im Regionalportal wurde mit einem regulären Bewerberkonto geprüft. Bei den Stichproben waren `jobinfo` und die öffentliche Anzeigenleiste auch angemeldet ohne zusätzliche Kontaktfelder. OpenJobnet verwendet ausschließlich die JSON-Antwort für Stellendetails und Kontaktdaten. Verfügbare Bewerbungsadressen erscheinen im Detail und werden in den Entwurf übernommen. Fehlt der Kontakt in der API, führt der Anzeigenlink zum Bewerbungsweg beim Anbieter.
