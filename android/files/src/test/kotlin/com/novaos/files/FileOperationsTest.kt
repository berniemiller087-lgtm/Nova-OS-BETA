package com.novaos.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileOperationsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun file(path: String, text: String = path) =
        File(temp.root, path).apply { parentFile?.mkdirs(); writeText(text) }

    @Test fun copiesWithFreeNames() = runBlocking {
        val source = file("a.tar.txt")
        FileOperations.copy(listOf(source, source), temp.root)
        assertEquals(setOf("a.tar.txt", "a.tar (2).txt", "a.tar (3).txt"), temp.root.list()!!.toSet())
    }

    @Test fun refusesFolderInsideItself() {
        file("one/x")
        val one = File(temp.root, "one")
        val inner = File(one, "inner").apply { mkdir() }
        assertThrows(IOException::class.java) { runBlocking { FileOperations.copy(listOf(one), inner) } }
        assertThrows(IOException::class.java) { runBlocking { FileOperations.move(listOf(one), one) } }
        assertTrue(File(one, "x").exists())
    }

    @Test fun movesAndKeepsContents() = runBlocking {
        file("one/deep/x", "data")
        val target = temp.newFolder("two")
        FileOperations.move(listOf(File(temp.root, "one")), target)
        assertEquals("data", File(target, "one/deep/x").readText())
        assertFalse(File(temp.root, "one").exists())
    }

    @Test fun zipsAndUnzips() = runBlocking {
        file("dir/a", "1"); file("dir/sub/b", "2")
        val archive = FileOperations.zip(listOf(File(temp.root, "dir")), temp.root)
        val folder = FileOperations.unzip(archive)
        assertEquals("dir (2)", folder.name)
        assertEquals("2", File(folder, "dir/sub/b").readText())
    }

    @Test fun rejectsZipSlipAndCleansUp() {
        val archive = File(temp.root, "bad.zip")
        ZipOutputStream(archive.outputStream()).use { it.putNextEntry(ZipEntry("../evil")); it.write(1); it.closeEntry() }
        assertThrows(IOException::class.java) { runBlocking { FileOperations.unzip(archive) } }
        assertEquals(listOf("bad.zip"), temp.root.list()!!.toList())
        assertFalse(File(temp.root.parentFile, "evil").exists())
    }

    @Test fun validatesNames() {
        listOf("", "  ", "..", "a/b", "a:b").forEach { name ->
            assertThrows(IOException::class.java) { FileOperations.validName(name) }
        }
        assertEquals("ok", FileOperations.validName(" ok "))
    }

    @Test fun sortsFoldersFirst() {
        val entries = listOf(
            FileEntry(File("b"), false, 1, 5), FileEntry(File("Z"), true, 0, 1), FileEntry(File("A"), false, 9, 2),
        )
        assertEquals(listOf("Z", "A", "b"), FileOperations.sorted(entries, SortBy.Name, false).map { it.name })
        assertEquals(listOf("Z", "A", "b"), FileOperations.sorted(entries, SortBy.Size, true).map { it.name })
    }

    @Test fun findsNestedFiles() = runBlocking {
        file("x/Setup.exe"); file("x/readme")
        assertEquals(listOf("Setup.exe"), FileOperations.search(temp.root, "setup", false).map { it.name })
    }
}
