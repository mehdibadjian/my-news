package dev.signalengine.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabaseUnitTest {

    @Test
    fun `float vector converter round trips little endian IEEE-754 floats`() {
        val original = listOf(0.0f, 1.5f, -3.25f, 42.125f, -0.0001f)
        val bytes = FloatVectorConverter.toByteArray(original)

        assertEquals(original.size * Float.SIZE_BYTES, bytes.size)
        val decoded = FloatVectorConverter.fromByteArray(bytes)
        assertEquals(original.size, decoded.size)
        for (i in original.indices) {
            assertEquals(original[i], decoded[i], 0.0f)
        }
    }

    @Test
    fun `float vector converter handles null and empty inputs`() {
        assertTrue(FloatVectorConverter.toByteArray(emptyList()).isEmpty())
        assertTrue(FloatVectorConverter.fromByteArray(null).isEmpty())
        assertTrue(FloatVectorConverter.fromByteArray(ByteArray(0)).isEmpty())
        assertTrue(FloatVectorConverter.fromByteArray(byteArrayOf(1, 2, 3)).isEmpty())
    }

    @Test
    fun `cosine similarity returns expected values for identical orthogonal and opposite vectors`() {
        val a = listOf(1.0f, 2.0f, 3.0f)
        val b = listOf(2.0f, 4.0f, 6.0f)
        val orthogonalA = listOf(1.0f, 0.0f)
        val orthogonalB = listOf(0.0f, 1.0f)
        val opposite = listOf(-1.0f, -2.0f, -3.0f)

        assertEquals(1.0, FloatVectorConverter.cosineSimilarity(a, b), 1e-6)
        assertEquals(0.0, FloatVectorConverter.cosineSimilarity(orthogonalA, orthogonalB), 1e-6)
        assertEquals(-1.0, FloatVectorConverter.cosineSimilarity(a, opposite), 1e-6)
        assertEquals(0.0, FloatVectorConverter.cosineSimilarity(emptyList(), a), 1e-6)
        assertEquals(0.0, FloatVectorConverter.cosineSimilarity(a, orthogonalA), 1e-6)
        assertEquals(0.0, FloatVectorConverter.cosineSimilarity(listOf(0f, 0f), listOf(1f, 2f)), 1e-6)
    }

    @Test
    fun `fts5 query sanitizer escapes operators punctuation and preserves tokens`() {
        assertEquals("", Fts5QuerySanitizer.sanitize("   "))
        assertEquals("", Fts5QuerySanitizer.sanitize("!!! --- *** ()"))
        assertEquals("\"rust\"* \"compiler\"*", Fts5QuerySanitizer.sanitize("rust compiler"))
        assertEquals(
            "\"CVE\"* \"2026\"* \"1234\"*",
            Fts5QuerySanitizer.sanitize("CVE-2026-1234"),
        )
        assertEquals(
            "\"NOT\"* \"OR\"* \"AND\"* \"sqlite\"*",
            Fts5QuerySanitizer.sanitize("NOT OR AND \"sqlite\"*"),
        )
        assertEquals(
            "\"rust\"* \"wasm\"*",
            Fts5QuerySanitizer.sanitize("rust, wasm; rust!"),
        )
    }
}
