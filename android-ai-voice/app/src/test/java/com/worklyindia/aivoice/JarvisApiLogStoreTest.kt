package com.worklyindia.aivoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisApiLogStoreTest {
    @Test fun redactsBearerAndProviderApiKeys() {
        val value = sanitizeJarvisApiLogError(
            "Authorization: Bearer abcdefghijklmnopqrstuvwxyz sk-ant-abcdefghijklmnop gsk_abcdefghijklmnop"
        ).orEmpty()
        assertFalse(value.contains("abcdefghijklmnopqrstuvwxyz"))
        assertFalse(value.contains("sk-ant-abcdefghijklmnop"))
        assertFalse(value.contains("gsk_abcdefghijklmnop"))
        assertTrue(value.contains("[REDACTED]"))
    }

    @Test fun removesQuerySecretsFromErrorUrls() {
        val value = sanitizeJarvisApiLogError(
            "Request failed https://api.example.com/v1/chat?api_key=secret-value&x=1"
        ).orEmpty()
        assertFalse(value.contains("secret-value"))
        assertFalse(value.contains("?api_key"))
        assertTrue(value.contains("https://api.example.com/v1/chat"))
    }
}
