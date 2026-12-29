package com.novaos.runtime

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/** Caches that can always be rebuilt: translated CPU code (Box64 DynaCache) and EXE analyses. */
class CacheManager(paths: RuntimePaths) {
    private val translated = paths.dynacache
    private val analyses = File(paths.cache, "pe")

    @Serializable
    private data class Entry(val path: String, val size: Long, val modified: Long, val info: PeInfo)

    fun inspect(file: File): PeInfo {
        val slot = File(analyses, key(file.path))
        if (slot.exists()) {
            val entry = runCatching { Json.decodeFromString<Entry>(slot.readText()) }.getOrNull()
            if (entry != null && entry.path == file.path && entry.size == file.length() && entry.modified == file.lastModified()) {
                return entry.info
            }
            slot.delete()
        }
        val info = PeInspector.inspect(file)
        runCatching {
            analyses.mkdirs()
            slot.writeText(Json.encodeToString(Entry(file.path, file.length(), file.lastModified(), info)))
        }
        return info
    }

    fun translatedBytes(): Long = size(translated)
    fun analysisBytes(): Long = size(analyses)

    fun clear() {
        deleteTree(translated)
        deleteTree(analyses)
    }

    fun trim(limit: Long) {
        trimOldest(translated, limit)
        trimOldest(analyses, 4L * 1_048_576)
    }

    private fun size(folder: File) = folder.walkTopDown().filter(File::isFile).sumOf(File::length)

    private fun key(path: String) =
        MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
}

internal fun trimOldest(folder: File, limit: Long) {
    val files = folder.walkTopDown().filter(File::isFile).sortedBy(File::lastModified).toList()
    var total = files.sumOf(File::length)
    for (file in files) {
        if (total <= limit) return
        val length = file.length()
        if (file.delete()) total -= length
    }
}
