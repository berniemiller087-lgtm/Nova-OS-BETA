package com.novaos.graphics

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/** Pixels in R, G, B, X byte order, which is what an ARGB_8888 Bitmap stores in memory. */
class Framebuffer(val width: Int, val height: Int) {
    val pixels: ByteArray = ByteArray(width * height * 4)

    /** True once something other than a flat desktop covers a noticeable part of the screen. */
    fun hasContent(): Boolean {
        var different = 0
        var sampled = 0
        for (y in 0 until height step 8) for (x in 0 until width step 8) {
            val at = (y * width + x) * 4
            sampled++
            if (pixels[at] != pixels[0] || pixels[at + 1] != pixels[1] || pixels[at + 2] != pixels[2]) different++
        }
        return different * 50 > sampled
    }
}

/** RFB 3.8 client (RFC 6143) for the private Unix socket of one session. Supports Raw, CopyRect and DesktopSize. */
class RfbClient(input: InputStream, private val output: OutputStream) : Closeable {
    private val input = DataInputStream(BufferedInputStream(input, 1 shl 18))

    @Volatile var framebuffer = Framebuffer(1, 1)
        private set

    fun handshake() {
        val version = ByteArray(12).also(input::readFully)
        if (!String(version, Charsets.US_ASCII).startsWith("RFB 003.")) throw IOException("Nieznany protokół ekranu.")
        send("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
        val types = ByteArray(input.readUnsignedByte()).also(input::readFully)
        if (NO_AUTHENTICATION !in types) throw IOException("Ekran odrzucił połączenie.")
        send(byteArrayOf(NO_AUTHENTICATION))
        if (input.readInt() != 0) throw IOException("Ekran odrzucił połączenie.")
        send(byteArrayOf(1))
        resize(input.readUnsignedShort(), input.readUnsignedShort())
        input.readFully(ByteArray(16))
        skip(input.readInt())
        send(pixelFormat())
        send(encodings(RAW, COPY_RECT, DESKTOP_SIZE))
        requestUpdate(incremental = false)
    }

    /** Blocks until the server has sent one message. Returns true when pixels changed. */
    fun readMessage(): Boolean = when (val type = input.readUnsignedByte()) {
        0 -> readUpdate()
        1 -> {
            input.readUnsignedByte()
            input.readUnsignedShort()
            skip(input.readUnsignedShort() * 6)
            false
        }
        2 -> false
        3 -> {
            input.readFully(ByteArray(3))
            skip(input.readInt())
            false
        }
        else -> throw IOException("Nieznany komunikat ekranu: $type")
    }

    private fun readUpdate(): Boolean {
        input.readUnsignedByte()
        var resized = false
        repeat(input.readUnsignedShort()) {
            val x = input.readUnsignedShort()
            val y = input.readUnsignedShort()
            val width = input.readUnsignedShort()
            val height = input.readUnsignedShort()
            when (val encoding = input.readInt()) {
                RAW -> readRaw(bounded(x, y, width, height), x, y, width, height)
                COPY_RECT -> {
                    val fromX = input.readUnsignedShort()
                    val fromY = input.readUnsignedShort()
                    bounded(fromX, fromY, width, height)
                    copy(bounded(x, y, width, height), fromX, fromY, x, y, width, height)
                }
                DESKTOP_SIZE -> {
                    resize(width, height)
                    resized = true
                }
                else -> throw IOException("Nieznane kodowanie ekranu: $encoding")
            }
        }
        requestUpdate(incremental = !resized)
        return true
    }

    private fun readRaw(target: Framebuffer, x: Int, y: Int, width: Int, height: Int) {
        for (row in y until y + height) input.readFully(target.pixels, (row * target.width + x) * 4, width * 4)
    }

    private fun copy(target: Framebuffer, fromX: Int, fromY: Int, x: Int, y: Int, width: Int, height: Int) {
        val rows = if (fromY < y) (height - 1 downTo 0) else (0 until height)
        for (row in rows) {
            System.arraycopy(
                target.pixels, ((fromY + row) * target.width + fromX) * 4,
                target.pixels, ((y + row) * target.width + x) * 4, width * 4,
            )
        }
    }

    private fun bounded(x: Int, y: Int, width: Int, height: Int): Framebuffer = framebuffer.also {
        if (x + width > it.width || y + height > it.height) throw IOException("Obraz wykracza poza ekran.")
    }

    private fun resize(width: Int, height: Int) {
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE) throw IOException("Nieprawidłowy rozmiar ekranu: ${width}x$height")
        framebuffer = Framebuffer(width, height)
    }

    fun pointer(x: Int, y: Int, buttons: Int) {
        val screen = framebuffer
        val message = ByteBuffer.allocate(6).put(5).put(buttons.toByte())
            .putShort(x.coerceIn(0, screen.width - 1).toShort()).putShort(y.coerceIn(0, screen.height - 1).toShort())
        send(message.array())
    }

    fun key(keysym: Int, down: Boolean) =
        send(ByteBuffer.allocate(8).put(4).put(if (down) 1 else 0).putShort(0).putInt(keysym).array())

    private fun requestUpdate(incremental: Boolean) {
        val message = ByteBuffer.allocate(10).put(3).put(if (incremental) 1 else 0).putInt(0)
            .putShort(framebuffer.width.toShort()).putShort(framebuffer.height.toShort())
        send(message.array())
    }

    private fun send(bytes: ByteArray) = synchronized(output) {
        output.write(bytes)
        output.flush()
    }

    private fun skip(count: Int) {
        if (count !in 0..MAX_SKIP) throw IOException("Nieprawidłowa długość komunikatu ekranu.")
        input.readFully(ByteArray(count))
    }

    override fun close() {
        input.close()
        output.close()
    }

    companion object {
        private const val NO_AUTHENTICATION: Byte = 1
        const val RAW = 0
        const val COPY_RECT = 1
        const val DESKTOP_SIZE = -223
        private const val MAX_SIDE = 4096
        private const val MAX_SKIP = 16 * 1_048_576

        private fun pixelFormat() = ByteBuffer.allocate(20).putInt(0)
            .put(32).put(24).put(0).put(1)
            .putShort(255).putShort(255).putShort(255)
            .put(0).put(8).put(16).array()

        private fun encodings(vararg values: Int): ByteArray =
            ByteBuffer.allocate(4 + values.size * 4).put(2).put(0).putShort(values.size.toShort())
                .apply { values.forEach(::putInt) }.array()
    }
}
