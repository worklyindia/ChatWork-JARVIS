package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/** Simple link-first social and direct-media download page. */
class SocialDownloadActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private var dark = false
    private val ink get() = if (dark) 0xFFEAF0F8.toInt() else 0xFF172337.toInt()
    private val muted get() = if (dark) 0xFFB4C1D2.toInt() else 0xFF63748A.toInt()
    private val bg get() = if (dark) 0xFF101827.toInt() else 0xFFF4F7FB.toInt()
    private val surface get() = if (dark) 0xFF1B293B.toInt() else 0xFFFFFFFF.toInt()
    private lateinit var link: EditText
    private lateinit var search: Button
    private lateinit var result: LinearLayout
    private lateinit var title: TextView
    private lateinit var details: TextView
    private lateinit var mode: Spinner
    private lateinit var quality: Spinner
    private lateinit var modeLabel: TextView
    private lateinit var qualityLabel: TextView
    private var foundUrl = ""
    private var foundType = ""
    private var foundTitle = "download"
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        header.addView(TextView(this).apply { text = "‹"; textSize = 32f; setTextColor(ink); setOnClickListener { finish() } }, LinearLayout.LayoutParams(dp(42), dp(48)))
        header.addView(TextView(this).apply { text = "Social Download"; textSize = 19f; setTextColor(ink); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        root.addView(header)
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(28)) }
        scroll.addView(body); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(label("Paste a video, reel or file link", 14, ink, true))
        link = EditText(this).apply {
            hint = "https://…"; textSize = 15f; isSingleLine = true
            setTextColor(ink); setHintTextColor(muted)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(14), dp(10), dp(14), dp(10)); background = rounded(surface, 14)
        }
        body.addView(link, lp(58).apply { topMargin = dp(10) })
        search = button("Search")
        body.addView(search, lp(52).apply { topMargin = dp(12) })
        search.setOnClickListener { searchLink() }
        result = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(surface, 18)
            setPadding(dp(16), dp(16), dp(16), dp(16)); visibility = View.GONE
        }
        body.addView(result, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        result.addView(label("SEARCH RESULT", 10, muted, true))
        title = label("", 17, ink, true)
        details = label("", 12, muted, false)
        result.addView(title, lp(-2).apply { topMargin = dp(8) })
        result.addView(details, lp(-2).apply { topMargin = dp(6) })
        modeLabel = label("DOWNLOAD TYPE", 11, muted, true).apply { setPadding(0, dp(18), 0, 0) }
        result.addView(modeLabel)
        mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@SocialDownloadActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Download Video", "Only Audio"))
        }
        result.addView(mode, lp(50))
        qualityLabel = label("VIDEO QUALITY", 11, muted, true).apply { setPadding(0, dp(14), 0, 0) }
        result.addView(qualityLabel)
        quality = Spinner(this).apply {
            adapter = ArrayAdapter(this@SocialDownloadActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Best", "8K (4320p)", "4K (2160p)", "1440p", "1080p", "720p", "480p", "360p"))
        }
        result.addView(quality, lp(50))
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                quality.isEnabled = position == 0
                quality.alpha = if (position == 0) 1f else .45f
            }
        }
        val download = button("Download")
        result.addView(download, lp(54).apply { topMargin = dp(18) })
        download.setOnClickListener { beginDownload() }
        body.addView(label("Public supported links and direct image, video, PDF and ZIP files. Downloads are saved through ChatWork Download Manager.", 11, muted, false).apply {
            setPadding(dp(2), dp(16), dp(2), 0)
        })
        setContentView(root)
        intent?.getStringExtra(Intent.EXTRA_TEXT)?.let { link.setText(it) }
    }

    private fun searchLink() {
        val raw = link.text.toString().trim()
        if (!PrismDownloadPolicy.isSupportedHttpUrl(raw)) {
            Toast.makeText(this, "Enter a valid HTTP or HTTPS link.", Toast.LENGTH_LONG).show(); return
        }
        foundUrl = raw
        val request = ++generation
        search.isEnabled = false; search.text = "Searching…"; result.visibility = View.GONE
        executor.execute {
            val inspected = runCatching { inspect(raw) }
            runOnUiThread {
                if (request != generation || isFinishing) return@runOnUiThread
                search.isEnabled = true; search.text = "Search"
                inspected.onSuccess { item ->
                    foundType = item.first; foundTitle = item.second
                    title.text = item.second; details.text = item.third
                    val video = item.first == "video"
                    modeLabel.visibility = if (video) View.VISIBLE else View.GONE
                    mode.visibility = if (video) View.VISIBLE else View.GONE
                    qualityLabel.visibility = if (video) View.VISIBLE else View.GONE
                    quality.visibility = if (video) View.VISIBLE else View.GONE
                    result.visibility = View.VISIBLE
                }.onFailure {
                    Toast.makeText(this, it.message ?: "Could not inspect this link.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun inspect(raw: String): Triple<String, String, String> {
        val platform = PrismPlatformDetector.detect(raw)
        val connection = URL(raw).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 8000; connection.readTimeout = 10000
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
        connection.setRequestProperty("Range", "bytes=0-65535")
        try {
            val code = connection.responseCode
            // Social platforms frequently block generic WebView-like inspection requests.\n            // Keep recognized platform URLs eligible for yt-dlp resolution; the extractor\n            // will report access/login/availability errors when the user starts the job.\n            if (code !in 200..299 && platform == null) error("Link returned HTTP " + code + ". Check that it is public and accessible.")
            val mime = connection.contentType.orEmpty().substringBefore(';').lowercase(Locale.ROOT)
            val path = URL(connection.url.toString()).path
            val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val video = platform != null || mime.startsWith("video/") || ext in setOf("mp4", "m4v", "mov", "webm", "m3u8", "mpd")
            val kind = when {
                video -> "video"
                mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "avif") -> "image"
                mime == "application/pdf" || ext == "pdf" -> "pdf"
                mime.contains("zip") || ext == "zip" -> "zip"
                else -> "file"
            }
            var pageTitle: String? = null
            if (mime.contains("html") || platform != null) {
                val bytes = if (code in 200..299) runCatching { connection.inputStream.use { it.readNBytes(65536) } }.getOrDefault(byteArrayOf()) else byteArrayOf()
                val html = String(bytes, Charsets.UTF_8)
                pageTitle = Regex("(?is)<meta[^>]+property=[\\\"']og:title[\\\"'][^>]+content=[\\\"']([^\\\"']+)").find(html)?.groupValues?.get(1)
                    ?: Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")
            }
            val fallback = path.substringAfterLast('/').ifBlank { platform?.platform ?: kind.uppercase(Locale.ROOT) }
            val displayTitle = pageTitle?.replace("&amp;", "&")?.trim()?.takeIf { it.isNotBlank() } ?: fallback
            val kindLabel = when (kind) {
                "video" -> "Video / Reel" + (platform?.let { " · " + it.platform } ?: "")
                "image" -> "Image"
                "pdf" -> "PDF document"
                "zip" -> "ZIP archive"
                else -> mime.ifBlank { "Downloadable file" }
            }
            val size = connection.getHeaderFieldLong("Content-Length", -1L).takeIf { it >= 0 }?.let { " · " + (it / 1024) + " KB" }.orEmpty()
            return Triple(kind, displayTitle, kindLabel + size)
        } finally { connection.disconnect() }
    }

    private fun beginDownload() {
        if (foundUrl.isBlank() || foundType.isBlank()) return
        val type = if (foundType == "video") if (mode.selectedItemPosition == 1) "audio" else "video" else "file"
        val qualityValue = when (quality.selectedItemPosition) {
            1 -> "8k (4320p)"; 2 -> "4k (2160p)"; 3 -> "1440p"; 4 -> "1080p"
            5 -> "720p"; 6 -> "480p"; 7 -> "360p"; else -> "best"
        }
        val launch = Intent(this, JarvisPrismDownloadActivity::class.java).apply {
            action = Intent.ACTION_SEND; this.type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, foundUrl)
            putExtra(JarvisPrismDownloadActivity.EXTRA_SOCIAL_DOWNLOAD, true)
            putExtra(JarvisPrismDownloadActivity.EXTRA_DOWNLOAD_TYPE, type)
            putExtra(JarvisPrismDownloadActivity.EXTRA_VIDEO_QUALITY, qualityValue)
            putExtra(JarvisPrismDownloadActivity.EXTRA_DOWNLOAD_NAME, foundTitle)
        }
        startActivity(launch)
        finish()
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private fun button(value: String) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 15f; minHeight = dp(48)
        setTextColor(ink); background = rounded(if (dark) 0xFF2A3B52.toInt() else 0xFFE7EDF6.toInt(), 14)
    }
    private fun lp(height: Int) = LinearLayout.LayoutParams(-1, if (height == -2) -2 else dp(height))
    private fun rounded(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { generation++; executor.shutdownNow(); super.onDestroy() }
}
