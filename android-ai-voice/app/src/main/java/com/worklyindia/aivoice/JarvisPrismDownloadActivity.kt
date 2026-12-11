package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.content.Intent
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** In-app Prism-inspired download queue. All downloads stay inside ChatWork. */
class JarvisPrismDownloadActivity : Activity() {
    private data class Item(val id: String, val url: String, val name: String, val sha: String, val connections: Int, val speedLimitKbps: Long = 0L, val wifiOnly: Boolean = true, val downloadType: String = "file", val videoQuality: String = "best", val subtitleLanguages: String = "en,hi", val downloadSubtitles: Boolean = false, val category: String = "General", val scheduledAt: Long = 0L, val createdAt: Long = System.currentTimeMillis(), val keepInList: Boolean = false)
    private val items = mutableListOf<Item>()
    private val speedSamples = mutableMapOf<String, Pair<Long, Long>>()
    private val completedLocationChecks = mutableMapOf<String, Pair<Long, Boolean>>()
    private val selectedDownloadIds = linkedSetOf<String>()
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var dark = false
    private val prefs by lazy { getSharedPreferences("chatwork_prism_downloads", MODE_PRIVATE) }
    private val database by lazy { PrismDownloadDatabase(this) }
    private val primary get() = if (dark) 0xFFEAF0F8.toInt() else 0xFF172337.toInt()
    private val secondary get() = if (dark) 0xFFB4C1D2.toInt() else 0xFF63748A.toInt()
    private val surface get() = if (dark) 0xFF1B293B.toInt() else 0xFFFFFFFF.toInt()
    private val background get() = if (dark) 0xFF101827.toInt() else 0xFFF4F7FB.toInt()
    private lateinit var list: LinearLayout
    private lateinit var scrollContainer: ScrollView
    private lateinit var bodyContainer: LinearLayout
    private lateinit var categoryFilter: Spinner
    private lateinit var statisticsLabel: TextView
    private var selectedCategory: String = ""
    private lateinit var urlInput: EditText
    private lateinit var platformDetectionLabel: TextView
    private lateinit var liveProgressLabel: TextView
    private lateinit var liveProgressBar: ProgressBar
    private lateinit var audioQualitySpinner: Spinner
    private lateinit var mediaPreview: android.webkit.WebView
    private lateinit var mediaActions: LinearLayout
    private lateinit var mediaChoices: LinearLayout
    private var selectedMediaType: String = "video"
    private lateinit var batchUrlsInput: EditText
    private lateinit var hfRepoInput: EditText
    private lateinit var hfTokenInput: EditText
    private lateinit var torrentFilesInput: EditText
    private lateinit var torrentTrackersInput: EditText
    private lateinit var hfMirrorInput: EditText
    private lateinit var siteGrabberInput: EditText
    private lateinit var ftpUserInput: EditText
    private lateinit var ftpPasswordInput: EditText
    private lateinit var nameInput: EditText
    private lateinit var shaInput: EditText
    private lateinit var connectionsInput: EditText
    private lateinit var speedLimitInput: EditText
    private lateinit var wifiOnlyInput: CheckBox
    private lateinit var destinationLabel: TextView
    private lateinit var videoToolsStatus: TextView
    private lateinit var videoQualitySpinner: Spinner
    private lateinit var subtitleCheckBox: CheckBox
    private lateinit var embedChaptersInput: CheckBox
    private lateinit var sponsorBlockInput: CheckBox
    private lateinit var subtitleLanguagesInput: EditText
    private lateinit var categoryInput: EditText
    private lateinit var scheduleDelayInput: EditText
    private lateinit var proxyHostInput: EditText
    private lateinit var proxyPortInput: EditText
    private lateinit var proxyUsernameInput: EditText
    private lateinit var proxyPasswordInput: EditText
    private lateinit var proxyTypeSpinner: Spinner
    private lateinit var autoCleanupInput: CheckBox
    private lateinit var clipboardMonitorInput: CheckBox
    private lateinit var autoStartSharedLinksInput: CheckBox
    private lateinit var advancedPanel: LinearLayout
    private var activityResumed = false
    private var clipboardListenerRegistered = false
    private var lastClipboardCandidate = ""
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener { onClipboardChanged() }
    private val poll = object : Runnable { override fun run() { refreshQueue(); handler.postDelayed(this, 1500L) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(this@JarvisPrismDownloadActivity.background) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10)) }
        header.addView(TextView(this).apply { text = "‹"; textSize = 34f; setTextColor(primary); setOnClickListener { finish() } }, LinearLayout.LayoutParams(dp(42), dp(48)))
        header.addView(TextView(this).apply { text = "Social Download"; textSize = 18f; setTextColor(primary); setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        scrollContainer = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(0, 0, 0, dp(16)) }
        bodyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(40)); clipChildren = false }
        scrollContainer.addView(bodyContainer); root.addView(scrollContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        val scroll = scrollContainer
        val body = bodyContainer
        advancedPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val advancedBody = advancedPanel
        body.addView(label("PASTE LINK", 13, secondary, true))
        urlInput = field("Paste video, reel, image or PDF link", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        hfRepoInput = field("Hugging Face repository ID", InputType.TYPE_CLASS_TEXT)
        hfTokenInput = field("Hugging Face read token · optional, encrypted on device",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        ftpUserInput = field("FTP/FTPS username · optional for anonymous servers", InputType.TYPE_CLASS_TEXT)
        ftpPasswordInput = field("FTP/FTPS password · encrypted on device",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val linkRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        linkRow.addView(urlInput, LinearLayout.LayoutParams(0, dp(56), 1f))
        linkRow.addView(button("Search") { searchSocialLink() }, LinearLayout.LayoutParams(dp(104), dp(56)).apply { leftMargin = dp(8) })
        body.addView(linkRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        platformDetectionLabel = label("Paste a link and tap Search.", 13, secondary, true).apply { setPadding(dp(4), dp(12), dp(4), dp(8)) }
        body.addView(platformDetectionLabel)
        mediaPreview = android.webkit.WebView(this).apply {
            visibility = View.GONE
            setBackgroundColor(surface)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            if (android.os.Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
                    val scheme = request.url.scheme?.lowercase()
                    return scheme != "http" && scheme != "https"
                }
            }
            webChromeClient = android.webkit.WebChromeClient()
        }
        body.addView(mediaPreview, LinearLayout.LayoutParams(-1, dp(220)).apply { bottomMargin = dp(10) })
        mediaActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        mediaChoices = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER }
        mediaChoices.addView(button("Video") { selectedMediaType = "video"; updateMediaChoiceLabel() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        mediaChoices.addView(button("Audio Only") { selectedMediaType = "audio"; updateMediaChoiceLabel() }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(8) })
        mediaActions.addView(mediaChoices)
        mediaActions.addView(button("Download Now") { startSelectedSocialDownload() }, buttonParams())
        liveProgressLabel = label("Your download progress will appear here.", 12, secondary, false)
        liveProgressLabel.setPadding(dp(4), dp(10), dp(4), dp(4))
        liveProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0; visibility = View.GONE }
        mediaActions.addView(liveProgressLabel)
        mediaActions.addView(liveProgressBar, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(4); bottomMargin = dp(10) })
        body.addView(mediaActions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        urlInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (::platformDetectionLabel.isInitialized) {
                    platformDetectionLabel.text = "Tap Search to identify the platform and preview the link."
                    mediaPreview.visibility = View.GONE
                    mediaActions.visibility = View.GONE
                }
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        clipboardMonitorInput = CheckBox(this).apply {
            text = "Monitor clipboard while Download Manager is open"
            textSize = 13f
            setTextColor(primary)
            isChecked = prefs.getBoolean("clipboard_monitor_foreground", false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("clipboard_monitor_foreground", checked).apply()
                updateClipboardMonitoring()
            }
        }
        advancedBody.addView(clipboardMonitorInput)
        advancedBody.addView(label("Foreground-only monitoring: supported links are filled into the URL field for review; downloads never start automatically.", 11, secondary, false))
        autoStartSharedLinksInput = CheckBox(this).apply {
            text = "Automatically start downloads received from other apps"
            textSize = 13f
            setTextColor(primary)
            isChecked = prefs.getBoolean("auto_start_shared_links", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("auto_start_shared_links", checked).apply()
            }
        }
        advancedBody.addView(autoStartSharedLinksInput)
        advancedBody.addView(label("When enabled, sharing a supported download URL to ChatWork adds it to the queue and starts it immediately. Turn this off to review shared links first.", 11, secondary, false))
        advancedBody.addView(button("Receive from other apps · How it works") { showReceiveHelp() }, buttonParams())
        categoryInput = field("Category · General / Models / Videos / Music", InputType.TYPE_CLASS_TEXT).apply { setText("General") }
        scheduleDelayInput = field("Schedule delay in minutes · 0 = start now", InputType.TYPE_CLASS_NUMBER).apply { setText("0") }
        advancedBody.addView(categoryInput, fieldParams())
        advancedBody.addView(scheduleDelayInput, fieldParams())
        advancedBody.addView(button("Choose schedule date & time") { chooseScheduleDateTime() }, buttonParams())
        proxyHostInput = field("Proxy host · optional", InputType.TYPE_CLASS_TEXT).apply {
            setText(prefs.getString("http_proxy_host", "").orEmpty())
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    prefs.edit().putString("http_proxy_host", s?.toString()?.trim().orEmpty()).apply()
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        proxyPortInput = field("Proxy port · optional", InputType.TYPE_CLASS_NUMBER).apply {
            setText(prefs.getInt("http_proxy_port", 0).takeIf { it > 0 }?.toString().orEmpty())
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    prefs.edit().putInt("http_proxy_port", s?.toString()?.toIntOrNull() ?: 0).apply()
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        advancedBody.addView(proxyHostInput, fieldParams())
        advancedBody.addView(proxyPortInput, fieldParams())
        val savedProxyCredentials = runCatching { PrismProxyCredentialVault.read(this) }.getOrNull()
        proxyUsernameInput = field("Proxy username · optional", InputType.TYPE_CLASS_TEXT).apply {
            setText(savedProxyCredentials?.username.orEmpty())
        }
        proxyPasswordInput = field("Proxy password · encrypted on this device", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            setText(savedProxyCredentials?.password.orEmpty())
        }
        val persistProxyCredentials: () -> Unit = {
            runCatching { PrismProxyCredentialVault.save(this, proxyUsernameInput.text.toString(), proxyPasswordInput.text.toString()) }
            Unit
        }
        proxyUsernameInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = persistProxyCredentials()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        proxyPasswordInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = persistProxyCredentials()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        advancedBody.addView(proxyUsernameInput, fieldParams())
        advancedBody.addView(proxyPasswordInput, fieldParams())
        proxyTypeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisPrismDownloadActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("HTTP proxy", "SOCKS5 proxy"))
            setSelection(if (prefs.getString("http_proxy_type", "http") == "socks5") 1 else 0)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putString("http_proxy_type", if (position == 1) "socks5" else "http").apply()
                }
            }
        }
        advancedBody.addView(proxyTypeSpinner, fieldParams())
        advancedBody.addView(label("Proxy credentials are encrypted with Android Keystore. Routing is applied only by workers that support the selected proxy protocol; unsupported routes fail clearly.", 11, secondary, false).apply { tag = "prism:proxy" })
        autoCleanupInput = CheckBox(this).apply { text = "Auto-delete completed files and queue entries after 30 days"; textSize = 13f; setTextColor(primary); isChecked = prefs.getBoolean("auto_cleanup_30d", false); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("auto_cleanup_30d", checked).apply() } }
        advancedBody.addView(autoCleanupInput)
        advancedBody.addView(label("Off by default. When enabled, only the exact saved MediaStore/SAF file is deleted after 30 days. Keep in list protects an item; unsupported destinations or failed deletions are retained.", 11, secondary, false))
        batchUrlsInput = field("Batch URLs · one per line · ranges [001-050] · max 50", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
            setSingleLine(false); minLines = 3; maxLines = 5
            gravity = android.view.Gravity.TOP
        }
        advancedBody.addView(batchUrlsInput, LinearLayout.LayoutParams(-1, dp(112)).apply { topMargin = dp(6) })
        batchUrlsInput.tag = "prism:batch"
        advancedBody.addView(button("Add Batch URLs") { addBatchDownloads() }, buttonParams())
        siteGrabberInput = field("Site Grabber · same-site crawl · max 10 pages / depth 2", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        advancedBody.addView(siteGrabberInput, fieldParams())
        advancedBody.addView(button("Grab Download Links") { grabSiteLinks() }, buttonParams())
        advancedBody.addView(label("FTP / FTPS LOGIN · OPTIONAL", 11, secondary, true).apply { tag = "prism:ftp"; setPadding(0, dp(12), 0, 0) })
        advancedBody.addView(label("FTP is unencrypted; use FTPS whenever the server supports it.", 11, secondary, false))
        advancedBody.addView(ftpUserInput, fieldParams())
        advancedBody.addView(ftpPasswordInput, fieldParams())
        advancedBody.addView(button("Save FTP/FTPS Credentials Securely") { saveFtpCredentials() }, buttonParams())
        advancedBody.addView(button("Clear FTP/FTPS Credentials for Host") { clearFtpCredentials() }, buttonParams())
        advancedBody.addView(button("Install Torrent Engine · aria2") { installTorrentEngine() }, buttonParams())
        torrentFilesInput = field("Torrent file selection · 1,3-5 · blank = all", InputType.TYPE_CLASS_TEXT).apply { tag = "prism:torrent"
            setText(prefs.getString("torrent_file_selection", "").orEmpty())
            addTextChangedListener(simplePreferenceWatcher("torrent_file_selection"))
        }
        torrentTrackersInput = field("Additional torrent trackers · one URL per line", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
            setSingleLine(false); minLines = 2; maxLines = 4
            setText(prefs.getString("torrent_trackers", "").orEmpty())
            addTextChangedListener(simplePreferenceWatcher("torrent_trackers"))
        }
        advancedBody.addView(torrentFilesInput, fieldParams())
        advancedBody.addView(torrentTrackersInput, fieldParams())
        hfMirrorInput = field("Hugging Face mirror · huggingface.co or hf-mirror.com", InputType.TYPE_CLASS_TEXT).apply {
            setText(prefs.getString("hf_mirror_base", "https://huggingface.co").orEmpty())
            addTextChangedListener(simplePreferenceWatcher("hf_mirror_base"))
        }
        advancedBody.addView(label("HUGGING FACE MODEL · enter owner/repository", 11, secondary, true).apply { tag = "prism:huggingface"; setPadding(0, dp(14), 0, 0) })
        advancedBody.addView(hfRepoInput, fieldParams())
        advancedBody.addView(hfMirrorInput, fieldParams())
        advancedBody.addView(hfTokenInput, fieldParams())
        advancedBody.addView(button("Save Hugging Face Token Securely") { saveHuggingFaceToken() }, buttonParams())
        advancedBody.addView(button("Clear Saved Hugging Face Token") {
            PrismHuggingFaceTokenVault.clear(this)
            hfTokenInput.setText("")
            Toast.makeText(this, "Saved Hugging Face token cleared.", Toast.LENGTH_SHORT).show()
        }, buttonParams())
        advancedBody.addView(button("Search Hugging Face Models") { searchHuggingFaceModels() }, buttonParams())
        advancedBody.addView(button("Browse Hugging Face Model Files") { browseHuggingFaceModels() }, buttonParams())
        nameInput = field("File name (optional)", InputType.TYPE_CLASS_TEXT)
        shaInput = field("Final file SHA-256 · optional", InputType.TYPE_CLASS_TEXT)
        connectionsInput = field("Connections: 8 (1–32)", InputType.TYPE_CLASS_NUMBER).apply { setText("8") }
        speedLimitInput = field("Speed limit KB/s · 0 = unlimited", InputType.TYPE_CLASS_NUMBER).apply { setText("0") }
        listOf(nameInput, shaInput, connectionsInput, speedLimitInput).forEach { advancedBody.addView(it, fieldParams()) }
        wifiOnlyInput = CheckBox(this).apply {
            text = "Unmetered network only · turn off to allow mobile data"
            textSize = 13f; setTextColor(primary); isChecked = prefs.getBoolean("wifi_only", false)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("wifi_only", checked).apply() }
        }
        advancedBody.addView(wifiOnlyInput)
        destinationLabel = label(destinationDescription(), 12, secondary, false)
        advancedBody.addView(destinationLabel)
        advancedBody.addView(button("Choose Download Folder") { openDestinationPicker() }, buttonParams())
        advancedBody.addView(button("Use Default Downloads Folder") { clearDestination() }, buttonParams())
        // Primary action is kept visible; advanced controls are collapsed below.
        advancedBody.addView(label("VIDEO / AUDIO DOWNLOADS", 11, secondary, true).apply { tag = "prism:video"; setPadding(0, dp(16), 0, 0) })
        videoToolsStatus = label("Video downloads use yt-dlp and FFmpeg inside ChatWork's Debian environment.", 11, secondary, false)
        advancedBody.addView(videoToolsStatus)
        advancedBody.addView(button("Install Video Tools · yt-dlp + FFmpeg") { installVideoTools() }, buttonParams())
        advancedBody.addView(button("Video MP4") { addDownload("video") }, buttonParams())
        advancedBody.addView(button("Download Playlist ZIP") { addDownload("playlist") }, buttonParams())
        advancedBody.addView(button("Audio Only · MP3") { addDownload("audio") }, buttonParams())
        advancedBody.addView(label("Playlist mode packages downloaded media and requested subtitle files into one ZIP.", 11, secondary, false))
        advancedBody.addView(label("VIDEO QUALITY", 11, secondary, true).apply { setPadding(0, dp(12), 0, 0) })
        videoQualitySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisPrismDownloadActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Best", "8K HDR", "8K (4320p)", "4K (2160p)", "1440p", "1080p", "720p", "480p", "360p"))
        }
        advancedBody.addView(videoQualitySpinner, fieldParams())
        audioQualitySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisPrismDownloadActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Best audio", "High audio", "Medium audio", "Low audio"))
        }
        subtitleCheckBox = CheckBox(this).apply {
            text = "Download and embed subtitles in video"
            textSize = 13f; setTextColor(primary)
        }
        advancedBody.addView(subtitleCheckBox)
        embedChaptersInput = CheckBox(this).apply {
            text = "Embed chapters in downloaded video"
            textSize = 13f; setTextColor(primary)
            isChecked = prefs.getBoolean("video_embed_chapters", true)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("video_embed_chapters", checked).apply() }
        }
        advancedBody.addView(embedChaptersInput)
        sponsorBlockInput = CheckBox(this).apply {
            text = "Remove SponsorBlock segments when available"
            textSize = 13f; setTextColor(primary)
            isChecked = prefs.getBoolean("video_sponsorblock_remove", true)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("video_sponsorblock_remove", checked).apply() }
        }
        advancedBody.addView(sponsorBlockInput)
        advancedBody.addView(label("8K/HDR depends on the source formats and device storage. SponsorBlock requires supported yt-dlp metadata and an internet connection.", 11, secondary, false))
        subtitleLanguagesInput = field("Subtitle languages · en,hi", InputType.TYPE_CLASS_TEXT).apply { setText("en,hi") }
        advancedBody.addView(subtitleLanguagesInput, fieldParams())
        advancedBody.addView(label("JARVIS INTEGRATION", 11, secondary, true))
        advancedBody.addView(label("Optional local-only control bridge for JARVIS and CLI tools.", 11, secondary, false))
        advancedBody.addView(button("Enable Local JARVIS MCP / CLI") { startLocalMcpBridge() }, buttonParams())
        advancedBody.addView(button("Stop Local MCP / CLI Bridge") { stopLocalMcpBridge() }, buttonParams())
        body.addView(label("DOWNLOAD PROGRESS", 13, secondary, true).apply { setPadding(0, dp(18), 0, dp(8)) })
        val queueControls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        queueControls.addView(button("Start All") { startAllDownloads() }, buttonParams())
        queueControls.addView(button("Pause All") { pauseAllDownloads() }, buttonParams())
        queueControls.addView(button("Resume All") { resumeAllDownloads() }, buttonParams())
        advancedBody.addView(queueControls, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        val selectionControls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        selectionControls.addView(button("Select All") { selectVisibleDownloads() }, buttonParams())
        selectionControls.addView(button("Pause Selected") { pauseSelectedDownloads() }, buttonParams())
        selectionControls.addView(button("Remove Selected") { removeSelectedDownloads() }, buttonParams())
        advancedBody.addView(selectionControls, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        categoryFilter = Spinner(this).apply {
            contentDescription = "Filter downloads by category"
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(list)
        setContentView(root)
        consumeSharedLink(intent)
        scheduleCleanupWorker()
        loadItems()
        refreshCategoryFilter()
        renderQueue()
        handler.post(poll)
    }

    private fun showSectionMenu() {
        val entries = arrayOf(
            "Add Download",
            "Video / Audio",
            "Download Queue & History",
            "Batch URLs & Site Grabber",
            "FTP / FTPS Login",
            "Torrent Settings",
            "Hugging Face Models",
            "Proxy & Advanced Settings",
            "Receive from other apps"
        )
        val tags = arrayOf("prism:download", "prism:video", "prism:queue", "prism:batch", "prism:ftp", "prism:torrent", "prism:huggingface", "prism:proxy", "prism:download")
        AlertDialog.Builder(this)
            .setTitle("Download Manager")
            .setItems(entries) { _, index ->
                if (entries[index] == "Receive from other apps") {
                    showReceiveHelp()
                    return@setItems
                }
                val target = bodyContainer.findViewWithTag<View>(tags[index])
                if (target != null) {
                    if (target.parent != bodyContainer) advancedPanel.visibility = View.VISIBLE
                    scrollContainer.post {
                        val location = IntArray(2)
                        target.getLocationInWindow(location)
                        val containerLocation = IntArray(2)
                        scrollContainer.getLocationInWindow(containerLocation)
                        scrollContainer.smoothScrollTo(0, (location[1] - containerLocation[1] + scrollContainer.scrollY).coerceAtLeast(0))
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showReceiveHelp() {
        AlertDialog.Builder(this)
            .setTitle("Receive downloads from other apps")
            .setMessage(
                "In your browser or another app, tap Share and choose ChatWork. Supported links are added to the queue and start automatically when auto-start is enabled. " +
                "You can also open supported HTTP, HTTPS, FTP, FTPS, torrent or magnet links with ChatWork. " +
                "For copied links, use Paste from Clipboard. Advanced options are available under More Settings."
            )
            .setPositiveButton("Go to Add Download") { _, _ ->
                val target = bodyContainer.findViewWithTag<View>("prism:download")
                if (target != null) scrollContainer.post { scrollContainer.smoothScrollTo(0, target.top) }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun simplePreferenceWatcher(key: String) = object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            prefs.edit().putString(key, s?.toString().orEmpty()).apply()
        }
        override fun afterTextChanged(s: android.text.Editable?) = Unit
    }

    private fun grabSiteLinks() {
        val pageUrl = siteGrabberInput.text.toString().trim()
        if (!PrismDownloadPolicy.isSupportedHttpUrl(pageUrl)) {
            Toast.makeText(this, "Enter a valid HTTP or HTTPS page URL.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Crawling up to 10 same-site pages (depth 2)…", Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = runCatching { PrismSiteCrawler.crawl(pageUrl, maxPages = 10, maxDepth = 2) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val crawl = result.getOrNull()
                if (crawl == null) {
                    AlertDialog.Builder(this).setTitle("Site Grabber")
                        .setMessage(result.exceptionOrNull()?.message ?: "Could not crawl this site.")
                        .setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }
                if (crawl.links.isEmpty()) {
                    Toast.makeText(this, "Scanned ${crawl.pagesScanned} page(s); no supported download links were found.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val checked = BooleanArray(crawl.links.size)
                val labels = crawl.links.map { link -> link.label + "\n" + link.url }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Review ${crawl.links.size} links · ${crawl.pagesScanned} pages scanned")
                    .setMultiChoiceItems(labels, checked) { _, index, selected -> checked[index] = selected }
                    .setPositiveButton("Add selected") { _, _ ->
                        val chosen = crawl.links.filterIndexed { index, _ -> checked[index] }
                        val existing = batchUrlsInput.text.toString().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                        batchUrlsInput.setText((existing + chosen.map { it.url }).distinct().take(50).joinToString("\n"))
                        Toast.makeText(this, "Added ${chosen.size} link(s) to batch review. Downloads have not started.", Toast.LENGTH_LONG).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun chooseScheduleDateTime() {
        val now = java.util.Calendar.getInstance()
        android.app.DatePickerDialog(this, { _, year, month, day ->
            val current = java.util.Calendar.getInstance()
            android.app.TimePickerDialog(this, { _, hour, minute ->
                val selected = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.YEAR, year)
                    set(java.util.Calendar.MONTH, month)
                    set(java.util.Calendar.DAY_OF_MONTH, day)
                    set(java.util.Calendar.HOUR_OF_DAY, hour)
                    set(java.util.Calendar.MINUTE, minute)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis
                val remaining = selected - System.currentTimeMillis()
                if (remaining <= 0L) {
                    Toast.makeText(this, "Choose a future date and time.", Toast.LENGTH_LONG).show()
                    return@TimePickerDialog
                }
                val delayMinutes = (remaining + 59_999L) / 60_000L
                if (delayMinutes > 525600L) {
                    Toast.makeText(this, "Schedule must be within the next 365 days.", Toast.LENGTH_LONG).show()
                    return@TimePickerDialog
                }
                scheduleDelayInput.setText(delayMinutes.toString())
                Toast.makeText(this, "Scheduled for " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(selected)), Toast.LENGTH_LONG).show()
            }, current.get(java.util.Calendar.HOUR_OF_DAY), current.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(this)).show()
        }, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH), now.get(java.util.Calendar.DAY_OF_MONTH)).show()
    }

    private fun pasteClipboardLink() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val value = runCatching { clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty() }.getOrDefault("")
        val candidate = value.lineSequence().map { it.trim() }.firstOrNull {
            PrismDownloadPolicy.isSupportedDownloadUrl(it)
        }
        if (candidate != null) {
            urlInput.setText(candidate)
            Toast.makeText(this, "Link pasted. Review it before starting.", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(this, "No supported download link found in clipboard.", Toast.LENGTH_SHORT).show()
    }


    private fun onClipboardChanged() {
        if (!activityResumed || !::clipboardMonitorInput.isInitialized || !clipboardMonitorInput.isChecked) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val value = runCatching {
            clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        }.getOrDefault("")
        val candidate = value.lineSequence().map { it.trim() }.firstOrNull {
            PrismDownloadPolicy.isSupportedDownloadUrl(it)
        } ?: return
        if (candidate == lastClipboardCandidate || candidate == urlInput.text.toString()) return
        lastClipboardCandidate = candidate
        urlInput.setText(candidate)
        Toast.makeText(this, "Download link detected in clipboard. Review it before starting.", Toast.LENGTH_LONG).show()
    }

    private fun updateClipboardMonitoring() {
        if (!::clipboardMonitorInput.isInitialized) return
        val shouldListen = activityResumed && clipboardMonitorInput.isChecked
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        if (shouldListen && !clipboardListenerRegistered) {
            clipboard.addPrimaryClipChangedListener(clipboardListener)
            clipboardListenerRegistered = true
        } else if (!shouldListen && clipboardListenerRegistered) {
            clipboard.removePrimaryClipChangedListener(clipboardListener)
            clipboardListenerRegistered = false
        }
    }

    private fun consumeSharedLink(source: Intent?) {
        if (source == null) return
        val sharedTexts = mutableListOf<String>()
        when (source.action) {
            Intent.ACTION_SEND -> {
                sharedTexts += source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                sharedTexts += source.dataString.orEmpty()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                sharedTexts += source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                @Suppress("DEPRECATION")
                val extras = runCatching {
                    source.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT).orEmpty()
                }.getOrDefault(arrayListOf())
                sharedTexts += extras.map { it.toString() }
            }
            Intent.ACTION_VIEW -> sharedTexts += source.dataString.orEmpty()
        }
        source.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                val item = clip.getItemAt(index)
                sharedTexts += item.text?.toString().orEmpty()
                sharedTexts += item.uri?.toString().orEmpty()
            }
        }
        val candidate = sharedTexts.asSequence()
            .flatMap { it.lineSequence() }
            .map { it.trim() }
            .mapNotNull { text ->
                Regex("""(?:https?|ftps?)://[^\s<>"']+|magnet:\?[^\s<>"']+""", RegexOption.IGNORE_CASE)
                    .find(text)?.value?.trimEnd('.', ',', ';', ')', ']', '}')
            }
            .firstOrNull { PrismDownloadPolicy.isSupportedDownloadUrl(it) }
        if (candidate != null) {
            urlInput.setText(candidate)
            if (source.getBooleanExtra(EXTRA_SOCIAL_DOWNLOAD, false)) {
                val requestedType = source.getStringExtra(EXTRA_DOWNLOAD_TYPE).orEmpty().ifBlank { "file" }
                nameInput.setText(source.getStringExtra(EXTRA_DOWNLOAD_NAME).orEmpty())
                val requestedQuality = source.getStringExtra(EXTRA_VIDEO_QUALITY).orEmpty()
                val qualityIndex = (0 until videoQualitySpinner.count).firstOrNull { videoQualitySpinner.getItemAtPosition(it).toString().equals(requestedQuality, ignoreCase = true) } ?: 0
                videoQualitySpinner.setSelection(qualityIndex)
                addDownload(requestedType)
                Toast.makeText(this, "Social media download added to queue.", Toast.LENGTH_LONG).show()
            } else if (::autoStartSharedLinksInput.isInitialized && autoStartSharedLinksInput.isChecked) {
                val detectedType = if (PrismPlatformDetector.detect(candidate) != null) "video" else "file"
                addDownload(detectedType)
                Toast.makeText(this, if (detectedType == "video") "Platform link detected · video download started." else "Shared link received · download started.", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Link received from another app. Review it, then tap Start Download.", Toast.LENGTH_LONG).show()
            }
        } else if (sharedTexts.any { it.startsWith("content://", true) }) {
            Toast.makeText(this, "A shared local file was received, but this manager currently accepts download URLs, not importing another app's private file.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeSharedLink(intent)
    }

    private fun searchHuggingFaceModels() {
        val raw = hfRepoInput.text.toString().trim()
        val query = if (raw.startsWith("https://huggingface.co/", true)) {
            runCatching { java.net.URI(raw).path.trim('/').replace('/', ' ') }.getOrDefault("")
        } else raw
        if (query.length < 2) {
            Toast.makeText(this, "Enter a model search phrase (for example: whisper or qwen).", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Searching Hugging Face models…", Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = runCatching {
                PrismHuggingFaceResolver.searchModels(query, PrismHuggingFaceTokenVault.read(this))
            }
            runOnUiThread {
                val models = result.getOrNull()
                if (models == null) {
                    AlertDialog.Builder(this).setTitle("Hugging Face search")
                        .setMessage(result.exceptionOrNull()?.message ?: "Could not search models.")
                        .setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }
                if (models.isEmpty()) {
                    Toast.makeText(this, "No matching models found.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val labels = models.map { model ->
                    model.id + " · " + String.format(java.util.Locale.US, "%,d downloads", model.downloads)
                }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Choose a model")
                    .setItems(labels) { _, index ->
                        hfRepoInput.setText(models[index].id)
                        Toast.makeText(this, "Model selected. Tap Browse Hugging Face Model Files.", Toast.LENGTH_LONG).show()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        }
    }

    private fun installTorrentEngine() {
        val runner = JarvisLinuxCommandRunner(this)
        if (!runner.isDebianInstalled()) {
            Toast.makeText(this, "Install Debian ARM64 first from Download Models > CODING.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Installing aria2 torrent engine inside ChatWork…", Toast.LENGTH_LONG).show()
        executor.execute {
            val result = runCatching {
                runner.installPackages(
                    listOf("aria2", "zip"),
                    approved = true,
                    cancellation = JarvisAgentCancellation { Thread.currentThread().isInterrupted },
                    onOutput = { chunk -> runOnUiThread { destinationLabel.text = chunk.trim().takeLast(180) } }
                )
            }
            runOnUiThread {
                result.onSuccess {
                    destinationLabel.text = destinationDescription()
                    Toast.makeText(this, "Torrent engine installed in ChatWork.", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "Could not install torrent engine.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun saveFtpCredentials() {
        val parsed = runCatching { java.net.URI(urlInput.text.toString().trim()) }.getOrNull()
        val host = parsed?.host?.takeIf { parsed.scheme.equals("ftp", true) || parsed.scheme.equals("ftps", true) }
        if (host.isNullOrBlank()) {
            Toast.makeText(this, "Enter an FTP or FTPS URL first.", Toast.LENGTH_LONG).show()
            return
        }
        val username = ftpUserInput.text.toString()
        val password = ftpPasswordInput.text.toString()
        if (username.isBlank() && password.isBlank()) {
            Toast.makeText(this, "Enter an FTP username or password.", Toast.LENGTH_LONG).show()
            return
        }
        runCatching { PrismFtpCredentialVault.save(this, host, username, password) }
            .onSuccess {
                ftpPasswordInput.setText("")
                Toast.makeText(this, "FTP credentials encrypted and saved for this host.", Toast.LENGTH_LONG).show()
            }
            .onFailure {
                Toast.makeText(this, it.message ?: "Could not save FTP credentials.", Toast.LENGTH_LONG).show()
            }
    }

    private fun clearFtpCredentials() {
        val parsed = runCatching { java.net.URI(urlInput.text.toString().trim()) }.getOrNull()
        val host = parsed?.host?.takeIf { parsed.scheme.equals("ftp", true) || parsed.scheme.equals("ftps", true) }
        if (host.isNullOrBlank()) {
            Toast.makeText(this, "Enter the FTP/FTPS host first.", Toast.LENGTH_LONG).show()
            return
        }
        PrismFtpCredentialVault.clear(this, host)
        ftpUserInput.setText("")
        ftpPasswordInput.setText("")
        Toast.makeText(this, "Saved FTP credentials cleared for this host.", Toast.LENGTH_SHORT).show()
    }

    private fun saveHuggingFaceToken() {
        val token = hfTokenInput.text.toString().trim()
        if (token.isBlank()) {
            Toast.makeText(this, "Enter a Hugging Face read token first.", Toast.LENGTH_LONG).show()
            return
        }
        runCatching { PrismHuggingFaceTokenVault.save(this, token) }
            .onSuccess {
                hfTokenInput.setText("")
                Toast.makeText(this, "Token encrypted with Android Keystore and saved on this device.", Toast.LENGTH_LONG).show()
            }
            .onFailure {
                Toast.makeText(this, it.message ?: "Could not save token securely.", Toast.LENGTH_LONG).show()
            }
    }

    private fun browseHuggingFaceModels() {
        val repository = hfRepoInput.text.toString().trim()
        if (repository.isBlank()) {
            Toast.makeText(this, "Enter a public Hugging Face model repository.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Loading public model files…", Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = runCatching {
                PrismHuggingFaceResolver.listPublicFiles(repository, PrismHuggingFaceTokenVault.read(this))
            }
            runOnUiThread {
                val files = result.getOrNull()
                if (files == null) {
                    AlertDialog.Builder(this)
                        .setTitle("Hugging Face")
                        .setMessage(result.exceptionOrNull()?.message ?: "Could not load model files.")
                        .setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }
                if (files.isEmpty()) {
                    Toast.makeText(this, "No downloadable files found in this public model.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val labels = files.map { file ->
                    file.path + " · " + formatBytes(file.sizeBytes)
                }.toTypedArray()
                fun useModelFile(selected: PrismHuggingFaceResolver.ModelFile) {
                    runCatching {
                        urlInput.setText(PrismHuggingFaceResolver.resolveUrl(repository, selected.path, hfMirrorInput.text.toString().trim()))
                        nameInput.setText(selected.path.substringAfterLast('/'))
                        shaInput.setText(selected.sha256)
                        Toast.makeText(this, "Selected ${selected.path} · ${formatBytes(selected.sizeBytes)}. Review network policy, then tap Start Download.", Toast.LENGTH_LONG).show()
                    }.onFailure { Toast.makeText(this, it.message ?: "Invalid Hugging Face mirror.", Toast.LENGTH_LONG).show() }
                }
                AlertDialog.Builder(this)
                    .setTitle("Choose model file · " + files.size + " shown")
                    .setItems(labels) { _, index -> useModelFile(files[index]) }
                    .setPositiveButton("Auto-select best") { _, _ ->
                        val best = PrismHuggingFaceResolver.chooseBestModelFile(files)
                        if (best == null) Toast.makeText(this, "No supported model weight file was found.", Toast.LENGTH_LONG).show()
                        else useModelFile(best)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun addDownload() = addDownload("file")

    private fun searchSocialLink() {
        val url = urlInput.text.toString().trim()
        if (!PrismDownloadPolicy.isSupportedDownloadUrl(url)) {
            Toast.makeText(this, "Paste a valid supported video, image, audio or file URL.", Toast.LENGTH_LONG).show()
            return
        }
        val platform = PrismPlatformDetector.detect(url)
        val path = runCatching { Uri.parse(url).path.orEmpty().lowercase() }.getOrDefault("")
        selectedMediaType = when {
            path.endsWith(".mp3") || path.endsWith(".m4a") || path.endsWith(".aac") || path.endsWith(".wav") || path.endsWith(".ogg") -> "audio"
            path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".gif") || path.endsWith(".pdf") || path.endsWith(".zip") -> "file"
            else -> "video"
        }
        val detected = when {
            platform != null -> platform.platform
            path.endsWith(".m3u8") -> "HLS video stream"
            path.endsWith(".mpd") -> "DASH video stream"
            path.isNotBlank() -> "Direct media / file link"
            else -> "Web link"
        }
        platformDetectionLabel.text = "Platform: " + detected + "\nPreview ready · " + selectedMediaType.uppercase(java.util.Locale.ROOT)
        mediaActions.visibility = View.VISIBLE
        mediaChoices.visibility = if (selectedMediaType == "video" || selectedMediaType == "audio") View.VISIBLE else View.GONE
        if (selectedMediaType == "video" || selectedMediaType == "audio") {
            if (videoQualitySpinner.parent != null) (videoQualitySpinner.parent as? android.view.ViewGroup)?.removeView(videoQualitySpinner)
            if (audioQualitySpinner.parent != null) (audioQualitySpinner.parent as? android.view.ViewGroup)?.removeView(audioQualitySpinner)
            val qualityLabel = label("SELECT " + if (selectedMediaType == "video") "VIDEO QUALITY" else "AUDIO QUALITY", 12, secondary, true)
            mediaActions.removeView(mediaActions.findViewWithTag<View>("social_quality_label"))
            qualityLabel.tag = "social_quality_label"
            mediaActions.addView(qualityLabel, mediaActions.indexOfChild(mediaChoices) + 1)
            val qualitySpinner = if (selectedMediaType == "video") videoQualitySpinner else audioQualitySpinner
            mediaActions.addView(qualitySpinner, mediaActions.indexOfChild(qualityLabel) + 1)
        } else {
            mediaActions.findViewWithTag<View>("social_quality_label")?.let { mediaActions.removeView(it) }
            (videoQualitySpinner.parent as? android.view.ViewGroup)?.removeView(videoQualitySpinner)
            (audioQualitySpinner.parent as? android.view.ViewGroup)?.removeView(audioQualitySpinner)
        }
        val isWebPreview = url.startsWith("http://", true) || url.startsWith("https://", true)
        mediaPreview.visibility = if (isWebPreview) View.VISIBLE else View.GONE
        if (isWebPreview) mediaPreview.loadUrl(url)
        updateMediaChoiceLabel()
    }

    private fun updateMediaChoiceLabel() {
        if (!::platformDetectionLabel.isInitialized) return
        val kind = when (selectedMediaType) {
            "video" -> "Video selected"
            "audio" -> "Audio only selected"
            else -> "File selected"
        }
        val current = platformDetectionLabel.text.toString().substringBefore("\n")
        platformDetectionLabel.text = current + "\n" + kind + " · Preview above"
        if (::liveProgressLabel.isInitialized && liveProgressLabel.text.toString().startsWith("Your download progress")) {
            liveProgressLabel.text = "Ready · " + kind
        }
    }

    private fun startSelectedSocialDownload() {
        when (selectedMediaType) {
            "video", "audio" -> addDownload(selectedMediaType)
            else -> addDownload("file")
        }
    }

    private fun startSmartDownload() {
        val url = urlInput.text.toString().trim()
        val platform = PrismPlatformDetector.detect(url)
        if (platform != null) {
            AlertDialog.Builder(this)
                .setTitle("${platform.platform} detected")
                .setMessage("Choose what to download. yt-dlp will try the platform's supported extractor; availability depends on the post and access permissions.")
                .setItems(arrayOf("Video MP4", "Audio Only · MP3")) { _, index ->
                    addDownload(if (index == 0) "video" else "audio")
                }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            addDownload("file")
        }
    }

    private fun chooseVideoAudioMode() {
        AlertDialog.Builder(this)
            .setTitle("Choose download format")
            .setItems(arrayOf("Video MP4", "Audio Only · MP3")) { _, index ->
                addDownload(if (index == 0) "video" else "audio")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addDownload(downloadType: String) {
        val url = urlInput.text.toString().trim()
        val valid = when {
            url.startsWith("magnet:", true) -> downloadType == "file" && PrismDownloadPolicy.isSupportedTorrentUrl(url)
            downloadType == "file" -> PrismDownloadPolicy.isSupportedDownloadUrl(url)
            else -> PrismDownloadPolicy.isSupportedHttpUrl(url)
        }
        if (!valid) {
            Toast.makeText(this, when (downloadType) {
                "video", "audio", "playlist" -> "Video, playlist and MP3 downloads need a valid HTTP or HTTPS page URL."
                else -> "Enter a valid HTTP(S), FTP(S), .torrent or magnet URL."
            }, Toast.LENGTH_LONG).show()
            return
        }
        if (url.startsWith("magnet:", true) || runCatching { Uri.parse(url).path.orEmpty().endsWith(".torrent", true) }.getOrDefault(false)) {
            val selection = torrentFilesInput.text.toString()
            if (!PrismDownloadPolicy.isValidTorrentFileSelection(selection)) {
                Toast.makeText(this, "Torrent file selection must use valid indexes or ranges, e.g. 1,3-5.", Toast.LENGTH_LONG).show()
                return
            }
            runCatching { PrismDownloadPolicy.normalizeTorrentTrackers(torrentTrackersInput.text.toString()) }
                .onFailure { Toast.makeText(this, it.message ?: "Invalid tracker list.", Toast.LENGTH_LONG).show(); return }
        }
        if (items.any { it.url.equals(url, ignoreCase = true) }) {
            Toast.makeText(this, "This link is already in the download queue.", Toast.LENGTH_LONG).show()
            return
        }
        val sha = shaInput.text.toString().trim().lowercase()
        if (sha.isNotBlank() && !sha.matches(Regex("[a-f0-9]{64}"))) {
            Toast.makeText(this, "SHA-256 must be 64 hexadecimal characters.", Toast.LENGTH_LONG).show(); return
        }
        val defaultName = when (downloadType) {
            "video" -> "video"
            "playlist" -> "playlist.zip"
            "audio" -> "audio"
            else -> if (url.startsWith("magnet:", true)) "torrent-download.zip"
                else url.substringBefore('?').substringAfterLast('/').ifBlank { "download.bin" }
        }
        val name = nameInput.text.toString().trim().ifBlank { defaultName }
        val connections = connectionsInput.text.toString().toIntOrNull()?.coerceIn(1, 32) ?: 8
        val speedLimit = speedLimitInput.text.toString().toLongOrNull() ?: 0L
        if (speedLimit < 0L || speedLimit > 102400L) {
            Toast.makeText(this, "Speed limit must be between 0 and 102400 KB/s.", Toast.LENGTH_LONG).show(); return
        }
        val videoQuality = if (downloadType == "video" || downloadType == "playlist") videoQualitySpinner.selectedItem?.toString()?.lowercase() ?: "best" else "best"
        val audioQuality = when (audioQualitySpinner.selectedItemPosition) { 1 -> "2"; 2 -> "5"; 3 -> "9"; else -> "0" }
        val includeSubtitles = (downloadType == "video" || downloadType == "playlist") && subtitleCheckBox.isChecked
        val subtitleLanguages = if (includeSubtitles) {
            runCatching { PrismVideoDownloadPolicy.normalizeSubtitleLanguages(subtitleLanguagesInput.text.toString().trim()) }
                .getOrElse {
                    Toast.makeText(this, it.message ?: "Invalid subtitle languages.", Toast.LENGTH_LONG).show()
                    return
                }
        } else "en,hi"
        val delayMinutes = scheduleDelayInput.text.toString().toLongOrNull() ?: 0L
        if (delayMinutes !in 0L..525600L) {
            Toast.makeText(this, "Schedule delay must be 0 to 525600 minutes.", Toast.LENGTH_LONG).show()
            return
        }
        val category = PrismDownloadPolicy.normalizeCategory(categoryInput.text.toString())
        val scheduledAt = PrismDownloadPolicy.scheduledAtFromDelayMinutes(delayMinutes)
        val item = Item(UUID.randomUUID().toString(), url, name, sha, connections, speedLimit, false,
            downloadType, videoQuality, subtitleLanguages, includeSubtitles, category, scheduledAt)
        items.add(0, item); saveItems()
        try {
            enqueue(item, audioQuality)
            renderQueue()
            liveProgressLabel.text = "Queued · waiting for mobile data"
            liveProgressBar.visibility = View.VISIBLE
            liveProgressBar.progress = 0
        } catch (failure: Throwable) {
            items.removeAll { it.id == item.id }; saveItems()
            Toast.makeText(this, failure.message ?: "Could not start download.", Toast.LENGTH_LONG).show()
        }
    }

    private fun addBatchDownloads() {
        val urls = runCatching {
            PrismDownloadPolicy.expandBatchPatterns(batchUrlsInput.text.toString().lineSequence().toList())
        }.getOrElse {
            Toast.makeText(this, it.message ?: "Invalid batch URL pattern.", Toast.LENGTH_LONG).show()
            return
        }
        if (urls.isEmpty()) {
            Toast.makeText(this, "Paste one URL per line or use a range such as file[001-010].zip.", Toast.LENGTH_LONG).show()
            return
        }
        val connections = connectionsInput.text.toString().toIntOrNull()?.coerceIn(1, 32) ?: 8
        val speedLimit = speedLimitInput.text.toString().toLongOrNull() ?: 0L
        if (speedLimit < 0L || speedLimit > 102400L) {
            Toast.makeText(this, "Speed limit must be between 0 and 102400 KB/s.", Toast.LENGTH_LONG).show()
            return
        }
        val delayMinutes = scheduleDelayInput.text.toString().toLongOrNull() ?: 0L
        if (delayMinutes !in 0L..525600L) {
            Toast.makeText(this, "Schedule delay must be 0 to 525600 minutes.", Toast.LENGTH_LONG).show()
            return
        }
        val scheduledAt = PrismDownloadPolicy.scheduledAtFromDelayMinutes(delayMinutes)
        val existing = items.map { it.url.lowercase() }.toMutableSet()
        val pending = mutableListOf<Item>()
        var added = 0
        var skipped = 0
        urls.forEach { url ->
            if (!PrismDownloadPolicy.isSupportedDownloadUrl(url) || !existing.add(url.lowercase())) {
                skipped++
                return@forEach
            }
            val parsed = runCatching { Uri.parse(url) }.getOrNull()
            val rawName = if (url.startsWith("magnet:", true)) "torrent-download.zip"
                else parsed?.lastPathSegment?.takeIf { it.isNotBlank() } ?: "download.bin"
            val name = PrismDownloadPolicy.safeFileName(rawName)
            val item = Item(UUID.randomUUID().toString(), url, name, "", connections, speedLimit,
                wifiOnlyInput.isChecked, category = PrismDownloadPolicy.normalizeCategory(categoryInput.text.toString()), scheduledAt = scheduledAt)
            items.add(0, item)
            pending.add(item)
            added++
        }
        if (added > 0) {
            saveItems()
            pending.forEach { enqueue(it) }
            renderQueue()
            batchUrlsInput.setText("")
        }
        Toast.makeText(this, "Added $added download(s). Skipped $skipped invalid or duplicate link(s).", Toast.LENGTH_LONG).show()
    }

    private fun installVideoTools() {
        val runner = JarvisLinuxCommandRunner(this)
        if (!runner.isDebianInstalled()) {
            AlertDialog.Builder(this)
                .setTitle("Embedded Debian required")
                .setMessage("Install Debian ARM64 from Download Models > CODING first. Then return here to install yt-dlp and FFmpeg.")
                .setPositiveButton("Open Linux Environment") { _, _ ->
                    startActivity(Intent(this, JarvisLinuxEnvironmentActivity::class.java))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        videoToolsStatus.text = "Installing yt-dlp and FFmpeg inside ChatWork…"
        executor.execute {
            val output = StringBuilder()
            val result = runCatching {
                runner.installPrismVideoTools(onOutput = { chunk ->
                    synchronized(output) {
                        output.append(chunk)
                        if (output.length > 1800) output.delete(0, output.length - 1200)
                    }
                    runOnUiThread {
                        if (!isFinishing) videoToolsStatus.text = "Installing video tools… " + output.toString().takeLast(160)
                    }
                })
                check(runner.arePrismVideoToolsInstalled()) { "yt-dlp and FFmpeg installation could not be verified." }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (result.isSuccess) {
                    videoToolsStatus.text = "Ready · yt-dlp and FFmpeg installed in ChatWork Debian."
                    Toast.makeText(this, "Video tools installed and verified.", Toast.LENGTH_LONG).show()
                } else {
                    videoToolsStatus.text = result.exceptionOrNull()?.message ?: "Video tool installation failed."
                    Toast.makeText(this, videoToolsStatus.text, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun enqueue(item: Item, audioQuality: String = "0") {
        val isTorrent = item.url.startsWith("magnet:", true) ||
            runCatching { Uri.parse(item.url).path.orEmpty().endsWith(".torrent", true) }.getOrDefault(false)
        val isFtp = item.url.startsWith("ftp://", true) || item.url.startsWith("ftps://", true)
        val isVideo = item.downloadType in setOf("video", "audio", "playlist") ||
            (item.downloadType == "file" && PrismDownloadPolicy.isHlsOrDashManifest(item.url))
        val data = when {
            isVideo -> Data.Builder()
                .putString(PrismVideoDownloadWorker.KEY_ID, item.id)
                .putString(PrismVideoDownloadWorker.KEY_URL, item.url)
                .putString(PrismVideoDownloadWorker.KEY_NAME, item.name)
                .putString(PrismVideoDownloadWorker.KEY_SHA256, item.sha)
                .putBoolean(PrismVideoDownloadWorker.KEY_AUDIO_ONLY, item.downloadType == "audio")
                .putString(PrismVideoDownloadWorker.KEY_AUDIO_QUALITY, audioQuality)
                .putBoolean(PrismVideoDownloadWorker.KEY_PLAYLIST_ZIP, item.downloadType == "playlist")
                .putString(PrismVideoDownloadWorker.KEY_QUALITY, item.videoQuality)
                .putBoolean(PrismVideoDownloadWorker.KEY_EMBED_CHAPTERS, prefs.getBoolean("video_embed_chapters", true))
                .putBoolean(PrismVideoDownloadWorker.KEY_SPONSORBLOCK_REMOVE, prefs.getBoolean("video_sponsorblock_remove", true))
                .putBoolean(PrismVideoDownloadWorker.KEY_DOWNLOAD_SUBTITLES, item.downloadSubtitles)
                .putString(PrismVideoDownloadWorker.KEY_SUBTITLE_LANGUAGES, item.subtitleLanguages)
                .putInt(PrismVideoDownloadWorker.KEY_CONNECTIONS, item.connections)
                .putLong(PrismVideoDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putString(PrismVideoDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .putString(PrismVideoDownloadWorker.KEY_PROXY_HOST, prefs.getString("http_proxy_host", "").orEmpty())
                .putInt(PrismVideoDownloadWorker.KEY_PROXY_PORT, prefs.getInt("http_proxy_port", 0))
                .putString(PrismVideoDownloadWorker.KEY_PROXY_TYPE, prefs.getString("http_proxy_type", "http"))
                .build()
            isTorrent -> Data.Builder()
                .putString(PrismTorrentDownloadWorker.KEY_ID, item.id)
                .putString(PrismTorrentDownloadWorker.KEY_FILE_SELECTION, prefs.getString("torrent_file_selection", "").orEmpty())
                .putStringArray(PrismTorrentDownloadWorker.KEY_EXTRA_TRACKERS, runCatching { PrismDownloadPolicy.normalizeTorrentTrackers(prefs.getString("torrent_trackers", "").orEmpty()).map { it as String? }.toTypedArray() }.getOrDefault(emptyArray<String?>()))
                .putString(PrismTorrentDownloadWorker.KEY_URL, item.url)
                .putString(PrismTorrentDownloadWorker.KEY_NAME, item.name)
                .putString(PrismTorrentDownloadWorker.KEY_SHA256, item.sha)
                .putLong(PrismTorrentDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putInt(PrismTorrentDownloadWorker.KEY_MAX_PEERS, item.connections)
                .putString(PrismTorrentDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .putString(PrismTorrentDownloadWorker.KEY_PROXY_HOST, prefs.getString("http_proxy_host", "").orEmpty())
                .putInt(PrismTorrentDownloadWorker.KEY_PROXY_PORT, prefs.getInt("http_proxy_port", 0))
                .putString(PrismTorrentDownloadWorker.KEY_PROXY_TYPE, prefs.getString("http_proxy_type", "http"))
                .build()
            isFtp -> Data.Builder()
                .putString(PrismFtpDownloadWorker.KEY_ID, item.id)
                .putString(PrismFtpDownloadWorker.KEY_URL, item.url)
                .putString(PrismFtpDownloadWorker.KEY_NAME, item.name)
                .putString(PrismFtpDownloadWorker.KEY_SHA256, item.sha)
                .putLong(PrismFtpDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putString(PrismFtpDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .putString(PrismFtpDownloadWorker.KEY_PROXY_HOST, prefs.getString("http_proxy_host", "").orEmpty())
                .putInt(PrismFtpDownloadWorker.KEY_PROXY_PORT, prefs.getInt("http_proxy_port", 0))
                .putString(PrismFtpDownloadWorker.KEY_PROXY_TYPE, prefs.getString("http_proxy_type", "http"))
                .build()
            else -> Data.Builder()
                .putString(PrismHttpDownloadWorker.KEY_ID, item.id)
                .putString(PrismHttpDownloadWorker.KEY_URL, item.url)
                .putString(PrismHttpDownloadWorker.KEY_NAME, item.name)
                .putString(PrismHttpDownloadWorker.KEY_SHA256, item.sha)
                .putInt(PrismHttpDownloadWorker.KEY_CONNECTIONS, item.connections)
                .putLong(PrismHttpDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putString(PrismHttpDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .putString(PrismHttpDownloadWorker.KEY_PROXY_HOST, prefs.getString("http_proxy_host", "").orEmpty())
                .putInt(PrismHttpDownloadWorker.KEY_PROXY_PORT, prefs.getInt("http_proxy_port", 0))
                .putString(PrismHttpDownloadWorker.KEY_PROXY_TYPE, prefs.getString("http_proxy_type", "http"))
                .build()
        }
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.METERED).build()
        val request = when {
            isVideo -> OneTimeWorkRequestBuilder<PrismVideoDownloadWorker>()
                .setInputData(data).setConstraints(constraints).setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
            isTorrent -> OneTimeWorkRequestBuilder<PrismTorrentDownloadWorker>()
                .setInputData(data).setConstraints(constraints).setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
            isFtp -> OneTimeWorkRequestBuilder<PrismFtpDownloadWorker>()
                .setInputData(data).setConstraints(constraints).setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
            else -> OneTimeWorkRequestBuilder<PrismHttpDownloadWorker>()
                .setInputData(data).setConstraints(constraints).setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
        }
        WorkManager.getInstance(this).enqueueUniqueWork(workName(item), ExistingWorkPolicy.REPLACE, request)
    }

    private fun openDestinationPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_DESTINATION)
    }

    @Deprecated("Uses the system folder picker for broad Android compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_DESTINATION || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val persisted = runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        if (persisted.isFailure) {
            Toast.makeText(this, "Could not keep access to that folder. Choose another folder.", Toast.LENGTH_LONG).show()
            return
        }
        prefs.edit().putString("destination_tree_uri", uri.toString()).apply()
        if (::destinationLabel.isInitialized) destinationLabel.text = destinationDescription()
        Toast.makeText(this, "Download folder selected.", Toast.LENGTH_SHORT).show()
    }

    private fun clearDestination() {
        val old = prefs.getString("destination_tree_uri", "").orEmpty()
        if (old.isNotBlank()) runCatching {
            contentResolver.releasePersistableUriPermission(
                Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        prefs.edit().remove("destination_tree_uri").apply()
        if (::destinationLabel.isInitialized) destinationLabel.text = destinationDescription()
    }

    private fun destinationDescription(): String =
        if (prefs.getString("destination_tree_uri", "").isNullOrBlank())
            "Save location · Android Downloads/ChatWork"
        else "Save location · Custom folder selected"

    private fun refreshQueue() {
        val snapshot = items.toList()
        executor.execute {
            val states = snapshot.associate { item ->
                val info = runCatching { WorkManager.getInstance(this).getWorkInfosForUniqueWork(workName(item)).get().firstOrNull() }.getOrNull()
                item.id to info
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                updateLiveProgress(states)
                renderQueue(states)
            }
        }
    }

    private fun updateLiveProgress(states: Map<String, WorkInfo?>) {
        if (!::liveProgressLabel.isInitialized) return
        val active = items.firstNotNullOfOrNull { item ->
            val info = states[item.id]
            if (info?.state == WorkInfo.State.RUNNING || info?.state == WorkInfo.State.ENQUEUED || info?.state == WorkInfo.State.BLOCKED) item to info else null
        }
        if (active == null) {
            val latest = items.firstOrNull()
            val info = latest?.let { states[it.id] }
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> { liveProgressLabel.text = "Completed · " + formatBytes(info.outputData.getLong("bytes", 0L)); liveProgressBar.progress = 100; liveProgressBar.visibility = View.VISIBLE }
                WorkInfo.State.FAILED -> { liveProgressLabel.text = "Failed · " + (info.outputData.getString("error") ?: "Tap Retry below."); liveProgressBar.visibility = View.GONE }
                WorkInfo.State.CANCELLED -> { liveProgressLabel.text = "Paused"; liveProgressBar.visibility = View.GONE }
                else -> if (latest == null) { liveProgressLabel.text = "Your download progress will appear here."; liveProgressBar.visibility = View.GONE }
            }
            return
        }
        val (item, info) = active
        if (info == null) return
        if (info.state != WorkInfo.State.RUNNING) {
            liveProgressLabel.text = "Waiting for mobile data · " + item.name
            liveProgressBar.visibility = View.VISIBLE
            liveProgressBar.isIndeterminate = true
            return
        }
        liveProgressBar.isIndeterminate = false
        liveProgressBar.visibility = View.VISIBLE
        val done = info.progress.getLong("downloaded", 0L).coerceAtLeast(0L)
        val total = info.progress.getLong("total", 0L).coerceAtLeast(0L)
        val percent = if (total > 0L) (done * 100L / total).toInt().coerceIn(0, 100) else 0
        liveProgressBar.progress = percent
        val now = SystemClock.elapsedRealtime()
        val old = speedSamples[item.id]
        val speed = if (old != null && now > old.second) ((done - old.first).coerceAtLeast(0L) * 1000L / (now - old.second)).coerceAtLeast(0L) else 0L
        speedSamples[item.id] = done to now
        liveProgressLabel.text = if (total > 0L) "Downloading $percent% · ${formatBytes(done)} / ${formatBytes(total)} · ${formatBytes(speed)}/s"
            else "Downloading · ${formatBytes(done)} · ${formatBytes(speed)}/s"
    }

    private fun refreshCategoryFilter() {
        if (!::categoryFilter.isInitialized) return
        val names = listOf("All categories") + items.map { it.category }.distinct().sorted()
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_spinner_item, names).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        categoryFilter.adapter = adapter
        val selectedLabel = selectedCategory.ifBlank { "All categories" }
        categoryFilter.setSelection(names.indexOf(selectedLabel).coerceAtLeast(0), false)
        categoryFilter.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                selectedCategory = if (position == 0) "" else names[position]
                renderQueue()
            }
        }
    }

    private fun renderQueue(states: Map<String, WorkInfo?> = emptyMap()) {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val visibleItems = items.filter { selectedCategory.isBlank() || it.category == selectedCategory }
        if (visibleItems.isEmpty()) {
            list.addView(label(if (items.isEmpty()) "No downloads yet." else "No downloads in this category.", 14, secondary, false))
            return
        }
        updateStatistics(states)
        visibleItems.forEach { item ->
            val info = states[item.id]
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(surface); cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), if (dark) 0xFF34465F.toInt() else 0xFFDCE5F0.toInt())
                }
            }
            val selectItem = CheckBox(this).apply {
                text = "Select download"
                textSize = 11f
                setTextColor(secondary)
                isChecked = item.id in selectedDownloadIds
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedDownloadIds.add(item.id) else selectedDownloadIds.remove(item.id)
                    updateSelectionControls()
                }
            }
            card.addView(selectItem)
            card.addView(label(item.name, 15, primary, true))
            card.addView(label("Category · " + item.category, 11, secondary, false))
            card.addView(button("Move to Category") {
                val editor = EditText(this).apply { setText(item.category); hint = "Category name"; setSingleLine(true) }
                AlertDialog.Builder(this).setTitle("Move download")
                    .setView(editor)
                    .setPositiveButton("Save") { _, _ ->
                        val next = PrismDownloadPolicy.normalizeCategory(editor.text.toString())
                        val index = items.indexOfFirst { it.id == item.id }
                        if (index >= 0) { items[index] = items[index].copy(category = next); saveItems(); renderQueue() }
                    }.setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(-1, dp(40)))
            if (item.scheduledAt > System.currentTimeMillis()) card.addView(label("Scheduled · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.scheduledAt)), 11, secondary, false))
            card.addView(label(when (item.downloadType) {
                "video" -> "Video · " + item.videoQuality + (if (item.downloadSubtitles) " · subtitles" else "") + " · " + item.url
                "playlist" -> "Playlist ZIP · " + item.videoQuality + (if (item.downloadSubtitles) " · subtitles" else "") + " · " + item.url
                "audio" -> "MP3 audio · " + item.url
                else -> item.url
            }, 11, secondary, false))
            if (item.speedLimitKbps > 0L) card.addView(label("Speed cap · " + formatBytes(item.speedLimitKbps * 1024L) + "/s", 11, secondary, false))
            card.addView(label("Mobile data only · Wi-Fi blocked", 11, secondary, false))
            val state = when (info?.state) {
                WorkInfo.State.SUCCEEDED -> {
                    val location = info.outputData.getString("location").orEmpty()
                    if (!completedLocationExists(location)) {
                        "Completed file missing · Download again"
                    } else {
                        val where = if (location.startsWith("content://media/")) "Android Downloads/ChatWork"
                            else if (location.startsWith("content://")) "selected folder"
                            else "ChatWork storage"
                        "Completed · " + (info.outputData.getLong("bytes", 0L) / 1048576L) + " MB · " + where
                    }
                }
                WorkInfo.State.RUNNING -> {
                    val total = info.progress.getLong("total", 0L)
                    val done = info.progress.getLong("downloaded", 0L)
                    val now = SystemClock.elapsedRealtime()
                    val previous = speedSamples[item.id]
                    val speed = if (previous != null && now > previous.second)
                        ((done - previous.first).coerceAtLeast(0L) * 1000L / (now - previous.second)).coerceAtLeast(0L) else 0L
                    speedSamples[item.id] = done to now
                    if (total > 0L) {
                        val percent = done * 100L / total
                        val eta = if (speed > 0L && total > done) formatDuration((total - done) / speed) else "—"
                        "Downloading · " + percent + "% · " + formatBytes(speed) + "/s · ETA " + eta
                    } else "Downloading…"
                }
                WorkInfo.State.FAILED -> "Failed · " + (info.outputData.getString("error") ?: "Retry the download.")
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> "Queued · waiting for mobile data (Wi-Fi is blocked)"
                WorkInfo.State.CANCELLED -> "Paused"
                null -> "Ready to resume"
            }
            card.addView(label(state, 12, secondary, false))
            val isTorrentItem = item.url.startsWith("magnet:", true) ||
                Uri.parse(item.url).path.orEmpty().endsWith(".torrent", true)
            if (isTorrentItem && info?.state == WorkInfo.State.RUNNING) {
                val peers = info.progress.getLong("torrent_peers", -1L)
                val seeders = info.progress.getLong("torrent_seeders", -1L)
                val down = info.progress.getLong("torrent_download_speed", 0L)
                val up = info.progress.getLong("torrent_upload_speed", 0L)
                val telemetry = buildList {
                    if (peers >= 0L) add("Peers $peers")
                    if (seeders >= 0L) add("Seeders $seeders")
                    if (down > 0L) add("DL ${formatBytes(down)}/s")
                    if (up > 0L) add("UL ${formatBytes(up)}/s")
                }
                if (telemetry.isNotEmpty()) card.addView(label("Torrent · " + telemetry.joinToString(" · "), 11, secondary, false))
                val pieceMap = info.progress.getString("torrent_piece_bitfield").orEmpty()
                if (pieceMap.isNotBlank()) {
                    card.addView(label("Piece map · first 2,048 pieces", 10, secondary, false))
                    val pieceMapView = PrismTorrentPieceMapView(this).apply {
                        setPieceBitfield(pieceMap, dark)
                    }
                    card.addView(pieceMapView, LinearLayout.LayoutParams(-1, dp(58)).apply {
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    })
                }
                val peerJson = info.progress.getString("torrent_peer_details").orEmpty()
                val peerSummary = runCatching {
                    val array = org.json.JSONArray(peerJson)
                    (0 until minOf(array.length(), 4)).mapNotNull { index ->
                        val peer = array.optJSONObject(index) ?: return@mapNotNull null
                        val address = peer.optString("ip") + ":" + peer.optString("port")
                        val downRate = peer.optString("download").toLongOrNull() ?: 0L
                        val upRate = peer.optString("upload").toLongOrNull() ?: 0L
                        val seederLabel = if (peer.optString("seeder").equals("true", true)) " · seeder" else ""
                        val peerId = peer.optString("peerId").take(10)
                        val choke = " · choke " + peer.optString("amChoking") + "/" + peer.optString("peerChoking")
                        val peerMap = peer.optString("bitfield").take(12)
                        address + " · " + peerId + seederLabel + choke + " ↓" + formatBytes(downRate) + "/s ↑" +
                            formatBytes(upRate) + "/s" + if (peerMap.isNotBlank()) " · pieces $peerMap" else ""
                    }
                }.getOrDefault(emptyList())
                if (peerSummary.isNotEmpty()) {
                    card.addView(label("Peers · " + peerSummary.joinToString("  |  "), 10, secondary, false))
                }
            }
            if (info?.state == WorkInfo.State.SUCCEEDED) {
                val keep = CheckBox(this).apply {
                    text = "Keep in list"
                    textSize = 12f
                    setTextColor(primary)
                    isChecked = item.keepInList
                    setOnCheckedChangeListener { _, checked ->
                        val index = items.indexOfFirst { it.id == item.id }
                        if (index >= 0) {
                            items[index] = items[index].copy(keepInList = checked)
                            saveItems()
                            renderQueue(states)
                        }
                    }
                }
                card.addView(keep)
            }
            if (info?.state == WorkInfo.State.RUNNING) {
                val p = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
                val total = info.progress.getLong("total", 0L)
                p.max = 100; p.progress = if (total > 0) (info.progress.getLong("downloaded", 0L) * 100L / total).toInt().coerceIn(0, 100) else 0
                card.addView(p, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(6) })
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (info?.state == WorkInfo.State.SUCCEEDED) {
                val location = info.outputData.getString("location").orEmpty()
                if (completedLocationExists(location)) {
                    actions.addView(button("Open") { openCompletedDownload(location, item.name) },
                        LinearLayout.LayoutParams(0, dp(42), 1f))
                    actions.addView(button("Share") { shareCompletedDownload(location, item.name) },
                        LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(6) })
                } else {
                    actions.addView(button("Download Again") { downloadAgain(item) },
                        LinearLayout.LayoutParams(0, dp(42), 2f))
                }
            } else if (info?.state == WorkInfo.State.RUNNING || info?.state == WorkInfo.State.ENQUEUED || info?.state == WorkInfo.State.BLOCKED) {
                actions.addView(button("Pause") { WorkManager.getInstance(this@JarvisPrismDownloadActivity).cancelUniqueWork(workName(item)) }, LinearLayout.LayoutParams(0, dp(42), 1f))
            } else {
                actions.addView(button(if (info?.state == WorkInfo.State.FAILED) "Retry" else "Resume") { enqueue(item); refreshQueue() }, LinearLayout.LayoutParams(0, dp(42), 1f))
            }
            actions.addView(button("Remove") { removeItem(item) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(8) })
            card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun completedLocationExists(location: String): Boolean {
        if (location.isBlank()) return false
        val now = SystemClock.elapsedRealtime()
        completedLocationChecks[location]?.let { cached ->
            if (now - cached.first < 30_000L) return cached.second
        }
        val uri = Uri.parse(location)
        val exists = if (uri.scheme.equals("content", true)) {
            runCatching { contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
        } else {
            runCatching { File(location).isFile }.getOrDefault(false)
        }
        completedLocationChecks[location] = now to exists
        return exists
    }

    private fun downloadAgain(item: Item) {
        val next = item.copy(
            id = UUID.randomUUID().toString(),
            scheduledAt = 0L,
            createdAt = System.currentTimeMillis(),
            keepInList = false
        )
        items.add(0, next)
        saveItems()
        enqueue(next)
        refreshQueue()
        Toast.makeText(this, "Download queued again.", Toast.LENGTH_SHORT).show()
    }

    private fun completedContentUri(location: String): Uri? =
        Uri.parse(location).takeIf { it.scheme.equals("content", true) }

    private fun downloadMimeType(name: String): String =
        android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    private fun openCompletedDownload(location: String, name: String) {
        val uri = completedContentUri(location)
        if (uri == null) {
            Toast.makeText(this, "This saved file path cannot be opened through Android's document provider.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, downloadMimeType(name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "No installed app can open this file type.", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareCompletedDownload(location: String, name: String) {
        val uri = completedContentUri(location)
        if (uri == null) {
            Toast.makeText(this, "This saved file path cannot be shared through Android's document provider.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = downloadMimeType(name)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newUri(contentResolver, name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share download"))
    }

    private fun startLocalMcpBridge() {
        val token = runCatching { PrismMcpTokenVault.createOrRead(this) }.getOrElse {
            Toast.makeText(this, it.message ?: "Could not create the local bridge token.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(this, PrismMcpBridgeService::class.java).setAction(PrismMcpBridgeService.ACTION_START)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        }.onSuccess {
            val details = "MCP endpoint: http://127.0.0.1:${PrismMcpBridgeService.PORT}/mcp\nCLI endpoint: http://127.0.0.1:${PrismMcpBridgeService.PORT}/cli\n\nBearer token (keep private):\n" + token +
                "\n\nCLI commands: list | history | add <url> | pause <id> | resume <id> | remove <id> | pause-all | start-all"
            AlertDialog.Builder(this).setTitle("Local JARVIS MCP / CLI")
                .setMessage(details)
                .setPositiveButton("Copy token") { _, _ ->
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Prism MCP token", token))
                    Toast.makeText(this, "Local MCP token copied. Keep it private.", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Close", null).show()
        }.onFailure {
            Toast.makeText(this, it.message ?: "Could not start local MCP bridge.", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopLocalMcpBridge() {
        val intent = Intent(this, PrismMcpBridgeService::class.java).setAction(PrismMcpBridgeService.ACTION_STOP)
        runCatching { startService(intent) }.onSuccess {
            Toast.makeText(this, "Local MCP / CLI bridge stop requested.", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, it.message ?: "Could not stop local bridge.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDownloadHistory() {
        val history = runCatching { database.loadHistory(500) }.getOrElse {
            Toast.makeText(this, it.message ?: "Could not load download history.", Toast.LENGTH_LONG).show()
            return
        }
        if (history.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Download History")
                .setMessage("Completed downloads stay here even after you remove them from the active queue. History is stored locally on this device.")
                .setPositiveButton("OK", null).show()
            return
        }
        val formatter = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        val labels = history.map { row ->
            val kind = row.downloadType.uppercase(java.util.Locale.ROOT)
            val size = if (row.bytes > 0L) formatBytes(row.bytes) else "Size unavailable"
            "$kind · ${row.name}\n$size · ${formatter.format(java.util.Date(row.completedAt))}"
        }.toTypedArray()
        val totalBytes = history.sumOf { it.bytes.coerceAtLeast(0L) }
        val byType = history.groupingBy { it.downloadType.uppercase(java.util.Locale.ROOT) }.eachCount()
            .entries.sortedBy { it.key }.joinToString(" · ") { it.key + " " + it.value }
        val latest = formatter.format(java.util.Date(history.first().completedAt))
        AlertDialog.Builder(this).setTitle("Download History Dashboard · ${history.size}")
            .setMessage("Stored on this device · Total downloaded: ${formatBytes(totalBytes)}\n${byType.ifBlank { "No type data" }}\nLatest completion: $latest")
            .setItems(labels) { _, index ->
                val row = history[index]
                AlertDialog.Builder(this).setTitle(row.name)
                    .setMessage("Type: ${row.downloadType}\nSize: ${if (row.bytes > 0L) formatBytes(row.bytes) else "Unknown"}\nCompleted: ${formatter.format(java.util.Date(row.completedAt))}\nSource: ${row.url}\nSaved to: ${row.location}")
                    .setPositiveButton("Open") { _, _ ->
                        if (row.location.isNotBlank()) openCompletedDownload(row.location, row.name)
                        else Toast.makeText(this, "Saved file location is unavailable.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Close", null).show()
            }
            .setNeutralButton("Clear history") { _, _ ->
                AlertDialog.Builder(this).setTitle("Clear download history?")
                    .setMessage("This removes history records only. It does not delete downloaded files.")
                    .setPositiveButton("Clear") { _, _ ->
                        database.clearHistory()
                        Toast.makeText(this, "Download history cleared. Saved files were kept.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
            .setNegativeButton("Close", null).show()
    }

    private fun updateStatistics(states: Map<String, WorkInfo?>) {
        if (!::statisticsLabel.isInitialized) return
        var running = 0
        var queued = 0
        var completed = 0
        var failed = 0
        var completedBytes = 0L
        var activeBytes = 0L
        items.forEach { item ->
            val info = states[item.id]
            when (info?.state) {
                WorkInfo.State.RUNNING -> {
                    running++
                    activeBytes += info.progress.getLong("downloaded", 0L).coerceAtLeast(0L)
                }
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> queued++
                WorkInfo.State.SUCCEEDED -> {
                    completed++
                    completedBytes += info.outputData.getLong("bytes", 0L).coerceAtLeast(0L)
                }
                WorkInfo.State.FAILED -> failed++
                else -> Unit
            }
        }
        statisticsLabel.text = "Total ${items.size} · Active $running · Queued $queued · Completed $completed · Failed $failed\nSaved ${formatBytes(completedBytes)} · In progress ${formatBytes(activeBytes)}"
        updateSelectionControls()
    }

    private fun updateSelectionControls() {
        if (!::statisticsLabel.isInitialized) return
        val count = selectedDownloadIds.count { id -> items.any { it.id == id } }
        statisticsLabel.contentDescription = "$count downloads selected"
    }

    private fun selectVisibleDownloads() {
        val visible = items.filter { selectedCategory.isBlank() || it.category == selectedCategory }
        if (visible.isEmpty()) return
        val allSelected = visible.all { it.id in selectedDownloadIds }
        if (allSelected) visible.forEach { selectedDownloadIds.remove(it.id) }
        else visible.forEach { selectedDownloadIds.add(it.id) }
        renderQueue()
        Toast.makeText(this, if (allSelected) "Selection cleared." else "Selected ${visible.size} downloads.", Toast.LENGTH_SHORT).show()
    }

    private fun pauseSelectedDownloads() {
        val selected = items.filter { it.id in selectedDownloadIds }
        if (selected.isEmpty()) {
            Toast.makeText(this, "Select downloads first.", Toast.LENGTH_SHORT).show()
            return
        }
        selected.forEach { WorkManager.getInstance(this).cancelUniqueWork(workName(it)) }
        Toast.makeText(this, "Pausing ${selected.size} selected download(s)…", Toast.LENGTH_SHORT).show()
        handler.postDelayed({ refreshQueue() }, 800L)
    }

    private fun removeSelectedDownloads() {
        val selected = items.filter { it.id in selectedDownloadIds }
        if (selected.isEmpty()) {
            Toast.makeText(this, "Select downloads first.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Remove ${selected.size} downloads?")
            .setMessage("Selected queue entries and temporary partial files will be removed. Completed files already saved to Downloads or a chosen folder will be kept.")
            .setPositiveButton("Remove") { _, _ ->
                selected.forEach { selectedDownloadIds.remove(it.id); removeItem(it) }
                Toast.makeText(this, "Removed ${selected.size} selected queue item(s).", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startAllDownloads() {
        val manager = WorkManager.getInstance(this)
        val snapshot = items.toList()
        executor.execute {
            var started = 0
            snapshot.forEach { item ->
                val state = runCatching {
                    manager.getWorkInfosForUniqueWork(workName(item)).get(15, TimeUnit.SECONDS).firstOrNull()?.state
                }.getOrNull()
                if (state == null || state == WorkInfo.State.CANCELLED || state == WorkInfo.State.FAILED) {
                    enqueue(item)
                    started++
                }
            }
            val count = started
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                refreshQueue()
                Toast.makeText(this, "Started $count eligible download(s). Running and completed items were left unchanged.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun pauseAllDownloads() {
        val manager = WorkManager.getInstance(this)
        items.forEach { manager.cancelUniqueWork(workName(it)) }
        Toast.makeText(this, "Pausing active downloads…", Toast.LENGTH_SHORT).show()
        handler.postDelayed({ refreshQueue() }, 800L)
    }

    private fun resumeAllDownloads() {
        val manager = WorkManager.getInstance(this)
        val snapshot = items.toList()
        Toast.makeText(this, "Checking paused and failed downloads…", Toast.LENGTH_SHORT).show()
        executor.execute {
            var resumed = 0
            snapshot.forEach { item ->
                val states = runCatching {
                    manager.getWorkInfosForUniqueWork(workName(item)).get(15, TimeUnit.SECONDS)
                }.getOrNull() ?: return@forEach
                val state = states.firstOrNull()?.state
                if (state == null || state == WorkInfo.State.CANCELLED || state == WorkInfo.State.FAILED) {
                    enqueue(item)
                    resumed++
                }
            }
            val count = resumed
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                refreshQueue()
                Toast.makeText(this, "Resumed $count download(s).", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun removeItem(item: Item) {
        val manager = WorkManager.getInstance(this)
        val cancellation = manager.cancelUniqueWork(workName(item))
        items.removeAll { it.id == item.id }
        saveItems()
        renderQueue()
        executor.execute {
            runCatching { cancellation.result.get(20, TimeUnit.SECONDS) }
            for (attempt in 0 until 20) {
                val states = runCatching { manager.getWorkInfosForUniqueWork(workName(item)).get() }.getOrNull()
                if (states.isNullOrEmpty() || states.all {
                    it.state == WorkInfo.State.CANCELLED || it.state == WorkInfo.State.SUCCEEDED || it.state == WorkInfo.State.FAILED
                }) break
                Thread.sleep(250L)
            }
            val folder = File(
                getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: File(filesDir, "downloads"),
                "ChatWork"
            )
            File(folder, item.id + ".part").delete()
            listOf(".segments", ".ftp", ".hls", ".dash").forEach { File(folder, item.id + it).delete() }
            runCatching {
                val linux = JarvisLinuxCommandRunner(this)
                linux.deletePrismVideoArtifacts(item.id)
                if (item.url.startsWith("magnet:", true) && linux.isDebianInstalled()) {
                    runCatching { linux.deleteWorkspacePath("prism-torrents/" + item.id) }
                    runCatching { linux.deleteWorkspacePath("prism-torrents/" + item.id + ".zip") }
                }
            }
        }
    }

    private fun scheduleCleanupWorker() {
        val request = PeriodicWorkRequestBuilder<PrismCompletedDownloadCleanupWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "chatwork_prism_completed_cleanup", ExistingPeriodicWorkPolicy.KEEP, request
        )
    }

    private fun loadItems() {
        items.clear()
        items.addAll(database.loadAll().map { row ->
            Item(row.id, row.url, row.name, row.sha256, row.connections, row.speedLimitKbps, row.wifiOnly, row.downloadType,
                row.videoQuality, row.subtitleLanguages, row.downloadSubtitles, row.category, row.scheduledAt, row.createdAt, row.keepInList)
        })
    }

    private fun saveItems() {
        database.replaceAll(items.map { item ->
            PrismDownloadRecord(item.id, item.url, item.name, item.sha, item.connections, item.speedLimitKbps, item.wifiOnly,
                item.downloadType, item.videoQuality, item.subtitleLanguages, item.downloadSubtitles, item.category, item.scheduledAt, item.createdAt, item.keepInList)
        })
        refreshCategoryFilter()
    }

    private fun formatBytes(value: Long): String {
        if (value < 1024L) return value.toString() + " B"
        val units = arrayOf("KB", "MB", "GB")
        var amount = value.toDouble()
        var index = -1
        do { amount /= 1024.0; index++ } while (amount >= 1024.0 && index < units.lastIndex)
        return String.format(java.util.Locale.US, "%.1f %s", amount, units[index])
    }

    private fun formatDuration(seconds: Long): String {
        if (seconds < 0L || seconds > 99L * 3600L) return "—"
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        val secs = seconds % 60L
        return if (hours > 0L) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, secs)
            else String.format(java.util.Locale.US, "%02d:%02d", minutes, secs)
    }

    private fun workName(item: Item) = "chatwork_prism_" + item.id
    private fun field(hintText: String, type: Int) = EditText(this).apply {
        hint = hintText; textSize = 14f; setTextColor(primary); setHintTextColor(secondary)
        inputType = type; setSingleLine(true); setPadding(dp(12), dp(10), dp(12), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(surface); cornerRadius = dp(12).toFloat()
            setStroke(dp(1), if (dark) 0xFF34465F.toInt() else 0xFFDCE5F0.toInt())
        }
    }
    private fun fieldParams() = LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(10) }
    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 6; ellipsize = null; includeFontPadding = true; setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = false; textSize = 14f; minHeight = dp(56)
        minLines = 1; maxLines = 3; setSingleLine(false); includeFontPadding = true
        gravity = android.view.Gravity.CENTER; setPadding(dp(14), dp(12), dp(14), dp(12))
        setHorizontallyScrolling(false); ellipsize = null
        setOnClickListener { action() }
    }
    private fun buttonParams() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(2) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_DESTINATION = 7301
        const val EXTRA_SOCIAL_DOWNLOAD = "social_download"
        const val EXTRA_DOWNLOAD_TYPE = "social_download_type"
        const val EXTRA_VIDEO_QUALITY = "social_video_quality"
        const val EXTRA_DOWNLOAD_NAME = "social_download_name"
    }


    override fun onResume() {
        super.onResume()
        activityResumed = true
        updateClipboardMonitoring()
    }

    override fun onPause() {
        activityResumed = false
        updateClipboardMonitoring()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null); executor.shutdownNow()
        if (::mediaPreview.isInitialized) { mediaPreview.stopLoading(); mediaPreview.destroy() }
        database.close(); super.onDestroy()
    }
}
