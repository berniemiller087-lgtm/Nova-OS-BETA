package com.novaos.graphics

import android.graphics.Bitmap
import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

class ScreenFrame(val bitmap: Bitmap, val number: Long)

/** Connects to a session's display, publishes its picture and forwards input without blocking the UI. */
class SessionScreen(private val socket: File, private val onContent: () -> Unit) {
    private sealed interface Input {
        data class Pointer(val x: Int, val y: Int, val buttons: Int) : Input
        data class Key(val keysym: Int, val down: Boolean) : Input
    }

    private val inputs = Channel<Input>(Channel.UNLIMITED)
    private val mutableFrame = MutableStateFlow<ScreenFrame?>(null)
    val frame: StateFlow<ScreenFrame?> = mutableFrame.asStateFlow()

    fun pointer(x: Int, y: Int, buttons: Int) { inputs.trySend(Input.Pointer(x, y, buttons)) }
    fun key(keysym: Int, down: Boolean) { inputs.trySend(Input.Key(keysym, down)) }
    fun tap(keysym: Int) { key(keysym, true); key(keysym, false) }

    /** Runs until cancelled or until the session closes its display. */
    suspend fun run() = withContext(Dispatchers.IO) {
        while (!socket.exists()) delay(50)
        val connection = LocalSocket()
        try {
            coroutineScope {
                // Closing the socket is what unblocks a read when the screen is cancelled.
                val closer = launch { try { awaitCancellation() } finally { runCatching { connection.shutdownInput() }; connection.close() } }
                connect(connection)
                val client = RfbClient(connection.inputStream, connection.outputStream)
                client.handshake()
                val sender = launch {
                    for (input in inputs) when (input) {
                        is Input.Pointer -> client.pointer(input.x, input.y, input.buttons)
                        is Input.Key -> client.key(input.keysym, input.down)
                    }
                }
                try {
                    receive(client)
                } finally {
                    sender.cancel()
                    closer.cancel()
                }
            }
        } catch (_: IOException) {
            // The session ended and took its display with it; its own state explains why.
        } finally {
            connection.close()
        }
    }

    private suspend fun connect(connection: LocalSocket) {
        val address = LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM)
        repeat(20) {
            if (runCatching { connection.connect(address) }.isSuccess) return
            delay(100)
        }
        throw IOException("Brak połączenia z ekranem programu.")
    }

    private fun receive(client: RfbClient) {
        var number = 0L
        var contentSeen = false
        var bitmap: Bitmap? = null
        while (true) {
            if (!client.readMessage()) continue
            val source = client.framebuffer
            val target = bitmap?.takeIf { it.width == source.width && it.height == source.height }
                ?: Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
            bitmap = target
            target.copyPixelsFromBuffer(ByteBuffer.wrap(source.pixels))
            mutableFrame.value = ScreenFrame(target, ++number)
            if (!contentSeen && source.hasContent()) {
                contentSeen = true
                onContent()
            }
        }
    }
}
