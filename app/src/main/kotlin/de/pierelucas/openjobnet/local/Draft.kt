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
    /** Image of a handwritten signature for the cover letter PDF. Never offered as an attachment. */
    Unterschrift("Unterschrift (Bild)"),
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
    val source: de.pierelucas.openjobnet.api.JobSource = de.pierelucas.openjobnet.api.JobSource.Jobagent,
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
    /**
     * The LLM was configured but failed, so the text is the local template. The draft
     * stays unsent and is left out of the batch send until it is regenerated or edited.
     */
    val templateFallback: Boolean = false,
    /**
     * true: the letter came from the LLM. false: local template (no LLM, or after a failure).
     * null: older files from before this field existed; treated as unknown.
     */
    val usedLlm: Boolean? = null,
    val postal: de.pierelucas.openjobnet.postal.Postal = de.pierelucas.openjobnet.postal.Postal(),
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
