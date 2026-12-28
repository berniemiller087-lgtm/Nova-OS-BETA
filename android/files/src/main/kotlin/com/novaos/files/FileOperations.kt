package com.novaos.files

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

enum class SortBy(val label: String) { Name("Nazwa"), Date("Data"), Size("Rozmiar"), Type("Typ") }

data class FileEntry(val file: File, val isDirectory: Boolean, val size: Long, val modified: Long) {
    val name: String get() = file.name
    val extension: String get() = file.extension.lowercase()
    val isProgram: Boolean get() = !isDirectory && extension in setOf("exe", "msi")
    val isImage: Boolean get() = !isDirectory && extension in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    val isZip: Boolean get() = !isDirectory && extension == "zip"
    val isText: Boolean get() = !isDirectory && extension in setOf("txt", "log", "ini", "cfg", "md", "json", "xml", "csv", "bat", "reg")
}

fun File.toEntry() = FileEntry(this, isDirectory, if (isDirectory) 0 else length(), lastModified())

object FileOperations {
    suspend fun list(folder: File, showHidden: Boolean, sort: SortBy, descending: Boolean): List<FileEntry> =
        withContext(Dispatchers.IO) {
            val files = folder.listFiles() ?: throw IOException("Brak dostępu do folderu ${folder.name}.")
            sorted(files.filter { showHidden || !it.isHidden }.map(File::toEntry), sort, descending)
        }

