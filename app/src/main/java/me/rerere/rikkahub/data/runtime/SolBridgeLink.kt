package me.rerere.rikkahub.data.runtime

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.workspace.ssh.SshConnectionConfig
import me.rerere.workspace.ssh.SshSolBridge

/** One reader and one serialized writer on IO threads. Closing interrupts a blocked reader. */
internal class SolBridgeLink internal constructor(
    input: InputStream,
    private val output: OutputStream,
    private val transport: Closeable,
) : Closeable {
    private val reader = input.buffered()
    private val closed = AtomicBoolean()

    fun write(frame: JsonObject) {
        check(!closed.get())
        val bytes = frame.toString().encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size < MAX_BYTES)
        try {
            output.write(bytes)
            output.write(10)
            output.flush()
        } catch (failure: IOException) {
            close()
            throw failure
        }
    }

    /** Fail closed on a truncated line. Never attach the frame or parser diagnostic to the exception. */
    fun read(): JsonObject {
        check(!closed.get())
        try {
            val line = ByteArrayOutputStream()
            while (line.size() < MAX_BYTES) {
                val byte = reader.read()
                if (byte < 0) break
                if (byte == 10) {
                    val text = line.toByteArray().decodeToString(throwOnInvalidSequence = true)
                    return Json.parseToJsonElement(text).jsonObject
                }
                line.write(byte)
            }
        } catch (_: IOException) {
            // Includes malformed UTF-8.
        } catch (_: IllegalArgumentException) {
            // JSON parser messages can contain conversation data.
        }
        close()
        throw IOException("Invalid or interrupted Sol bridge frame")
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) transport.close()
    }

    companion object {
        private const val MAX_BYTES = 524288

        fun open(destination: SshConnectionConfig): SolBridgeLink {
            val ssh = SshSolBridge.open(destination)
            return SolBridgeLink(ssh.input, ssh.output, ssh)
        }
    }
}
