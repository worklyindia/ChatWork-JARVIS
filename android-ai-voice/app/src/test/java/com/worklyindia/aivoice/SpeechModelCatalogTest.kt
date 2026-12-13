package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechModelCatalogTest {
    @Test fun shrutiHindiPackUsesVerifiedSherpaOnnxFiles() {
        val pack = SpeechModelCatalog.shruti("hi")
        assertEquals("shruti-hi", pack.id)
        assertEquals(5, pack.files.size)
        assertTrue(pack.files.all { it.expectedBytes > 0L && !it.sha256.isNullOrBlank() })
        assertEquals(
            "7ea1ff910d43a70463bc1938cc8dc75438df851787de9bd0ada84c9d6e427754",
            pack.files.first { it.relativePath == "encode.onnx" }.sha256
        )
        assertEquals(
            32_241_067L,
            pack.files.first { it.relativePath == "cached_decode.onnx" }.expectedBytes
        )
    }

    @Test fun shrutiGujaratiPackUsesVerifiedSherpaOnnxFiles() {
        val pack = SpeechModelCatalog.shruti("gu")
        assertEquals("shruti-gu", pack.id)
        assertEquals(5, pack.files.size)
        assertTrue(pack.files.all { it.expectedBytes > 0L && !it.sha256.isNullOrBlank() })
        assertEquals(
            "6316ef8a3bae0aa7edb5cfd06595d7d7615da1162f62a10d254ee4c9d00c004a",
            pack.files.first { it.relativePath == "encode.onnx" }.sha256
        )
        assertEquals(
            32_801_767L,
            pack.files.first { it.relativePath == "cached_decode.onnx" }.expectedBytes
        )
    }

    @Test fun shrutiRejectsUnsupportedLanguage() {
        val failure = runCatching { SpeechModelCatalog.shruti("en") }.exceptionOrNull()
        assertNotNull(failure)
    }
}
