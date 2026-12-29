package com.novaos.runtime

import java.io.File

data class ProcessSample(val pid: Int, val name: String, val memoryKb: Long, val cpuTicks: Long)

/** Reads /proc for the engine's own processes. Everything a session starts is traced by its PRoot. */
class ProcessMonitor(private val proc: File = File("/proc")) {

    fun tracedBy(tracer: Int): List<ProcessSample> = proc.listFiles().orEmpty().mapNotNull { folder ->
        val pid = folder.name.toIntOrNull() ?: return@mapNotNull null
        val status = read(File(folder, "status")) ?: return@mapNotNull null
        val fields = parseStatus(status)
        if (fields["TracerPid"]?.toIntOrNull() != tracer) return@mapNotNull null
        ProcessSample(
            pid = pid,
            name = processName(File(folder, "cmdline"), fields["Name"].orEmpty()),
            memoryKb = fields["VmRSS"]?.substringBefore(' ')?.toLongOrNull() ?: 0,
            cpuTicks = read(File(folder, "stat"))?.let(::parseCpuTicks) ?: 0,
        )
    }

    private fun processName(cmdline: File, fallback: String): String {
        val arguments = read(cmdline)?.split('\u0000')?.filter { it.isNotBlank() }.orEmpty()
        val windows = arguments.firstOrNull { it.contains(".exe", ignoreCase = true) }
        return windows?.substringAfterLast('\\')?.substringAfterLast('/') ?: fallback
    }

    private fun read(file: File): String? = runCatching { file.readText() }.getOrNull()
}

internal fun parseStatus(text: String): Map<String, String> =
    text.lineSequence().filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':').trim() }

/** utime + stime. The process name may contain spaces and brackets, so fields are counted after the last ')'. */
internal fun parseCpuTicks(stat: String): Long {
    val fields = stat.substringAfterLast(')').trim().split(' ')
    return (fields.getOrNull(11)?.toLongOrNull() ?: 0) + (fields.getOrNull(12)?.toLongOrNull() ?: 0)
}
