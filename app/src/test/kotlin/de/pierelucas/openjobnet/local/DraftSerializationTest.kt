package de.pierelucas.openjobnet.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftSerializationTest {
    @Test
    fun roundTripsDraftWithJobAndStatus() {
        val draft = CoverDraft(
            id = "d1",
            kind = DraftKind.Application,
            job = JobSnapshot(
                id = 42,
                title = "Erzieher",
                company = "Kita",
                location = "Minden",
                link = "https://example.org/job",
                description = "Beschreibung",
            ),
            recipient = "karriere@kita.de",
            subject = "Bewerbung als Erzieher",
            letterText = "Sehr geehrte Damen und Herren,",
            mailText = "Anbei meine Bewerbung.",
            status = DraftStatus.Draft,
            attachmentIds = listOf("cv1", "zeugnis1"),
        )

        val encoded = LocalJson.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(CoverDraft.serializer()),
            listOf(draft),
        )
        val decoded = LocalJson.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(CoverDraft.serializer()),
            encoded,
        ).single()

        assertEquals(draft, decoded)
        assertTrue(decoded.recipient.contains("@"))
        assertEquals(DraftKind.Application, decoded.kind)
        assertEquals(listOf("cv1", "zeugnis1"), decoded.attachmentIds)
    }

    @Test
    fun foldsLegacyCvDocumentIdIntoAttachments() {
        val legacy = """
            {
              "id": "d2",
              "kind": "Application",
              "job": {"id": 7},
              "status": "Sent",
              "cvDocumentId": "cv-alt"
            }
        """.trimIndent()

        val draft = LocalJson.decodeFromString(CoverDraft.serializer(), legacy).migrateAttachments()

        assertEquals(listOf("cv-alt"), draft.attachmentIds)
        assertEquals(null, draft.cvDocumentId)
    }

    @Test
    fun migratesDocumentsWithoutCategory() {
        val cv = LocalDocument(
            id = "doc-1",
            name = "Lebenslauf_2026.pdf",
            mime = "application/pdf",
            size = 1024,
        )
        val active = LocalDocument(
            id = "doc-2",
            name = "scan.pdf",
            mime = "application/pdf",
            size = 1024,
        )
        val other = LocalDocument(
            id = "doc-3",
            name = "Zeugnis.pdf",
            mime = "application/pdf",
            size = 1024,
        )

        val migratedCv = DocumentStore.migrateLegacy(cv, activeCvId = "")
        val migratedActive = DocumentStore.migrateLegacy(active, activeCvId = "doc-2")
        val migratedOther = DocumentStore.migrateLegacy(other, activeCvId = "")

        assertEquals(DocCategory.OwnCv, migratedCv.category)
        assertEquals(DocCategory.OwnCv, migratedActive.category)
        assertTrue(migratedActive.includeByDefault)
        assertEquals(DocCategory.Other, migratedOther.category)
        assertEquals(DocKind.Sonstiges, migratedOther.kind)
        assertFalse(migratedOther.includeByDefault)
    }
}
