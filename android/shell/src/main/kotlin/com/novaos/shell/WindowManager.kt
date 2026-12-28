package com.novaos.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.novaos.core.SavedWindow

enum class Snap { Full, Left, Right, TopLeft, TopRight, BottomLeft, BottomRight }

class NovaWindow(val id: Int, val app: String, title: String, bounds: Rect) {
    var title by mutableStateOf(title)
    var bounds by mutableStateOf(bounds)
    var snap by mutableStateOf<Snap?>(null)
    var minimized by mutableStateOf(false)
}

/** Window state in dp, relative to the area windows may use. The last window in the list is on top. */
class WindowManager {
    val windows = mutableStateListOf<NovaWindow>()
    var area by mutableStateOf(Size.Zero)
        private set
    var snapPreview by mutableStateOf<Snap?>(null)
        private set

    private var nextId = 1
    val focused: NovaWindow? get() = windows.lastOrNull { !it.minimized }

    fun resizeArea(size: Size) {
        if (size == area) return
        area = size
        windows.forEach { it.bounds = fit(it.bounds) }
    }

    fun open(app: String, title: String, single: Boolean = true): NovaWindow {
        if (single) windows.firstOrNull { it.app == app }?.let { focus(it); return it }
        val compact = area.width < COMPACT
        val size = Size((area.width * 0.72f).coerceIn(MIN_WIDTH, 860f), (area.height * 0.78f).coerceIn(MIN_HEIGHT, 620f))
        val step = windows.size % 5 * 24f
        val origin = Offset((area.width - size.width) / 2 + step - 48, (area.height - size.height) / 2 + step - 48)
        val window = NovaWindow(nextId++, app, title, fit(Rect(origin, size)))
        if (compact) window.snap = Snap.Full
        windows += window
        return window
    }

    fun focus(window: NovaWindow) {
        window.minimized = false
        if (windows.lastOrNull() !== window && windows.remove(window)) windows += window
    }

    fun close(window: NovaWindow) { windows.remove(window) }

    fun minimize(window: NovaWindow) { window.minimized = true }

    fun toggleMaximized(window: NovaWindow) { window.snap = if (window.snap == null) Snap.Full else null }

    /** Dock behaviour: bring to front, or put away when it is already in front. */
    fun activate(window: NovaWindow) = if (focused === window) minimize(window) else focus(window)

    /** Alt+Tab: the window that was used longest ago comes to the front. */
    fun cycle() { windows.firstOrNull()?.let(::focus) }

    fun frame(window: NovaWindow): Rect = window.snap?.let(::snapRect) ?: window.bounds

    fun drag(window: NovaWindow, delta: Offset, pointer: Offset, snapping: Boolean) {
        if (window.snap != null) {
            val size = window.bounds.size
            val frame = frame(window)
            val share = if (frame.width > 0) ((pointer.x - frame.left) / frame.width).coerceIn(0f, 1f) else 0.5f
            window.snap = null
            window.bounds = Rect(Offset(pointer.x - size.width * share, frame.top), size)
        }
        window.bounds = keepReachable(window.bounds.translate(delta))
        snapPreview = if (snapping) snapAt(pointer) else null
    }

    fun endDrag(window: NovaWindow) {
        window.snap = snapPreview
        snapPreview = null
    }

    fun resize(window: NovaWindow, delta: Offset) {
        val from = frame(window)
        window.snap = null
        window.bounds = Rect(
            from.topLeft,
            Size(
                (from.width + delta.x).coerceIn(minWidth, maxOf(minWidth, area.width - from.left)),
                (from.height + delta.y).coerceIn(minHeight, maxOf(minHeight, area.height - from.top)),
            ),
        )
    }

    fun snapRect(snap: Snap): Rect {
        val halfWidth = area.width / 2
        val halfHeight = area.height / 2
        return when (snap) {
            Snap.Full -> Rect(Offset.Zero, area)
            Snap.Left -> Rect(0f, 0f, halfWidth, area.height)
            Snap.Right -> Rect(halfWidth, 0f, area.width, area.height)
            Snap.TopLeft -> Rect(0f, 0f, halfWidth, halfHeight)
            Snap.TopRight -> Rect(halfWidth, 0f, area.width, halfHeight)
            Snap.BottomLeft -> Rect(0f, halfHeight, halfWidth, area.height)
            Snap.BottomRight -> Rect(halfWidth, halfHeight, area.width, area.height)
        }
    }

    private fun snapAt(pointer: Offset): Snap? {
        val top = pointer.y < area.height * 0.25f
        val bottom = pointer.y > area.height * 0.75f
        return when {
            pointer.x < EDGE -> if (top) Snap.TopLeft else if (bottom) Snap.BottomLeft else Snap.Left
            pointer.x > area.width - EDGE -> if (top) Snap.TopRight else if (bottom) Snap.BottomRight else Snap.Right
            pointer.y < EDGE / 2 -> Snap.Full
            else -> null
        }
    }

    private val minWidth get() = minOf(MIN_WIDTH, area.width)
    private val minHeight get() = minOf(MIN_HEIGHT, area.height)

    private fun fit(bounds: Rect): Rect {
        if (area == Size.Zero) return bounds
        val size = Size(
            bounds.width.coerceIn(minWidth, area.width),
            bounds.height.coerceIn(minHeight, area.height),
        )
        return Rect(
            Offset(bounds.left.coerceIn(0f, area.width - size.width), bounds.top.coerceIn(0f, area.height - size.height)),
            size,
        )
    }

    /** A window may hang off the sides but its title bar always stays within reach. */
    private fun keepReachable(bounds: Rect): Rect {
        val left = bounds.left.coerceIn(REACH - bounds.width, maxOf(REACH - bounds.width, area.width - REACH))
        val top = bounds.top.coerceIn(0f, maxOf(0f, area.height - TITLE_BAR))
        return Rect(Offset(left, top), bounds.size)
    }

    fun save(isRestorable: (NovaWindow) -> Boolean): List<SavedWindow> = windows.filter(isRestorable).map {
        SavedWindow(it.app, it.bounds.left, it.bounds.top, it.bounds.width, it.bounds.height, it.snap == Snap.Full, it.minimized)
    }

    fun restore(saved: List<SavedWindow>, title: (String) -> String?) = saved.forEach { item ->
        val name = title(item.app) ?: return@forEach
        val window = NovaWindow(nextId++, item.app, name, fit(Rect(Offset(item.x, item.y), Size(item.width, item.height))))
        window.snap = if (item.maximized) Snap.Full else null
        window.minimized = item.minimized
        windows += window
    }

    companion object {
        const val TITLE_BAR = 44f
        const val COMPACT = 600f
        const val MIN_WIDTH = 320f
        const val MIN_HEIGHT = 220f
        private const val EDGE = 28f
        private const val REACH = 96f
    }
}
