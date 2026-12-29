package com.novaos.runtime

import kotlinx.serialization.Serializable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class PeArch(val label: String) { X86("32-bit (x86)"), X64("64-bit (x64)"), Arm64("ARM64"), Other("nieznana") }

@Serializable
data class PeInfo(
    val arch: PeArch,
    val console: Boolean,
    val driver: Boolean,
    val library: Boolean,
    val dotNet: Boolean,
    val imports: List<String>,
) {
    val graphics: List<String>
        get() = buildList {
            if (imports.any { it.startsWith("d3d12") }) add("Direct3D 12")
            if (imports.any { it.startsWith("d3d11") }) add("Direct3D 11")
            if (imports.any { it.startsWith("d3d10") }) add("Direct3D 10")
            if (imports.any { it.startsWith("d3d9") }) add("Direct3D 9")
            if (imports.any { it.startsWith("d3d8") || it == "ddraw.dll" }) add("DirectDraw / Direct3D 8")
            if ("opengl32.dll" in imports) add("OpenGL")
            if (imports.any { it.startsWith("vulkan-1") }) add("Vulkan")
        }
}

class PeFormatException(message: String) : Exception(message)

/** Reads PE headers. Every offset comes from an untrusted file, so all reads are bounds-checked. */
object PeInspector {
    private const val MAX_SECTIONS = 96
    private const val MAX_IMPORTS = 512
    private const val MAX_NAME = 256

    private class Section(val address: Long, val size: Long, val offset: Long)

    fun inspect(file: File): PeInfo = RandomAccessFile(file, "r").use(::inspect)

    private fun inspect(file: RandomAccessFile): PeInfo {
        if (file.length() < 64) throw PeFormatException("Plik jest za krótki, aby był programem Windows.")
        val dos = file.block(0, 64)
        if (dos.getShort(0).toInt() != 0x5A4D) throw PeFormatException("To nie jest program Windows (brak nagłówka MZ).")
        val peOffset = dos.getInt(60).toLong() and 0xFFFFFFFFL
        if (peOffset + 24 > file.length()) throw PeFormatException("To program MS-DOS lub uszkodzony plik.")
        val coff = file.block(peOffset, 24)
        if (coff.getInt(0) != 0x4550) throw PeFormatException("To program 16-bitowy lub MS-DOS. NOVA uruchamia programy 32- i 64-bitowe.")

        val arch = when (coff.getShort(4).toInt() and 0xFFFF) {
            0x014C -> PeArch.X86
            0x8664 -> PeArch.X64
            0xAA64 -> PeArch.Arm64
            else -> PeArch.Other
        }
        val sectionCount = (coff.getShort(6).toInt() and 0xFFFF).coerceAtMost(MAX_SECTIONS)
        val optionalSize = coff.getShort(20).toInt() and 0xFFFF
        val flags = coff.getShort(22).toInt() and 0xFFFF
        if (optionalSize < 96) throw PeFormatException("Nagłówek programu jest uszkodzony.")

        val optional = file.block(peOffset + 24, optionalSize)
        val plus = when (optional.getShort(0).toInt() and 0xFFFF) {
            0x10B -> false
            0x20B -> true
            else -> throw PeFormatException("Nagłówek programu jest uszkodzony.")
        }
        val subsystem = optional.getShort(68).toInt()
        val directories = if (plus) 112 else 96

        fun directory(index: Int): Long {
            val position = directories + index * 8
            return if (position + 8 <= optionalSize) optional.getInt(position).toLong() and 0xFFFFFFFFL else 0
        }

        val sections = (0 until sectionCount).map { index ->
            val header = file.block(peOffset + 24 + optionalSize + index * 40L, 40)
            Section(header.unsigned(12), maxOf(header.unsigned(8), header.unsigned(16)), header.unsigned(20))
        }
        fun toOffset(address: Long): Long? =
            sections.firstOrNull { address >= it.address && address < it.address + it.size }
                ?.let { address - it.address + it.offset }

        return PeInfo(
            arch = arch,
            console = subsystem == 3,
            driver = subsystem == 1,
            library = flags and 0x2000 != 0,
            dotNet = directory(14) != 0L,
            imports = readImports(file, directory(1), ::toOffset),
        )
    }

    private fun readImports(file: RandomAccessFile, table: Long, toOffset: (Long) -> Long?): List<String> {
        val start = if (table == 0L) return emptyList() else toOffset(table) ?: return emptyList()
        val names = sortedSetOf<String>()
        for (index in 0 until MAX_IMPORTS) {
            val offset = start + index * 20L
            if (offset + 20 > file.length()) break
            val nameAddress = file.block(offset, 20).unsigned(12)
            if (nameAddress == 0L) break
            val nameOffset = toOffset(nameAddress) ?: continue
            file.name(nameOffset)?.let { names += it.lowercase() }
        }
        return names.toList()
    }

    private fun RandomAccessFile.block(offset: Long, size: Int): ByteBuffer {
        if (offset < 0 || offset + size > length()) throw PeFormatException("Plik jest uszkodzony lub niepełny.")
        val bytes = ByteArray(size)
        seek(offset)
        readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun RandomAccessFile.name(offset: Long): String? {
        if (offset < 0 || offset >= length()) return null
        val bytes = ByteArray(minOf(MAX_NAME.toLong(), length() - offset).toInt())
        seek(offset)
        readFully(bytes)
        val end = bytes.indexOf(0)
        if (end <= 0) return null
        return String(bytes, 0, end, Charsets.US_ASCII).takeIf { name -> name.all { it in ' '..'~' } }
    }

    private fun ByteBuffer.unsigned(index: Int): Long = getInt(index).toLong() and 0xFFFFFFFFL
}
