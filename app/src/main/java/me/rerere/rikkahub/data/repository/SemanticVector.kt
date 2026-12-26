package me.rerere.rikkahub.data.repository

import java.nio.ByteBuffer
import java.util.Base64
import kotlinx.serialization.Serializable

/** Keep floats at provider precision and never persist the source text or the query. */
@Serializable
internal data class SemanticVector(val version: String, val bytes: String) {
    fun decode(expected: String): FloatArray? {
        if (version != expected || bytes.length > 180000) return null
        val raw = try { Base64.getDecoder().decode(bytes) } catch (_: IllegalArgumentException) { return null }
        if (raw.isEmpty() || raw.size % 4 != 0) return null
        val floats = ByteBuffer.wrap(raw).asFloatBuffer()
        return FloatArray(floats.remaining()).also { floats.get(it) }.takeIf { it.all(Float::isFinite) }
    }

    companion object {
        fun encode(version: String, row: List<Float>): SemanticVector {
            require(row.size in 1..32768 && row.all(Float::isFinite))
            val data = ByteBuffer.allocate(row.size * 4)
            row.forEach { data.putFloat(it) }
            return SemanticVector(version, Base64.getEncoder().encodeToString(data.array()))
        }
    }
}
