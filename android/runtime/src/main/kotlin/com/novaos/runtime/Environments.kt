package com.novaos.runtime

import android.content.Context
import com.novaos.core.CpuProfile
import com.novaos.core.JsonStore
import com.novaos.core.RenderSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

class RuntimePaths(context: Context) {
    val root: File = context.filesDir
    val cache: File = context.cacheDir
    val engine = File(root, "engine")
    val engineMarker = File(root, "engine.version")
    val environments = File(root, "environments")
    val run = File(root, "run")
    val dynacache = File(root, "dynacache")
    val logs = File(root, "logs")
    val template = File(engine, "prefix-template")

    fun prefix(environment: String) = File(environments, environment)
}

/** A Windows program the user has started at least once, with its own launch configuration. */
@Serializable
data class WindowsProgram(
    val path: String,
    val name: String,
    val environment: String,
    val arguments: String = "",
    val cpuProfile: CpuProfile? = null,
    val renderSize: RenderSize? = null,
    val lastStarted: Long = 0,
    val coldStartMs: Long? = null,
    val warmStartMs: Long? = null,
)

@Serializable
data class ProgramLibrary(val programs: List<WindowsProgram> = emptyList())

class Environments(private val paths: RuntimePaths, scope: CoroutineScope) {
    val library = JsonStore(File(paths.root, "programs.json"), ProgramLibrary.serializer(), ProgramLibrary(), scope)

    fun find(path: String): WindowsProgram? = library.value.value.programs.firstOrNull { it.path == path }

    fun register(file: File): WindowsProgram {
        find(file.path)?.let { return it }
        val program = WindowsProgram(file.path, file.nameWithoutExtension, environmentFor(file))
        library.update { it.copy(programs = it.programs + program) }
        return program
    }

    fun change(path: String, transform: (WindowsProgram) -> WindowsProgram) = library.update { current ->
        current.copy(programs = current.programs.map { if (it.path == path) transform(it) else it })
    }

    /** A program installed inside an environment stays there; anything else gets its own. */
    private fun environmentFor(file: File): String {
        val base = paths.environments.path + "/"
        if (file.path.startsWith(base)) return file.path.removePrefix(base).substringBefore('/')
        val digest = MessageDigest.getInstance("SHA-256").digest(file.path.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun isPrepared(environment: String) = File(paths.prefix(environment), READY).exists()

    fun prepare(environment: String) {
        if (isPrepared(environment)) return
        val target = paths.prefix(environment)
        val staging = File(paths.environments, ".$environment.new")
        deleteTree(staging)
        copyTree(paths.template, staging)
        File(staging, READY).writeText("1")
        deleteTree(target)
        if (!staging.renameTo(target)) throw IOException("Nie udało się utworzyć środowiska programu.")
    }

    /** Resets Windows files and the registry; the user's documents in the environment are kept. */
    fun repair(environment: String) {
        val target = paths.prefix(environment)
        File(target, READY).delete()
        listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp").forEach { name ->
            File(target, name).delete()
            File(paths.template, name).takeIf(File::exists)?.copyTo(File(target, name), overwrite = true)
        }
        deleteTree(File(target, "drive_c/windows"))
        copyTree(File(paths.template, "drive_c/windows"), File(target, "drive_c/windows"))
        File(target, READY).writeText("1")
    }

    fun delete(environment: String) {
        deleteTree(paths.prefix(environment))
        library.update { current -> current.copy(programs = current.programs.filterNot { it.environment == environment }) }
    }

    fun installedPrograms(environment: String): List<File> {
        val drive = File(paths.prefix(environment), "drive_c")
        return listOf("Program Files", "Program Files (x86)").flatMap { folder ->
            File(drive, folder).walkTopDown().maxDepth(4)
                .onEnter { it.name !in STOCK_FOLDERS }
                .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
                .take(100).toList()
        }
    }

    private companion object {
        const val READY = ".nova-ready"
        val STOCK_FOLDERS = setOf("Common Files", "Internet Explorer", "Windows Media Player", "Windows NT")
    }
}

internal fun copyTree(source: File, target: File) {
    val path = source.toPath()
    when {
        Files.isSymbolicLink(path) -> {
            target.parentFile?.mkdirs()
            Files.deleteIfExists(target.toPath())
            Files.createSymbolicLink(target.toPath(), Files.readSymbolicLink(path))
        }
        Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> {
            target.mkdirs()
            source.listFiles()?.forEach { copyTree(it, File(target, it.name)) }
        }
        Files.exists(path) -> {
            target.parentFile?.mkdirs()
            source.copyTo(target, overwrite = true)
            if (source.canExecute()) target.setExecutable(true)
        }
    }
}

/** Maps a phone path to the drive letter it has inside Wine, or null when Windows cannot see it. */
fun windowsPath(file: File, storage: File, prefix: File): String? {
    val path = file.path
    val drive = File(prefix, "drive_c").path
    return when {
        path.startsWith("$drive/") -> "C:\\" + path.removePrefix("$drive/").replace('/', '\\')
        path.startsWith("${storage.path}/") -> "D:\\" + path.removePrefix("${storage.path}/").replace('/', '\\')
        else -> null
    }
}

/** Splits an argument line; double quotes group words. */
fun splitArguments(line: String): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var quoted = false
    var started = false
    for (char in line) {
        when {
            char == '"' -> { quoted = !quoted; started = true }
            char.isWhitespace() && !quoted -> if (started) {
                result += current.toString()
                current.clear()
                started = false
            }
            else -> { current.append(char); started = true }
        }
    }
    if (started) result += current.toString()
    return result
}
