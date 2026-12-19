package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MithiV1EdgeCatalogTest {
    @Test
    fun edgePackUsesPinnedCompleteAssetManifest() {
        val pack = SpeechModelCatalog.mithiV1Edge()

        assertEquals("mithi-v1-edge", pack.id)
        assertEquals(12, pack.files.size)
        assertEquals(37_584_419L, pack.totalBytes)
        assertTrue(pack.files.all { it.expectedBytes > 0L })
        assertTrue(pack.files.all { it.sha256?.matches(Regex("[0-9a-f]{64}")) == true })
        assertTrue(pack.files.all { it.url.contains("/resolve/7daa03162a35644293950c8db367d9690e9552ee/") })
        assertTrue(pack.files.any { it.relativePath == "onnx/bert.onnx.gz" })
        assertTrue(pack.files.any { it.relativePath == "onnx/decoder.onnx.gz" })
        assertTrue(pack.files.any { it.relativePath == "onnx/voices.json" })
    }

    @Test
    fun upstreamVoiceAndLanguageCatalogIsComplete() {
        val source = SpeechModelCatalog.mithiV1EdgeSource()

        assertEquals(listOf("Hindi", "Gujarati", "English"), source.languages)
        assertEquals(
            listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant", "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi"),
            source.voices
        )
        assertEquals("Apache-2.0", source.license)
    }
    @Test
    fun allThirtyVoiceIdsAreUniqueAndGroupedByLanguage() {
        val voices = MithiVoiceDefinitions.getVoicesForModel("mithi_edge")

        assertEquals(30, voices.size)
        assertEquals(30, voices.map { it.id }.toSet().size)
        for (language in listOf("hi", "gu", "en")) {
            val languageVoices = voices.filter { it.id.startsWith("mithi:$language:") }
            assertEquals(10, languageVoices.size)
        }
        assertTrue(voices.all { it.id.matches(Regex("mithi:(hi|gu|en):[a-z]+")) })
    }

}
