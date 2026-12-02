package de.pierelucas.openjobnet.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Single-file JSON store. Small data set, atomic replace, no database dependency. */
class DraftStore(context: Context) {
    private val file = File(context.filesDir, "drafts.json")
    private val mutex = Mutex()

    suspend fun load(): List<CoverDraft> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!file.exists()) return@withLock emptyList()
            runCatching {
                LocalJson.decodeFromString(
                    kotlinx.serialization.builtins.ListSerializer(CoverDraft.serializer()),
                    file.readText(),
                ).map { it.migrateAttachments() }
            }.getOrElse {
                // Keep the unreadable file for manual recovery instead of losing it on the next save.
                runCatching {
                    file.copyTo(File(file.parentFile, file.name + ".corrupt"), overwrite = true)
                }
                emptyList()
            }
        }
    }

    suspend fun save(drafts: List<CoverDraft>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val payload = LocalJson.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(CoverDraft.serializer()),
                drafts,
            )
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(payload)
            if (!temp.renameTo(file)) {
                file.writeText(payload)
                temp.delete()
            }
        }
    }
}
