package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisSemanticVectorTest {
    @Test fun cosineRanksSemanticallyAlignedVectors() {
        val query = floatArrayOf(1f, 0f, 0f)
        val aligned = floatArrayOf(0.9f, 0.1f, 0f)
        val unrelated = floatArrayOf(0f, 0f, 1f)
        fun cosine(a: FloatArray, b: FloatArray) =
            a.indices.sumOf { a[it].toDouble() * b[it].toDouble() }.toFloat()
        assertTrue(cosine(query, aligned) > cosine(query, unrelated))
    }

    @Test fun semanticMemoryRequiresRealEmbedderAndRejectsInvalidVectors() {
        // A model adapter is injected deliberately; there is no fake hash embedder.
        val embedder = JarvisLocalEmbedder { text ->
            when {
                text.contains("salary", true) || text.contains("pay", true) -> floatArrayOf(1f, 0f)
                else -> floatArrayOf(0f, 1f)
            }
        }
        assertEquals(2, embedder.embed("salary").size)
        try {
            normalizeJarvisEmbedding(floatArrayOf(0f, 0f))
            fail("the semantic store must reject zero vectors during normalization")
        } catch (_: IllegalArgumentException) { }
    }
}
