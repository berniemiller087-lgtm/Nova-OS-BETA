package com.novaos.runtime

import android.os.Process as AndroidProcess
import com.novaos.core.CpuProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

enum class SessionPhase(val label: String) {
    Environment("Przygotowywanie środowiska"),
    Display("Uruchamianie ekranu"),
    Program("Uruchamianie programu"),
    Running("Działa"),
    Closing("Zamykanie"),
    Finished("Zakończono"),
    Failed("Błąd"),
}

data class SessionState(
    val phase: SessionPhase = SessionPhase.Environment,
    val exitCode: Int? = null,
    val problem: Diagnosis? = null,
    val memoryKb: Long = 0,
    val cpuPercent: Int = 0,
    val processes: List<ProcessSample> = emptyList(),
)

data class SessionSpec(
    val id: Int,
    val program: WindowsProgram,
    val mode: String,
    val target: String,
    val arguments: List<String>,
    val width: Int,
    val height: Int,
    val cpuProfile: CpuProfile,
    val warm: Boolean,
)

class WindowsSession internal constructor(
    val spec: SessionSpec,
    private val paths: RuntimePaths,
    private val storage: File,
    private val scope: CoroutineScope,
    private val prepare: () -> Unit,
    private val onFirstFrame: (Long) -> Unit,
    private val onEnd: (WindowsSession) -> Unit,
) {
    val socket = File(paths.run, "s${spec.id}.sock")
    val logFile = File(paths.logs, "session-${spec.id % 10}.log")

    private val mutableState = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    private val monitor = ProcessMonitor()
    private val tail = ArrayDeque<String>()
    private val startedAt = System.nanoTime()
    @Volatile private var process: java.lang.Process? = null
    @Volatile private var pid = 0
    @Volatile private var closing = false
    @Volatile private var hostError: String? = null
    private var frameSeen = false

    val isActive: Boolean get() = state.value.phase !in setOf(SessionPhase.Finished, SessionPhase.Failed)

    internal fun start() {
        scope.launch(Dispatchers.IO) {
            val code = try {
                prepare()
                if (closing) 0 else runProcess()
            } catch (error: Exception) {
                hostError = error.message ?: error.javaClass.simpleName
                -1
            }
            finish(code)
        }
    }

    private suspend fun runProcess(): Int {
        listOf(paths.run, paths.logs, paths.dynacache, File(paths.run, "tmp/shm")).forEach { it.mkdirs() }
        setPhase(SessionPhase.Display)
        val started = ProcessBuilder(command()).redirectErrorStream(true).directory(paths.root).apply {
            environment().putAll(hostEnvironment())
        }.start()
        process = started
        pid = pidOf(started)
        started.outputStream.close()
        if (closing) signal(AndroidProcess.SIGNAL_KILL)
        val watcher = scope.launch(Dispatchers.IO) { watch() }
        logFile.bufferedWriter().use { log ->
            started.inputStream.bufferedReader().forEachLine { line ->
                if (tail.size >= TAIL_LINES) tail.removeFirst()
                tail.addLast(line)
                log.appendLine(line)
                if (line.startsWith("NOVA:")) log.flush()
                onLine(line)
            }
        }
        val code = runInterruptible { started.waitFor() }
        watcher.cancel()
        return code
    }

    private fun onLine(line: String) {
        when {
            line == "NOVA:PHASE program-starting" -> setPhase(SessionPhase.Program)
            line.startsWith("NOVA:ERROR ") -> hostError = line.removePrefix("NOVA:ERROR ")
        }
    }

    /** Called when the program has drawn something, which is what the user perceives as "started". */
    fun reportFirstFrame() {
        if (frameSeen) return
        frameSeen = true
        onFirstFrame((System.nanoTime() - startedAt) / 1_000_000)
        setPhase(SessionPhase.Running)
    }

    private suspend fun watch() {
        var ticks = 0L
        var sampledAt = System.nanoTime()
        while (process?.isAlive == true) {
            val samples = monitor.tracedBy(pid)
            val now = System.nanoTime()
            val total = samples.sumOf { it.cpuTicks }
            val seconds = (now - sampledAt) / 1e9
            // /proc reports CPU time in ticks of 10 ms.
            val percent = if (ticks == 0L || seconds <= 0) 0 else ((total - ticks).coerceAtLeast(0) / seconds).toInt()
            ticks = total
            sampledAt = now
            mutableState.update {
                it.copy(memoryKb = samples.sumOf(ProcessSample::memoryKb), cpuPercent = percent, processes = samples)
            }
            if (!frameSeen && (now - startedAt) / 1_000_000_000 > START_TIMEOUT_SECONDS) {
                hostError = "start-timeout"
                kill()
                return
            }
            delay(2_000)
        }
    }

    suspend fun close() {
        if (!isActive) return
        closing = true
        setPhase(SessionPhase.Closing)
        withContext(Dispatchers.IO) {
            monitor.tracedBy(pid).filter { it.name.startsWith("nova-session") || it.name == "bash" }
                .forEach { AndroidProcess.sendSignal(it.pid, 15) }
            val ended = withTimeoutOrNull(8_000) { while (process?.isAlive == true) delay(100) }
            if (ended == null) signal(AndroidProcess.SIGNAL_KILL)
        }
    }

    fun kill() {
        if (hostError == null) closing = true
        signal(AndroidProcess.SIGNAL_KILL)
    }

    private fun signal(signal: Int) {
        if (pid <= 0 || process?.isAlive != true) return
        val children = monitor.tracedBy(pid).map { it.pid }
        AndroidProcess.sendSignal(pid, signal)
        children.forEach { AndroidProcess.sendSignal(it, signal) }
    }

    private fun setPhase(phase: SessionPhase) = mutableState.update { it.copy(phase = phase) }

    private fun finish(code: Int) {
        socket.delete()
        val problem = if (closing) null else Diagnosis.of(code, hostError, tail.toList(), frameSeen)
        mutableState.update {
            it.copy(
                phase = if (problem == null) SessionPhase.Finished else SessionPhase.Failed,
                exitCode = code, problem = problem, memoryKb = 0, cpuPercent = 0, processes = emptyList(),
            )
        }
        onEnd(this)
    }

    private fun command(): List<String> = buildList {
        val rootfs = File(paths.engine, "rootfs")
        add(File(paths.engine, "host/proot").path)
        addAll(listOf("-r", rootfs.path, "-0", "--link2symlink", "--sysvipc", "--kill-on-exit", "-w", "/root"))
        fun bind(from: String, to: String = from) = addAll(listOf("-b", "$from:$to"))
        bind("/dev"); bind("/proc"); bind("/sys")
        bind(File(paths.run, "tmp").path, "/tmp")
        bind(File(paths.run, "tmp/shm").path, "/dev/shm")
        bind(paths.run.path, "/nova")
        bind(paths.dynacache.path, "/dynacache")
        bind(paths.prefix(spec.program.environment).path, "/prefix")
        bind(storage.path, "/sdcard")
        addAll(listOf("/usr/bin/env", "-i"))
        guestEnvironment().forEach { (name, value) -> add("$name=$value") }
        add("/opt/nova/nova-session")
        addAll(spec.arguments)
    }

    private fun guestEnvironment() = buildMap {
        put("WINEPREFIX", "/prefix")
        put("NOVA_DISPLAY", "${20 + spec.id % 1000}")
        put("NOVA_SIZE", "${spec.width}x${spec.height}")
        put("NOVA_SOCKET", "/nova/${socket.name}")
        put("NOVA_MODE", spec.mode)
        put("NOVA_TARGET", spec.target)
        put("TZ", java.util.TimeZone.getDefault().id)
        putAll(cpuSettings(spec.cpuProfile))
    }

    private fun hostEnvironment() = mapOf(
        "LD_LIBRARY_PATH" to File(paths.engine, "host/lib").path,
        "PROOT_LOADER" to File(paths.engine, "host/loader").path,
        "PROOT_LOADER_32" to File(paths.engine, "host/loader32").path,
        "PROOT_TMP_DIR" to paths.cache.path,
    )

    fun logTail(): List<String> = tail.toList()

    companion object {
        private const val TAIL_LINES = 200
        const val START_TIMEOUT_SECONDS = 180L

        internal fun cpuSettings(profile: CpuProfile): Map<String, String> = mapOf(
            "BOX64_DYNACACHE" to "1",
            "BOX64_DYNACACHE_FOLDER" to "/dynacache",
        ) + when (profile) {
            CpuProfile.Balanced -> emptyMap()
            CpuProfile.Fast -> mapOf("BOX64_DYNAREC_BIGBLOCK" to "3", "BOX64_DYNAREC_CALLRET" to "1", "BOX64_DYNAREC_FORWARD" to "1024")
            CpuProfile.Stable -> mapOf(
                "BOX64_DYNAREC_BIGBLOCK" to "0", "BOX64_DYNAREC_STRONGMEM" to "2",
                "BOX64_DYNAREC_SAFEFLAGS" to "2", "BOX64_DYNAREC_FASTNAN" to "0", "BOX64_DYNAREC_FASTROUND" to "0",
            )
        }

        private val PID = Regex("pid=(\\d+)")

        /** Process.pid() is missing from Android's API; its toString() contains the id. */
        internal fun pidOf(process: java.lang.Process): Int =
            PID.find(process.toString())?.groupValues?.get(1)?.toInt() ?: 0
    }
}
