package de.pierelucas.openjobnet.ui

import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.api.JobsPage
import de.pierelucas.openjobnet.api.RawRow
import de.pierelucas.openjobnet.api.UserCounts
import de.pierelucas.openjobnet.api.UserSummary
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Temporary UI preview data, active only while files/demo.flag exists. */
object DemoData {
    /** Small pages so "load the rest before generate" is testable in demo mode. */
    const val PAGE_SIZE = 2

    fun jobs(): List<JobModel> = page(0).jobs

    fun allJobs(): List<JobModel> = listOf(
        JobModel(
            id = 101,
            position = "Erzieher (m/w/d)",
            companyName = "Kita Sonnenschein",
            location = "Minden",
            workType = "Vollzeit",
            jobLink = "https://example.org/jobs/101",
            raw = buildJsonObject {
                put("description", "<p>Wir suchen eine erfahrene Kraft für unsere Kita-Gruppe.</p><p>Sie bringen Geduld und Freude an der Arbeit mit Kindern mit.</p>")
                put("contact", buildJsonObject {
                    put("applicationEmail", "karriere@kita-sonnenschein.de")
                })
            },
        ),
        JobModel(
            id = 102,
            position = "Sozialpädagogische Fachkraft",
            companyName = "Lebenshilfe Kreis Minden-Lübbecke",
            location = "Bad Oeynhausen",
            workType = "Teilzeit",
            seen = true,
            raw = buildJsonObject {
                put("description", "Unterstützung von Menschen mit Behinderung im Alltag. Wir bieten flexible Arbeitszeiten.")
                put("email", "bewerbung@lebenshilfe-minden.de")
            },
        ),
        JobModel(
            id = 103,
            position = "Teamleitung Jugendhilfe",
            companyName = "Diakonie Stiftung Salem",
            location = "Minden",
            workType = "Vollzeit",
            raw = buildJsonObject {
                put("description", "Führung eines Teams in der stationären Jugendhilfe. Berufserfahrung erwünscht.")
            },
        ),
        // Extra pages for the generate-all backfill (demo only).
        JobModel(
            id = 104,
            position = "Heilerziehungspflege (m/w/d)",
            companyName = "AWO Kreis Minden-Lübbecke",
            location = "Minden",
            workType = "Vollzeit",
            raw = buildJsonObject {
                put("description", "Begleitung von Menschen mit Behinderung in einer Wohnstätte.")
                put("email", "jobs@awo-minden.de")
            },
        ),
        JobModel(
            id = 105,
            position = "Kinderpfleger (m/w/d)",
            companyName = "Kita Regenbogen",
            location = "Porta Westfalica",
            workType = "Teilzeit",
            raw = buildJsonObject {
                put("description", "Unterstützung der Gruppenleitung in einer Einrichtung mit zwei Gruppen.")
                put("email", "bewerbung@kita-regenbogen.de")
            },
        ),
        JobModel(
            id = 106,
            position = "Sozialarbeiter (m/w/d)",
            companyName = "Caritasverband Minden",
            location = "Minden",
            workType = "Vollzeit",
            raw = buildJsonObject {
                put("description", "Beratung und Begleitung in der allgemeinen Sozialberatung.")
                put("email", "karriere@caritas-minden.de")
            },
        ),
        JobModel(
            id = 107,
            position = "Integrationskraft (m/w/d)",
            companyName = "Lebenshilfe Kreis Minden-Lübbecke",
            location = "Bad Oeynhausen",
            workType = "Teilzeit",
            raw = buildJsonObject {
                put("description", "Unterstützung inklusiver Gruppen in der Kita.")
                put("email", "inklusion@lebenshilfe-minden.de")
            },
        ),
        JobModel(
            id = 108,
            position = "Erziehungshelfer (m/w/d)",
            companyName = "Diakonie Stiftung Salem",
            location = "Petershagen",
            workType = "Vollzeit",
            raw = buildJsonObject {
                put("description", "Ambulante Erziehungshilfe im Familienumfeld.")
                put("email", "personal@diakonie-salem.de")
            },
        ),
    )

    fun page(offset: Int): JobsPage {
        val all = allJobs()
        val start = offset.coerceAtLeast(0)
        val slice = all.drop(start).take(PAGE_SIZE)
        val next = start + slice.size
        return JobsPage(
            jobs = slice,
            count = all.size,
            nextOffset = next.takeIf { slice.isNotEmpty() && next < all.size },
        )
    }

    fun account(): UserSummary = UserSummary(
        name = "Max Mustermann",
        email = "max.mustermann@example.org",
        raw = buildJsonObject {
            put("app", buildJsonObject {
                put("sid", "demo")
                put("title", "Jobnet")
                put("imprint", "Demo-Impressum. Im echten Betrieb steht hier der Impressumstext von Jobnet.")
            })
            put("applicant", buildJsonObject {
                put("firstname", "Max")
                put("lastname", "Mustermann")
                put("email", "max.mustermann@example.org")
                put("location", "Minden")
            })
        },
    )

    fun counts(): UserCounts = UserCounts(
        all = 12,
        lastLogin = 3,
        messagesReceived = 4,
        messagesUnread = 1,
        messagesSent = 6,
        messagesDraft = 1,
        notepad = 5,
        notepadNew = 2,
        chat = 0,
    )

