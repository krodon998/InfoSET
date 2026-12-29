package me.rerere.rikkahub.data.files

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.tts.controller.TextChunker
import me.rerere.tts.controller.TtsSynthesizer
import me.rerere.tts.model.AudioFormat
import me.rerere.tts.provider.TTSManager
import me.rerere.tts.provider.TTSProviderSetting
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** App-owned immutable audio. IDs in tool receipts are opaque, never paths or remote URLs. */
internal class GeneratedSpeechStore(context: Context) {
    private val root = File(context.filesDir, "generated-speech")

    suspend fun generate(manager: TTSManager, provider: TTSProviderSetting, text: String): String =
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { withContext(Dispatchers.IO) {
            val chunks = TextChunker(160).split(text)
            require(chunks.isNotEmpty()) { "语音内容为空" }
            val id = UUID.randomUUID().toString()
            check(root.isDirectory || root.mkdirs() || root.isDirectory) { "无法建立语音目录" }
            val stage = File(root, ".$id")
            val complete = File(root, id)
            check(stage.mkdir())
            try {
                val synth = TtsSynthesizer(manager)
                chunks.forEachIndexed { i, chunk ->
                    val response = synth.synthesize(provider, chunk)
                    require(response.audioData.isNotEmpty()) { "语音服务返回空音频" }
                    val format = response.format
                    val suffix = when (format) {
                        AudioFormat.PCM, AudioFormat.WAV -> "wav"
                        else -> format.name.lowercase(java.util.Locale.ROOT)
                    }
                    val target = File(stage, "%06d.%s".format(java.util.Locale.ROOT, i, suffix))
                    target.outputStream().use { stream ->
                        if (format == AudioFormat.PCM) {
                            stream.write(pcmHeader(response.audioData.size, response.sampleRate ?: 24000))
                        }
                        stream.write(response.audioData)
                    }
                }
                check(stage.renameTo(complete)) { "保存语音失败" }
                id
            } finally {
                stage.deleteRecursively()
            }
        } }

    fun files(id: String): List<File> {
        if (!validGeneratedSpeechId(id)) return emptyList()
        return File(root, id).listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0 && it.name.matches(Regex("[0-9]{6}\\.(wav|mp3|ogg|aac|opus)")) }
            .sortedBy { it.name }
    }
}

internal fun validGeneratedSpeechId(id: String): Boolean =
    runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

/** PCM from the current TTS provider contract is mono, 16-bit little-endian. */
internal fun pcmHeader(byteCount: Int, sampleRate: Int): ByteArray =
    ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + byteCount); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(sampleRate); putInt(sampleRate * 2)
        putShort(2); putShort(16); put("data".toByteArray()); putInt(byteCount)
    }.array()
