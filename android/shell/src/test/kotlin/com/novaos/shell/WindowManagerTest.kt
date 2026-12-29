package com.novaos.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.novaos.core.NovaSettings
import com.novaos.core.addIcon
import com.novaos.core.moveIcon
import com.novaos.core.moveInDock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowManagerTest {
    private val manager = WindowManager().apply { resizeArea(Size(1000f, 600f)) }

    @Test fun opensOnceAndFocuses() {
        val first = manager.open("a", "A")
        manager.open("b", "B")
        assertSame(first, manager.open("a", "A"))
        assertSame(first, manager.focused)
        assertEquals(2, manager.windows.size)
    }

    @Test fun snapsAtEdgesAndRestoresSize() {
        val window = manager.open("a", "A")
        val size = window.bounds.size
        manager.drag(window, Offset(-10f, 0f), Offset(5f, 300f), snapping = true)
        assertEquals(Snap.Left, manager.snapPreview)
        manager.endDrag(window)
        assertEquals(Rect(0f, 0f, 500f, 600f), manager.frame(window))
        manager.drag(window, Offset(1f, 1f), Offset(300f, 100f), snapping = true)
        assertNull(window.snap)
        assertEquals(size, window.bounds.size)
    }

    @Test fun titleBarStaysReachable() {
        val window = manager.open("a", "A")
        manager.drag(window, Offset(-5000f, 5000f), Offset(500f, 300f), snapping = false)
        assertTrue(window.bounds.right >= 96f)
        assertTrue(window.bounds.top <= 600f - WindowManager.TITLE_BAR)
    }

    @Test fun rotationKeepsWindowsInside() {
        val window = manager.open("a", "A")
        manager.resizeArea(Size(400f, 800f))
        assertTrue(window.bounds.right <= 400f && window.bounds.bottom <= 800f)
        manager.resizeArea(Size(200f, 150f))
        assertTrue(window.bounds.right <= 200f && window.bounds.bottom <= 150f)
    }

    @Test fun cyclesAndMinimizes() {
        val a = manager.open("a", "A")
        val b = manager.open("b", "B")
        manager.cycle()
        assertSame(a, manager.focused)
        manager.activate(a)
        assertTrue(a.minimized)
        assertSame(b, manager.focused)
    }

    @Test fun savesAndRestores() {
        manager.open("a", "A").snap = Snap.Full
        val saved = manager.save { true }
        val other = WindowManager().apply { resizeArea(Size(1000f, 600f)); restore(saved) { "A" } }
        assertEquals(Snap.Full, other.windows.single().snap)
        assertTrue(WindowManager().apply { restore(saved) { null } }.windows.isEmpty())
    }

    @Test fun rearrangesDesktop() {
        val settings = NovaSettings().addIcon("file:/x")
        assertEquals(0 to 3, settings.icons.last().let { it.column to it.row })
        val swapped = settings.moveIcon("app:files", 0, 1)
        assertEquals(0, swapped.icons.first { it.target == "app:settings" }.row)
        assertEquals(listOf("app:monitor", "app:settings", "app:files"), settings.moveInDock(0, 2).dock)
    }
}