    fun sorted(entries: List<FileEntry>, sort: SortBy, descending: Boolean): List<FileEntry> {
        val byName = compareBy<FileEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        val order = when (sort) {
            SortBy.Name -> byName
            SortBy.Date -> compareBy<FileEntry> { it.modified }.then(byName)
            SortBy.Size -> compareBy<FileEntry> { it.size }.then(byName)
            SortBy.Type -> compareBy<FileEntry> { it.extension }.then(byName)
        }
        return entries.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.then(if (descending) order.reversed() else order))
    }

    suspend fun search(root: File, query: String, showHidden: Boolean, limit: Int = 300): List<FileEntry> =
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            root.walkTopDown().onEnter { showHidden || it == root || !it.isHidden }
                .onEach { context.ensureActive() }
                .filter { it != root && it.name.contains(query, ignoreCase = true) && (showHidden || !it.isHidden) }
                .take(limit).map(File::toEntry).toList()
        }

    suspend fun createFolder(parent: File, name: String): File = withContext(Dispatchers.IO) {
        val folder = File(parent, validName(name))
        if (folder.exists()) throw IOException("„${folder.name}” już istnieje.")
        if (!folder.mkdir()) throw IOException("Nie udało się utworzyć folderu.")
        folder
    }

    suspend fun rename(file: File, name: String): File = withContext(Dispatchers.IO) {
        val target = File(file.parentFile, validName(name))
        if (target == file) return@withContext file
        // On case-insensitive storage "a" and "A" are the same file, which is still a valid rename.
        if (target.exists() && !target.name.equals(file.name, ignoreCase = true)) throw IOException("„${target.name}” już istnieje.")
        if (!file.renameTo(target)) throw IOException("Nie udało się zmienić nazwy.")
        target
    }

    suspend fun copy(files: List<File>, folder: File) = withContext(Dispatchers.IO) {
        files.forEach { source ->
            rejectNesting(source, folder)
            val target = freeName(folder, source.name)
            cleaningUp(target) { copyRecursively(source, target) }
        }
    }

    suspend fun move(files: List<File>, folder: File) = withContext(Dispatchers.IO) {
        files.filter { it.parentFile != folder }.forEach { source ->
            rejectNesting(source, folder)
            val target = freeName(folder, source.name)
            if (!source.renameTo(target)) {
                cleaningUp(target) { copyRecursively(source, target) }
                delete(source)
            }
        }
    }

    suspend fun delete(files: List<File>) = withContext(Dispatchers.IO) { files.forEach(::delete) }

    suspend fun zip(files: List<File>, folder: File): File = withContext(Dispatchers.IO) {
        val name = if (files.size == 1) files[0].nameWithoutExtension.ifEmpty { files[0].name } else folder.name.ifEmpty { "Archiwum" }
        val target = freeName(folder, "$name.zip")
        cleaningUp(target) {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                files.forEach { root ->
                    val base = root.parentFile ?: root
                    root.walkTopDown().filter { it != target && !Files.isSymbolicLink(it.toPath()) }.forEach { file ->
                        currentCoroutineContext().ensureActive()
                        val path = file.relativeTo(base).invariantSeparatorsPath
                        zip.putNextEntry(ZipEntry(if (file.isDirectory) "$path/" else path))
                        if (file.isFile) file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        }
        target
    }

    suspend fun unzip(archive: File): File = withContext(Dispatchers.IO) {
        val folder = freeName(archive.parentFile!!, archive.nameWithoutExtension)
        cleaningUp(folder) {
            folder.mkdir()
            ZipFile(archive).use { zip ->
                var written = 0L
                val available = folder.usableSpace
                val buffer = ByteArray(1 shl 16)
                for (entry in zip.entries()) {
                    currentCoroutineContext().ensureActive()
                    val target = File(folder, entry.name.replace('\\', '/'))
                    if (!target.canonicalPath.startsWith(folder.canonicalPath + File.separator)) {
                        throw IOException("Archiwum zawiera niedozwoloną ścieżkę: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                        continue
                    }
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                written += count
                                // Declared sizes can lie, so the limit applies to what is really unpacked.
                                if (written > available - RESERVED_SPACE) throw IOException("Za mało miejsca na rozpakowanie archiwum.")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
        }
        folder
    }

    fun freeName(folder: File, name: String): File {
        val first = File(folder, name)
        if (!first.exists()) return first
        val suffix = first.extension.let { if (it.isEmpty() || first.isDirectory) "" else ".$it" }
        val base = name.removeSuffix(suffix)
        return generateSequence(2) { it + 1 }.map { File(folder, "$base ($it)$suffix") }.first { !it.exists() }
    }

    fun validName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") throw IOException("Podaj nazwę.")
        if (trimmed.any { it in "/\\:*?\"<>|" || it.code < 32 }) throw IOException("Nazwa nie może zawierać znaków / \\ : * ? \" < > |")
        if (trimmed.toByteArray().size > 255) throw IOException("Nazwa jest za długa.")
        return trimmed
    }

    private fun rejectNesting(source: File, folder: File) {
        if (source.isDirectory && "${folder.canonicalPath}/".startsWith("${source.canonicalPath}/")) {
            throw IOException("Nie można umieścić folderu „${source.name}” w nim samym.")
        }
    }

    private suspend fun copyRecursively(source: File, target: File) {
        currentCoroutineContext().ensureActive()
        if (source.isDirectory) {
            if (!target.mkdirs()) throw IOException("Nie udało się utworzyć ${target.name}.")
            val children = source.listFiles() ?: throw IOException("Brak dostępu do ${source.name}.")
            children.forEach { copyRecursively(it, File(target, it.name)) }
        } else {
            source.copyTo(target)
        }
        target.setLastModified(source.lastModified())
    }

    private fun delete(file: File) {
        val path = file.toPath()
        if (file.isDirectory && !Files.isSymbolicLink(path)) file.listFiles()?.forEach(::delete)
        Files.deleteIfExists(path)
    }

    /** Removes the half-written [target] when the work fails or is cancelled. */
    private suspend fun cleaningUp(target: File, work: suspend () -> Unit) {
        var finished = false
        try {
            work()
            finished = true
        } finally {
            if (!finished) runCatching { delete(target) }
        }
    }

    private const val RESERVED_SPACE = 200_000_000L
}