    fun notepad(): List<RawRow> = listOf(
        RawRow(
            id = 9001,
            title = "Erzieher (m/w/d)",
            subtitle = "Kita Sonnenschein · Minden",
            body = "Vollzeit · gemerkt am 28.11.2026",
            raw = buildJsonObject {
                put("id", 9001)
                put("job_id", 101)
                put("position", "Erzieher (m/w/d)")
                put("employer_firmname", "Kita Sonnenschein")
                put("location", "Minden")
                put("work_type", "Vollzeit")
                put("notepad_status_id", 2)
                put("lastdate", "28.11.2026")
                put("documentation", false)
                put("job_active", true)
                put("job_link", "https://example.org/jobs/101")
            },
        ),
        RawRow(
            id = 9002,
            title = "Teamleitung Jugendhilfe",
            subtitle = "Diakonie Stiftung Salem · Minden",
            body = "Vollzeit · Bewerbung vorbereiten",
            raw = buildJsonObject {
                put("id", 9002)
                put("job_id", 103)
                put("position", "Teamleitung Jugendhilfe")
                put("employer_firmname", "Diakonie Stiftung Salem")
                put("location", "Minden")
                put("work_type", "Vollzeit")
                put("notepad_status_id", 1)
                put("lastdate", "25.11.2026")
                put("documentation", true)
                put("job_active", true)
            },
        ),
    )

    fun messages(): List<RawRow> = listOf(
        RawRow(
            id = 7001,
            title = "Ihre Bewerbung bei Kita Sonnenschein",
            subtitle = "Frau Beraterin · 29.11.2026",
            body = "Guten Tag Herr Mustermann, wir haben Ihre Unterlagen erhalten und melden uns in der kommenden Woche.",
            raw = buildJsonObject {
                put("id", 7001)
                put("subject", "Ihre Bewerbung bei Kita Sonnenschein")
                put("sender_name", "Frau Beraterin")
                put("date", "29.11.2026")
                put("body", "Guten Tag Herr Mustermann, wir haben Ihre Unterlagen erhalten und melden uns in der kommenden Woche.")
                put("can_delete", true)
            },
        ),
        RawRow(
            id = 7002,
            title = "Neue Stellen in Ihrem Profil",
            subtitle = "Jobnet Team · 27.11.2026",
            body = "Es gibt drei neue Stellen, die zu Ihrem Profil passen.",
            raw = buildJsonObject {
                put("id", 7002)
                put("subject", "Neue Stellen in Ihrem Profil")
                put("sender_name", "Jobnet Team")
                put("date", "27.11.2026")
                put("body", "Es gibt drei neue Stellen, die zu Ihrem Profil passen.")
                put("can_delete", true)
            },
        ),
    )

    fun resume(): JsonObject = buildJsonObject {
        put("firstname", "Max")
        put("lastname", "Mustermann")
        put("birthdate", "01.01.1990")
        put("address", "Musterweg 1")
        put("plz", "32423")
        put("ort", "Minden")
        put("email", "max.mustermann@example.org")
        put("phone", "0571 123456")
        put("handy", "0170 1234567")
        put("berufswun", "Erzieher")
        put("berufswun_headline", "Erzieher mit 5 Jahren Erfahrung")
        put("einsraum", "Minden und Umgebung")
        put("gehalt", "3.800 €")
        put("zusqual", "Staatlich anerkannter Erzieher, Fortbildung Inklusion")
        put("temporary_work", false)
        put("directcontact", true)
        put("job_placement", true)
        put("availability", buildJsonObject {
            put("date", "01.02.2027")
            put("unit", "date")
            put("value", 1)
        })
    }

    fun questionnaire(): JsonObject = buildJsonObject {
        put("title", "Angaben für die Vermittlung")
        put("intro_text", buildJsonArray {
            add(buildJsonObject {
                put("header", "Warum fragen wir?")
                put("body", "Die Angaben helfen der Beratung, passende Stellen zu finden.")
            })
        })
        put("questions", buildJsonArray {
            add(buildJsonObject {
                put("id", 1)
                put("question", "Welche Arbeitszeit suchen Sie?")
                put("answer_type", 0)
                put("answer_options", buildJsonArray {
                    add(buildJsonObject { put("id", 11); put("answer", "Vollzeit") })
                    add(buildJsonObject { put("id", 12); put("answer", "Teilzeit") })
                    add(buildJsonObject { put("id", 13); put("answer", "Beides möglich") })
                })
            })
            add(buildJsonObject {
                put("id", 2)
                put("question", "Welche Aufgaben möchten Sie übernehmen?")
                put("answer_type", 4)
                put("answer_options", buildJsonArray {
                    add(buildJsonObject { put("id", 21); put("answer", "Gruppenleitung") })
                    add(buildJsonObject { put("id", 22); put("answer", "Elternarbeit") })
                    add(buildJsonObject { put("id", 23); put("answer", "Verwaltung") })
                })
            })
            add(buildJsonObject {
                put("id", 3)
                put("question", "Gibt es weitere Hinweise für die Beratung?")
                put("answer_type", 1)
            })
        })
        put("final_text", buildJsonArray {
            add(JsonPrimitive("Vielen Dank. Die Antworten werden vertraulich behandelt."))
        })
    }

    fun privacy(): String =
        "Demo-Datenschutztext. Im echten Betrieb wird die Datenschutzerklärung von Jobnet geladen. " +
            "Daten werden nur für die Vermittlung genutzt und nicht an Dritte verkauft."
}
