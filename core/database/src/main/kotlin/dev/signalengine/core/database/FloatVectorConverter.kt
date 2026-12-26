package dev.signalengine.core.database

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

object FloatVectorConverter {

    fun toByteArray(values: List<Float>): ByteArray {
        if (values.isEmpty()) return ByteArray(0)
        val buffer = ByteBuffer.allocate(values.size * Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        for (value in values) {
            buffer.putFloat(value)
        }
        return buffer.array()
    }

    fun fromByteArray(bytes: ByteArray?): List<Float> {
        if (bytes == null || bytes.size < Float.SIZE_BYTES) return emptyList()
        val count = bytes.size / Float.SIZE_BYTES
        val buffer = ByteBuffer.wrap(bytes, 0, count * Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        return List(count) { buffer.getFloat() }
    }

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Double {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val va = a[i].toDouble()
            val vb = b[i].toDouble()
            if (va.isNaN() || vb.isNaN() || va.isInfinite() || vb.isInfinite()) return 0.0
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 0.0) 0.0 else (dot / denom).coerceIn(-1.0, 1.0)
    }
}
