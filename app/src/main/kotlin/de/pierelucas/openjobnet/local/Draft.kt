package de.pierelucas.openjobnet.local

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class DraftKind { Application, Letter }

@Serializable
enum class DraftStatus { Draft, Sent, Failed }

/** Synthetic attachment: rendered from the Jobnet resume editor, never uploaded as a file. */
const val JOBNET_CV_ID = "jobnet-cv"

@Serializable
enum class DocCategory { JobnetCv, OwnCv, Other }

@Serializable
enum class DocKind(val label: String) {
    Zeugnis("Zeugnis"),
    Zertifikat("Zertifikat"),
    Foto("Bewerbungsfoto"),
    Arbeitsprobe("Arbeitsprobe"),
    Sonstiges("Sonstiges"),
}

@Serializable
data class JobSnapshot(
    val id: Int = 0,
    val title: String = "",
    val company: String = "",
    val location: String = "",
    val link: String = "",
    val description: String = "",
)

@Serializable
data class CoverDraft(
    val id: String,
    val kind: DraftKind = DraftKind.Application,
    val job: JobSnapshot,
    val recipient: String = "",
    val subject: String = "",
    val letterText: String = "",
    val mailText: String = "",
    val style: String = "Standard",
    val status: DraftStatus = DraftStatus.Draft,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val sentAt: Long? = null,
    val error: String? = null,
    val attachmentIds: List<String> = emptyList(),
    /** Old single-CV field. Read once, then folded into [attachmentIds]. */
    val cvDocumentId: String? = null,
) {
    val isSent: Boolean get() = status == DraftStatus.Sent
}

/** Folds the pre-category draft format into the ordered attachment list. */
fun CoverDraft.migrateAttachments(): CoverDraft =
    if (attachmentIds.isEmpty() && !cvDocumentId.isNullOrBlank()) {
        copy(attachmentIds = listOf(cvDocumentId), cvDocumentId = null)
    } else if (cvDocumentId != null) {
        copy(cvDocumentId = null)
    } else {
        this
    }

@Serializable
data class LocalDocument(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val uploadedToJobnet: Boolean = false,
    val category: DocCategory = DocCategory.Other,
    val kind: DocKind = DocKind.Sonstiges,
    val includeByDefault: Boolean = false,
)

internal val LocalJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    explicitNulls = false
}
