package com.novaos.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

enum class EventLevel { Info, Warning, Error }

data class NovaEvent(val id: Long, val time: Long, val level: EventLevel, val source: String, val text: String)

/** In-memory log shown in Diagnostics; notable entries also appear as NOVA notifications. */
object EventLog {
    private const val LIMIT = 400
    private val ids = AtomicLong()
    private val log = MutableStateFlow<List<NovaEvent>>(emptyList())
    private val pending = MutableStateFlow<List<NovaEvent>>(emptyList())

    val events: StateFlow<List<NovaEvent>> = log.asStateFlow()
    val notifications: StateFlow<List<NovaEvent>> = pending.asStateFlow()

    fun info(source: String, text: String) = add(EventLevel.Info, source, text, notify = false)
    fun notice(source: String, text: String) = add(EventLevel.Info, source, text, notify = true)
    fun warning(source: String, text: String) = add(EventLevel.Warning, source, text, notify = true)
    fun error(source: String, text: String) = add(EventLevel.Error, source, text, notify = true)

    fun dismiss(id: Long) = pending.update { list -> list.filterNot { it.id == id } }
    fun dismissAll() = pending.update { emptyList() }

    private fun add(level: EventLevel, source: String, text: String, notify: Boolean) {
        val event = NovaEvent(ids.incrementAndGet(), System.currentTimeMillis(), level, source, text)
        log.update { (it + event).takeLast(LIMIT) }
        if (notify) pending.update { (listOf(event) + it).take(50) }
    }
}
