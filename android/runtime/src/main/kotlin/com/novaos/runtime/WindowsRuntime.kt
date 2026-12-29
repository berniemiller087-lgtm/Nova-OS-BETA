package com.novaos.runtime

import android.content.Context
import android.os.Build
import android.os.Environment
import com.novaos.core.CpuProfile
import com.novaos.core.EventLog
import com.novaos.core.NovaSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface LaunchResult {
    data class Started(val session: WindowsSession) : LaunchResult
    data class AlreadyRunning(val session: WindowsSession) : LaunchResult
    data class Refused(val problem: Diagnosis) : LaunchResult
    data object EngineMissing : LaunchResult
}

class WindowsRuntime(context: Context, private val scope: CoroutineScope) {
    val paths = RuntimePaths(context)
    val storage: File = Environment.getExternalStorageDirectory()
    val installer = EngineInstaller(context, paths)
    val environments = Environments(paths, scope)
    val caches = CacheManager(paths)

    val isSupported: Boolean = Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a"

    private val active = MutableStateFlow<List<WindowsSession>>(emptyList())
    val sessions: StateFlow<List<WindowsSession>> = active.asStateFlow()

    private var nextId = (System.currentTimeMillis() / 1000 % 100_000).toInt()

    /** Removes leftovers of a previous run and trims caches. Runs after the desktop is visible. */
    suspend fun prepareInBackground(settings: NovaSettings) = withContext(Dispatchers.IO) {
        if (active.value.isEmpty()) deleteTree(paths.run)
        paths.environments.listFiles { file -> file.name.endsWith(".new") }?.forEach(::deleteTree)
        caches.trim(settings.cacheLimitMb * 1_048_576L)
        if (settings.prepareInBackground && installer.state.value is EngineState.Ready) warmFiles()
    }

    /** Pulls the binaries every launch needs into the page cache, so nothing stays resident. */
    private fun warmFiles() {
        val rootfs = File(paths.engine, "rootfs")
        val buffer = ByteArray(1 shl 18)
        listOf(
            "usr/local/bin/box64", "usr/bin/Xtigervnc", "opt/wine/bin/wine", "opt/wine/bin/wineserver",
            "opt/wine/lib/wine/x86_64-unix/ntdll.so", "opt/wine/lib/wine/x86_64-unix/win32u.so",
            "opt/wine/lib/wine/x86_64-windows/ntdll.dll", "opt/wine/lib/wine/x86_64-windows/kernelbase.dll",
            "opt/wine/lib/wine/x86_64-windows/user32.dll",
        ).map { File(rootfs, it) }.filter(File::isFile).forEach { file ->
            file.inputStream().use { while (it.read(buffer) >= 0) Unit }
        }
    }

    suspend fun launch(file: File, settings: NovaSettings, defaultSize: Pair<Int, Int>): LaunchResult {
        if (!isSupported) return LaunchResult.Refused(
            Diagnosis("To urządzenie nie jest obsługiwane", "Silnik Windows działa tylko na telefonach z procesorem ARM64."),
        )
        val isMsi = file.extension.equals("msi", ignoreCase = true)
        if (!isMsi) refusal(file)?.let { return LaunchResult.Refused(it) }
        if (installer.state.value !is EngineState.Ready) return LaunchResult.EngineMissing

        val program = environments.register(file)
        active.value.firstOrNull { it.isActive && it.spec.program.environment == program.environment }?.let {
            return LaunchResult.AlreadyRunning(it)
        }
        val target = windowsPath(file, storage, paths.prefix(program.environment)) ?: return LaunchResult.Refused(
            Diagnosis("Windows nie widzi tego pliku", "Przenieś go do pamięci telefonu, np. do folderu Pobrane."),
        )
        val size = (program.renderSize ?: settings.renderSize).pixels ?: defaultSize
        val warm = environments.isPrepared(program.environment) && program.coldStartMs != null
        val spec = SessionSpec(
            id = nextId++, program = program, mode = if (isMsi) "msi" else "exe", target = target,
            arguments = splitArguments(program.arguments), width = size.first, height = size.second,
            cpuProfile = program.cpuProfile ?: settings.cpuProfile, warm = warm,
        )
        val session = WindowsSession(
            spec, paths, storage, scope,
            prepare = { environments.prepare(program.environment) },
            onFirstFrame = { ms ->
                EventLog.info(program.name, "Start ${if (warm) "ciepły" else "zimny"}: $ms ms")
                environments.change(program.path) { if (warm) it.copy(warmStartMs = ms) else it.copy(coldStartMs = ms) }
            },
            onEnd = ::ended,
        )
        environments.change(program.path) { it.copy(lastStarted = System.currentTimeMillis()) }
        active.update { it + session }
        session.start()
        return LaunchResult.Started(session)
    }

    private suspend fun refusal(file: File): Diagnosis? = withContext(Dispatchers.IO) {
        val info = try {
            caches.inspect(file)
        } catch (error: Exception) {
            return@withContext Diagnosis("Nie można uruchomić ${file.name}", error.message ?: "Nie udało się odczytać pliku.")
        }
        when {
            info.driver -> Diagnosis("To sterownik Windows", "Sterowniki działają w jądrze Windows, którego Wine nie ma.")
            info.library -> Diagnosis("To biblioteka, nie program", "Uruchom program, który z niej korzysta.")
            info.arch == PeArch.Arm64 || info.arch == PeArch.Other -> Diagnosis(
                "Nieobsługiwana architektura: ${info.arch.label}", "NOVA uruchamia programy x86 i x64.",
            )
            else -> null
        }
    }

    private fun ended(session: WindowsSession) {
        session.state.value.problem?.let { EventLog.error(session.spec.program.name, it.title) }
        active.update { it - session }
    }

    fun closeAll() = active.value.forEach { session -> scope.launch { session.close() } }

    fun effectiveProfile(program: WindowsProgram, settings: NovaSettings): CpuProfile = program.cpuProfile ?: settings.cpuProfile
}
