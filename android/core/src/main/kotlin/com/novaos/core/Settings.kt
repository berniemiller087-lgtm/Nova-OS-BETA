package com.novaos.core

import kotlinx.serialization.Serializable

enum class ThemeMode { System, Light, Dark }
enum class PointerMode { Direct, Touchpad }
enum class CpuProfile { Balanced, Fast, Stable }
enum class RenderSize(val pixels: Pair<Int, Int>?) {
    Auto(null),
    Low(960 to 540),
    Medium(1280 to 720),
    High(1600 to 900),
}

@Serializable
data class DesktopIcon(val target: String, val column: Int, val row: Int)

@Serializable
data class SavedWindow(
    val app: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val maximized: Boolean = false,
    val minimized: Boolean = false,
)

@Serializable
data class NovaSettings(
    val theme: ThemeMode = ThemeMode.System,
    val accent: Int = 0,
    val interfaceScale: Float = 1f,
    val reduceMotion: Boolean = false,
    val showClockWidget: Boolean = true,
    val showSystemWidget: Boolean = true,
    val showRecentWidget: Boolean = true,
    val icons: List<DesktopIcon> = defaultIcons,
    val dock: List<String> = listOf("app:files", "app:monitor", "app:settings"),
    val dockSize: Float = 1f,
    val dockAutoHide: Boolean = false,
    val snapEnabled: Boolean = true,
    val restoreWindows: Boolean = true,
    val windows: List<SavedWindow> = emptyList(),
    val keepScreenOn: Boolean = false,
    val renderSize: RenderSize = RenderSize.Auto,
    val pointerMode: PointerMode = PointerMode.Direct,
    val pointerSpeed: Float = 1.4f,
    val showHiddenFiles: Boolean = false,
    val showExtensions: Boolean = true,
    val filesGrid: Boolean = true,
    val favorites: List<String> = emptyList(),
    val recentFiles: List<String> = emptyList(),
    val cpuProfile: CpuProfile = CpuProfile.Balanced,
    val prepareInBackground: Boolean = true,
    val thermalLimit: Boolean = true,
    val cacheLimitMb: Int = 1024,
    val doNotDisturb: Boolean = false,
)

val defaultIcons = listOf(
    DesktopIcon("app:files", 0, 0),
    DesktopIcon("app:settings", 0, 1),
    DesktopIcon("app:monitor", 0, 2),
)

fun NovaSettings.withRecentFile(path: String): NovaSettings =
    copy(recentFiles = (listOf(path) + (recentFiles - path)).take(20))

fun NovaSettings.toggleFavorite(path: String): NovaSettings =
    copy(favorites = if (path in favorites) favorites - path else favorites + path)

fun NovaSettings.togglePinned(target: String): NovaSettings =
    copy(dock = if (target in dock) dock - target else dock + target)

fun NovaSettings.moveInDock(from: Int, to: Int): NovaSettings {
    if (from !in dock.indices || to !in dock.indices || from == to) return this
    return copy(dock = dock.toMutableList().apply { add(to, removeAt(from)) })
}

/** Moves an icon; an icon already in that cell trades places with it. */
fun NovaSettings.moveIcon(target: String, column: Int, row: Int): NovaSettings {
    val moved = icons.firstOrNull { it.target == target } ?: return this
    return copy(
        icons = icons.map {
            when {
                it.target == target -> it.copy(column = column, row = row)
                it.column == column && it.row == row -> it.copy(column = moved.column, row = moved.row)
                else -> it
            }
        },
    )
}

fun NovaSettings.addIcon(target: String, rows: Int = 5): NovaSettings {
    if (icons.any { it.target == target }) return this
    val taken = icons.map { it.column to it.row }.toSet()
    val cell = generateSequence(0) { it + 1 }.map { it / rows to it % rows }.first { it !in taken }
    return copy(icons = icons + DesktopIcon(target, cell.first, cell.second))
}

fun NovaSettings.removeIcon(target: String): NovaSettings = copy(icons = icons.filterNot { it.target == target })
