package com.novaos.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** State persisted as JSON. Writes are atomic; an unreadable file is set aside instead of overwritten. */
class JsonStore<T : Any>(
    private val file: File,
    private val serializer: KSerializer<T>,
    default: T,
    scope: CoroutineScope,
) {
    private val state = MutableStateFlow(load(default))
    val value: StateFlow<T> = state.asStateFlow()

    init {
        @OptIn(FlowPreview::class)
        state.drop(1).debounce(200).onEach { save(it) }.launchIn(CoroutineScope(scope.coroutineContext + Dispatchers.IO))
    }

    fun update(change: (T) -> T) = state.update(change)

    fun flush() = save(state.value)

    private fun load(default: T): T {
        if (!file.exists()) return default
        return runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse {
            file.renameTo(File(file.path + ".broken"))
            default
        }
    }

    @Synchronized
    private fun save(value: T) {
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.path + ".tmp")
            temp.writeText(json.encodeToString(serializer, value))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { EventLog.error("Pamięć", "Nie zapisano ${file.name}: ${it.message}") }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    }
}
