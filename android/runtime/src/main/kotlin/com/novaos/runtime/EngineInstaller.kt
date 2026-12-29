package com.novaos.runtime

import android.content.Context
import android.system.Os
import com.novaos.core.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable
data class EngineManifest(
    val version: Int,
    val url: String,
    val sha256: String,
    val size: Long,
    val unpackedSize: Long,
    val entries: Int,
    val components: Map<String, String>,
)

sealed interface EngineState {
    data object Missing : EngineState
    data class Working(val step: String, val progress: Float) : EngineState
    data class Ready(val version: Int) : EngineState
    data class Failed(val reason: String) : EngineState
}

/** Installs the engine pack pinned in the APK. Only an archive with the pinned SHA-256 is unpacked. */
class EngineInstaller(context: Context, private val paths: RuntimePaths) {
    val manifest: EngineManifest = Json.decodeFromString(
        context.assets.open("engine-manifest.json").bufferedReader().use { it.readText() },
    )
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(detect())
    val state: StateFlow<EngineState> = mutableState.asStateFlow()

    private fun detect(): EngineState {
        val installed = paths.engineMarker.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull()
        return if (installed == manifest.version) EngineState.Ready(installed) else EngineState.Missing
    }

    suspend fun install(): Boolean = mutex.withLock {
        if (state.value is EngineState.Ready) return true
        withContext(Dispatchers.IO) {
            try {
                val needed = manifest.size + manifest.unpackedSize + 200_000_000L
                if (paths.root.usableSpace < needed) {
                    throw IOException("Potrzeba ${needed / 1_000_000} MB wolnego miejsca, dostępne ${paths.root.usableSpace / 1_000_000} MB.")
                }
                val archive = File(paths.cache, "engine-${manifest.version}.tar.xz")
                download(archive)
                verify(archive)
                unpack(archive)
                archive.delete()
                mutableState.value = EngineState.Ready(manifest.version)
                EventLog.notice("Silnik Windows", "Silnik ${manifest.version} jest gotowy.")
                true
            } catch (cancelled: CancellationException) {
                mutableState.value = EngineState.Missing
                throw cancelled
            } catch (error: Exception) {
                val reason = error.message ?: error.javaClass.simpleName
                mutableState.value = EngineState.Failed(reason)
                EventLog.error("Silnik Windows", "Instalacja nie powiodła się: $reason")
                false
            }
        }
    }

    suspend fun remove() = mutex.withLock {
        withContext(Dispatchers.IO) {
            paths.engineMarker.delete()
            deleteTree(paths.engine)
            mutableState.value = EngineState.Missing
        }
    }

    private suspend fun download(archive: File) {
        archive.parentFile?.mkdirs()
        if (archive.length() > manifest.size) archive.delete()
        if (archive.length() == manifest.size) return
        val connection = URL(manifest.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        val existing = archive.length()
        if (existing > 0) connection.setRequestProperty("Range", "bytes=$existing-")
        try {
            val code = connection.responseCode
            if (code != 200 && code != 206) throw IOException("Serwer odpowiedział kodem $code.")
            var done = if (code == 206) existing else 0L
            FileOutputStream(archive, code == 206).use { output ->
                connection.inputStream.copyWithProgress(output) { count ->
                    done += count
                    if (done > manifest.size) throw IOException("Pobrany plik ma nieprawidłowy rozmiar.")
                    mutableState.value = EngineState.Working("Pobieranie silnika", done.toFloat() / manifest.size)
                }
            }
            if (done != manifest.size) throw IOException("Pobieranie zostało przerwane. Spróbuj ponownie, aby je dokończyć.")
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun verify(archive: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        var done = 0L
        archive.inputStream().use { input ->
            val buffer = ByteArray(1 shl 17)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                done += count
                mutableState.value = EngineState.Working("Sprawdzanie integralności", done.toFloat() / manifest.size)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != manifest.sha256) {
            archive.delete()
            throw IOException("Suma kontrolna silnika się nie zgadza. Plik usunięto.")
        }
    }

    private suspend fun unpack(archive: File) {
        paths.engineMarker.delete()
        val staging = File(paths.root, "engine.new")
        deleteTree(staging)
        var count = 0
        TarArchiveInputStream(XZInputStream(archive.inputStream().buffered(1 shl 17))).use { tar ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = tar.nextEntry ?: break
                val target = safeTarget(staging, entry.name)
                when {
                    entry.isDirectory -> {
                        target.mkdirs()
                        Os.chmod(target.path, 0b111_101_101)
                    }
                    entry.isSymbolicLink -> {
                        target.parentFile?.mkdirs()
                        Os.symlink(entry.linkName, target.path)
                    }
                    entry.isFile -> {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { tar.copyTo(it, 1 shl 16) }
                        Os.chmod(target.path, entry.mode and 0b111_111_111 or 0b110_000_000)
                    }
                    else -> throw IOException("Nieobsługiwany wpis w pakiecie: ${entry.name}")
                }
                count++
                if (count % 50 == 0) {
                    mutableState.value = EngineState.Working("Rozpakowywanie", count.toFloat() / manifest.entries)
                }
            }
        }
        deleteTree(paths.engine)
        if (!staging.renameTo(paths.engine)) throw IOException("Nie udało się włączyć nowego silnika.")
        paths.engineMarker.writeText(manifest.version.toString())
    }

    private suspend fun InputStream.copyWithProgress(output: FileOutputStream, onCount: (Int) -> Unit) = use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            onCount(count)
        }
    }
}

/** Rejects archive entries that would land outside [root]. */
internal fun safeTarget(root: File, name: String): File {
    val parts = name.split('/').filter { it.isNotEmpty() && it != "." }
    if (name.startsWith("/") || ".." in parts) throw IOException("Niedozwolona ścieżka w pakiecie: $name")
    return parts.fold(root) { parent, part -> File(parent, part) }
}

/** Deletes a directory without following symbolic links. */
fun deleteTree(file: File) {
    val path = file.toPath()
    if (java.nio.file.Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
        file.listFiles()?.forEach(::deleteTree)
    }
    java.nio.file.Files.deleteIfExists(path)
}
