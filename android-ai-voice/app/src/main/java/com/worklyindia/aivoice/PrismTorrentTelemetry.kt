package com.worklyindia.aivoice

/** Parses aria2 console telemetry without treating untrusted output as commands. */
internal object PrismTorrentTelemetry {
    fun parse(output: String): Map<String, Long> {
        val line = output.lineSequence().lastOrNull { it.contains("CN:") || it.contains("DL:") } ?: return emptyMap()
        val result = linkedMapOf<String, Long>()
        Regex("""\bCN:\s*(\d+)""", RegexOption.IGNORE_CASE).find(line)
            ?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { result["torrent_peers"] = it }
        Regex("""\bSD:\s*(\d+)""", RegexOption.IGNORE_CASE).find(line)
            ?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { result["torrent_seeders"] = it }
        fun rate(field: String): Long? {
            val raw = Regex("""\b$field:\s*([0-9]+(?:\.[0-9]+)?\s*(?:KiB|MiB|GiB|KB|MB|GB|B))""", RegexOption.IGNORE_CASE)
                .find(line)?.groupValues?.getOrNull(1)?.replace(" ", "") ?: return null
            val number = Regex("""[0-9]+(?:\.[0-9]+)?""").find(raw)?.value?.toDoubleOrNull() ?: return null
            val unit = raw.takeLastWhile { it.isLetter() }.uppercase()
            val multiplier = when (unit) {
                "KIB" -> 1024.0
                "MIB" -> 1024.0 * 1024.0
                "GIB" -> 1024.0 * 1024.0 * 1024.0
                "KB" -> 1000.0
                "MB" -> 1_000_000.0
                "GB" -> 1_000_000_000.0
                else -> 1.0
            }
            return (number * multiplier).toLong().coerceAtLeast(0L)
        }
        rate("DL")?.let { result["torrent_download_speed"] = it }
        rate("UL")?.let { result["torrent_upload_speed"] = it }
        Regex("""\b(\d{1,3})%""").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?.let { result["torrent_percent"] = it.coerceIn(0L, 100L) }
        return result
    }
}