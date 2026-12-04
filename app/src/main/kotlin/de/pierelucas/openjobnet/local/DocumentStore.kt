package de.pierelucas.openjobnet.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import java.io.File
import java.util.UUID

class DocumentStore(context: Context) {
    private val dir = File(context.filesDir, "documents").apply { mkdirs() }
    private val metaFile = File(context.filesDir, "documents.json")
    private val mutex = Mutex()

    /**
     * Loads metadata and migrates files written before categories existed.
     * [activeCvId] is the old single-CV selection and only used for that migration.
     */
    suspend fun load(activeCvId: String = ""): List<LocalDocument> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!metaFile.exists()) return@withLock emptyList()
            val raw = runCatching { metaFile.readText() }.getOrDefault("")
            val documents = runCatching { decode(raw) }.getOrElse {
                // Keep the unreadable file. The next import would otherwise overwrite it
                // and orphan every stored document.
                backupCorrupt()
                emptyList()
            }
            val missing = missingCategoryIds(raw)
            val migrated = documents.map { document ->
                if (document.id in missing) migrateLegacy(document, activeCvId) else document
            }
            // Drop metadata for files removed outside the app, otherwise rows stay forever.
            val existing = migrated.filter { fileFor(it).exists() }
            if (existing != documents) writeMeta(existing)
            existing
        }
    }

    suspend fun import(
        name: String,
        mime: String,
        bytes: ByteArray,
        category: DocCategory = DocCategory.Other,
        kind: DocKind = DocKind.Sonstiges,
        includeByDefault: Boolean = false,
    ): LocalDocument = withContext(Dispatchers.IO) {
        require(bytes.size <= MAX_BYTES) { "Datei ist größer als 15 MB" }
        require(category != DocCategory.JobnetCv) { "Der Jobnet-Lebenslauf ist keine Datei" }
        val id = UUID.randomUUID().toString()
        val safeName = sanitize(name).ifBlank { "dokument" }
        val document = LocalDocument(
            id = id,
            name = safeName,
            mime = mime,
            size = bytes.size.toLong(),
            category = category,
            kind = if (category == DocCategory.Other) kind else DocKind.Sonstiges,
            includeByDefault = includeByDefault,
        )
        mutex.withLock {
            val current = readMeta()
            try {
                fileFor(document).writeBytes(bytes)
                writeMeta(current + document)
            } catch (error: Exception) {
                fileFor(document).delete()
                throw error
            }
        }
        document
    }

    suspend fun delete(document: LocalDocument) = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeMeta(readMeta().filterNot { it.id == document.id })
            fileFor(document).delete()
        }
    }

    suspend fun markUploaded(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeMeta(readMeta().map { if (it.id == id) it.copy(uploadedToJobnet = true) else it })
        }
    }

    suspend fun setIncluded(id: String, included: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeMeta(readMeta().map { if (it.id == id) it.copy(includeByDefault = included) else it })
        }
    }

    fun fileFor(document: LocalDocument): File = File(dir, "${document.id}-${document.name}")

    fun bytesFor(document: LocalDocument): ByteArray? =
        fileFor(document).takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }

    private fun decode(raw: String): List<LocalDocument> = LocalJson.decodeFromString(
        kotlinx.serialization.builtins.ListSerializer(LocalDocument.serializer()),
        raw,
    )

    private fun missingCategoryIds(raw: String): Set<String> = runCatching {
        LocalJson.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            if ("category" in obj) return@mapNotNull null
            (obj["id"] as? JsonPrimitive)?.content
        }.toSet()
    }.getOrDefault(emptySet())

    private fun readMeta(): List<LocalDocument> {
        if (!metaFile.exists()) return emptyList()
        return runCatching { decode(metaFile.readText()) }.getOrElse {
            backupCorrupt()
            emptyList()
        }
    }

    private fun backupCorrupt() {
        runCatching {
            val backup = File(metaFile.parentFile, metaFile.name + ".corrupt")
            if (!backup.exists()) metaFile.copyTo(backup)
        }
    }

    private fun writeMeta(list: List<LocalDocument>) {
        val temp = File(metaFile.parentFile, metaFile.name + ".tmp")
        temp.writeText(
            LocalJson.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(LocalDocument.serializer()),
                list,
            ),
        )
        if (!temp.renameTo(metaFile)) {
            metaFile.writeText(temp.readText())
            temp.delete()
        }
    }

    /** Letters incl. Umlaute stay readable: the name is the attachment name the employer sees. */
    private fun sanitize(name: String): String = sanitizeName(name)

    companion object {
        const val MAX_BYTES = 15 * 1024 * 1024

        fun sanitizeName(name: String): String =
            name.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^\\p{L}\\p{N}._ ()-]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '.')
                .take(80)

        /** Pure migration used by [load] and the unit tests. */
        fun migrateLegacy(document: LocalDocument, activeCvId: String): LocalDocument {
            val looksLikeCv = document.name.contains("lebenslauf", ignoreCase = true) ||
                Regex("(?i)(^|[^a-z])cv([^a-z]|$)").containsMatchIn(document.name)
            val isOldActiveCv = activeCvId.isNotBlank() && document.id == activeCvId
            return if (looksLikeCv || isOldActiveCv) {
                document.copy(
                    category = DocCategory.OwnCv,
                    kind = DocKind.Sonstiges,
                    includeByDefault = document.includeByDefault || isOldActiveCv,
                )
            } else {
                document.copy(category = DocCategory.Other, kind = DocKind.Sonstiges)
            }
        }
    }
}
