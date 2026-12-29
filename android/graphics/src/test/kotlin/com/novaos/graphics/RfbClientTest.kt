package com.novaos.graphics

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

class RfbClientTest {
    private fun server(width: Int = 4, height: Int = 2, messages: DataOutputStream.() -> Unit = {}): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeBytes("RFB 003.008\n")
            write(byteArrayOf(1, 1))
            writeInt(0)
            writeShort(width); writeShort(height)
            write(ByteArray(16))
            writeInt(4); writeBytes("nova")
            messages()
        }
        return bytes.toByteArray()
    }

    private fun DataOutputStream.rectangle(x: Int, y: Int, width: Int, height: Int, encoding: Int) {
        writeShort(x); writeShort(y); writeShort(width); writeShort(height); writeInt(encoding)
    }

    private fun client(bytes: ByteArray, sent: ByteArrayOutputStream = ByteArrayOutputStream()) =
        RfbClient(bytes.inputStream(), sent).apply { handshake() }

    @Test fun drawsRawAndCopiesRectangles() {
        val client = client(server {
            writeByte(0); writeByte(0); writeShort(2)
            rectangle(0, 0, 1, 1, RfbClient.RAW); write(byteArrayOf(10, 20, 30, 0))
            rectangle(3, 1, 1, 1, RfbClient.COPY_RECT); writeShort(0); writeShort(0)
        })
        assertTrue(client.readMessage())
        assertArrayEquals(byteArrayOf(10, 20, 30, 0), client.framebuffer.pixels.copyOfRange(28, 32))
    }

    @Test fun followsDesktopSize() {
        val client = client(server {
            writeByte(0); writeByte(0); writeShort(1); rectangle(0, 0, 8, 6, RfbClient.DESKTOP_SIZE)
        })
        client.readMessage()
        assertEquals(8 to 6, client.framebuffer.width to client.framebuffer.height)
    }

    @Test fun rejectsRectanglesOutsideTheScreen() {
        val client = client(server {
            writeByte(0); writeByte(0); writeShort(1); rectangle(3, 0, 2, 1, RfbClient.RAW); write(ByteArray(8))
        })
        assertThrows(IOException::class.java) { client.readMessage() }
    }

    @Test fun ignoresBellAndClipboard() {
        val client = client(server { writeByte(2); writeByte(3); write(ByteArray(3)); writeInt(2); writeBytes("ab") })
        assertFalse(client.readMessage())
        assertFalse(client.readMessage())
    }

    @Test fun clampsPointerToTheScreen() {
        val sent = ByteArrayOutputStream()
        val client = client(server(), sent)
        sent.reset()
        client.pointer(99, -5, 1)
        assertArrayEquals(byteArrayOf(5, 1, 0, 3, 0, 0), sent.toByteArray())
    }

    @Test fun detectsContent() {
        val screen = Framebuffer(64, 64)
        assertFalse(screen.hasContent())
        screen.pixels.fill(9, fromIndex = screen.pixels.size / 2)
        assertTrue(screen.hasContent())
    }

    @Test fun mapsCharacters() {
        assertEquals('a'.code, Keysyms.of('a'.code))
        assertEquals(0x01000105, Keysyms.of('ą'.code))
    }

    @Test fun parsesVulkanReport() {
        val info = VulkanReport.parse("device=Mali-G615\napi=1.3.0\next=VK_b\next=VK_a\n")
        assertEquals("Mali-G615", info.device)
        assertEquals(listOf("VK_a", "VK_b"), info.extensions)
    }
}
