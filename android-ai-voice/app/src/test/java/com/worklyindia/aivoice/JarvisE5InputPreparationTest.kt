package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisE5InputPreparationTest {
    @Test fun addsXlmRobertaBosAndEosTokens() {
        assertArrayEquals(longArrayOf(0L, 17L, 29L, 2L), buildE5InputIds(intArrayOf(17, 29)))
    }

    @Test fun truncatesBodyAndKeepsEosAtTheEnd() {
        val result = buildE5InputIds(IntArray(600) { it + 10 })
        assertEquals(512, result.size)
        assertEquals(0L, result.first())
        assertEquals(2L, result.last())
        assertEquals(10L, result[1])
        assertEquals(519L, result[510])
    }

    @Test fun rejectsEmptySentencePieceOutput() {
        try {
            buildE5InputIds(intArrayOf())
            fail("empty token sequences must not reach ONNX")
        } catch (_: IllegalArgumentException) { }
    }
}
