package com.novaos.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class RuntimeTest {
    @get:Rule val temp = TemporaryFolder()

    private fun pe(machine: Int, plus: Boolean, subsystem: Int, imports: List<String>, dotNet: Boolean = false): File {
        val optionalSize = if (plus) 240 else 224
        val bytes = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        bytes.putShort(0, 0x5A4D).putInt(60, 0x80)
        bytes.putInt(0x80, 0x4550).putShort(0x84, machine.toShort()).putShort(0x86, 1)
        bytes.putShort(0x94, optionalSize.toShort()).putShort(0x96, 0x0002)
        val optional = 0x98
        bytes.putShort(optional, (if (plus) 0x20B else 0x10B).toShort()).putShort(optional + 68, subsystem.toShort())
        val directories = optional + if (plus) 112 else 96
        bytes.putInt(directories + 8, 0x1000)
        if (dotNet) bytes.putInt(directories + 14 * 8, 0x1800)
        val section = optional + optionalSize
        bytes.putInt(section + 8, 0xC00).putInt(section + 12, 0x1000).putInt(section + 16, 0xC00).putInt(section + 20, 0x400)
        imports.forEachIndexed { index, name ->
            bytes.putInt(0x400 + index * 20 + 12, 0x1400 + index * 64)
            name.toByteArray().forEachIndexed { at, byte -> bytes.put(0x800 + index * 64 + at, byte) }
        }
        return temp.newFile().apply { writeBytes(bytes.array()) }
    }

    @Test fun readsArchitectureAndImports() {
        val info = PeInspector.inspect(pe(0x8664, true, 2, listOf("KERNEL32.dll", "d3d11.dll")))
        assertEquals(PeArch.X64, info.arch)
        assertEquals(listOf("d3d11.dll", "kernel32.dll"), info.imports)
        assertEquals(listOf("Direct3D 11"), info.graphics)
        assertFalse(info.console)
    }

    @Test fun readsThirtyTwoBitConsoleDotNet() {
        val info = PeInspector.inspect(pe(0x014C, false, 3, listOf("mscoree.dll"), dotNet = true))
        assertEquals(PeArch.X86, info.arch)
        assertTrue(info.console && info.dotNet)
    }

    @Test fun rejectsBrokenFiles() {
        val text = temp.newFile().apply { writeText("x".repeat(200)) }
        assertThrows(PeFormatException::class.java) { PeInspector.inspect(text) }
        val whole = pe(0x8664, true, 2, listOf("a.dll")).readBytes()
        val headersEnd = 0x98 + 240 + 40
        for (length in 0 until headersEnd) {
            val cut = temp.newFile().apply { writeBytes(whole.copyOf(length)) }
            assertThrows(PeFormatException::class.java) { PeInspector.inspect(cut) }
        }
    }

    @Test fun archiveCannotEscape() {
        val root = temp.root
        assertEquals(File(root, "a/b"), safeTarget(root, "./a/b"))
        assertThrows(IOException::class.java) { safeTarget(root, "a/../../b") }
        assertThrows(IOException::class.java) { safeTarget(root, "/etc/passwd") }
    }

    @Test fun mapsPathsToDrives() {
        val storage = File("/storage/emulated/0")
        val prefix = File("/data/env/one")
        assertEquals("D:\\Download\\a b.exe", windowsPath(File("/storage/emulated/0/Download/a b.exe"), storage, prefix))
        assertEquals("C:\\Program Files\\x.exe", windowsPath(File("/data/env/one/drive_c/Program Files/x.exe"), storage, prefix))
        assertNull(windowsPath(File("/data/other/x.exe"), storage, prefix))
    }

    @Test fun splitsArguments() {
        assertEquals(listOf("-w", "C:\\My Games", "", "x"), splitArguments("  -w \"C:\\My Games\" \"\" x "))
        assertEquals(emptyList<String>(), splitArguments("  "))
    }

    @Test fun copiesAndDeletesWithoutFollowingLinks() {
        val outside = temp.newFolder("outside").also { File(it, "keep").writeText("1") }
        val source = temp.newFolder("source").also { File(it, "file").writeText("2") }
        Files.createSymbolicLink(File(source, "link").toPath(), outside.toPath())
        val target = File(temp.root, "target")
        copyTree(source, target)
        assertTrue(Files.isSymbolicLink(File(target, "link").toPath()))
        deleteTree(target)
        assertFalse(target.exists())
        assertTrue(File(outside, "keep").exists())
    }

    @Test fun trimsOldestFirst() {
        val folder = temp.newFolder("cache")
        (1..4).forEach { File(folder, "$it").apply { writeBytes(ByteArray(100)); setLastModified(it * 10_000L) } }
        trimOldest(folder, 250)
        assertEquals(listOf("3", "4"), folder.list()!!.sorted())
    }

    @Test fun parsesProcessFiles() {
        assertEquals(30L, parseCpuTicks("12 (a (b) c) S 1 2 3 4 5 6 7 8 9 10 11 19 0 0"))
        assertEquals("77", parseStatus("Name:\tx\nTracerPid:\t77\n")["TracerPid"])
    }

    @Test fun explainsFailures() {
        assertNull(Diagnosis.of(0, null, emptyList(), true))
        assertTrue(Diagnosis.of(1, null, listOf("err:module:import_dll Library MSVCP140.dll (which is needed by L\"x\") not found"), false)!!.title.contains("MSVCP140.dll"))
        assertNotNull(Diagnosis.of(137, null, emptyList(), true))
        assertNotNull(Diagnosis.of(0, "start-timeout", emptyList(), false))
    }
}
