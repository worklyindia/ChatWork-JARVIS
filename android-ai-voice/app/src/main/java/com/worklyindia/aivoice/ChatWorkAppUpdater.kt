package com.worklyindia.aivoice

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Native ChatWork updater for the direct APK channel. Android's package installer
 * remains responsible for installation; ChatWork never installs an APK silently. */
internal class ChatWorkAppUpdater(private val activity: Activity) {
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val checking = AtomicBoolean(false)
    private val prefs = activity.getSharedPreferences("chatwork_native_update", Context.MODE_PRIVATE)
    private var dialog: Dialog? = null
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null
    private var registered = false
    private var downloadId = -1L
    private var releaseForDownload: org.json.JSONObject? = null
    private var progressRunnable: Runnable? = null

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == DownloadManager.ACTION_DOWNLOAD_COMPLETE) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id == activeDownloadId()) handleDownloadComplete(id)
            }
        }
    }

    fun onResume() {
        if (BuildConfig.FLAVOR != "direct") return
        registerDownloadReceiver()
        if (prefs.getBoolean(KEY_COMPLETED, false)) {
            prefs.edit().putBoolean(KEY_COMPLETED, false).apply()
            showState("Update Completed", "ChatWork has been updated successfully.", "DONE")
            return
        }
        if (prefs.getBoolean(KEY_INSTALL_PERMISSION_PENDING, false) && canInstallPackages()) {
            prefs.edit().putBoolean(KEY_INSTALL_PERMISSION_PENDING, false).apply()
            installDownloadedApk()
            return
        }
        restoreDownload()
        checkForUpdate()
    }

    fun onPause() {
        if (registered) {
            runCatching { activity.unregisterReceiver(downloadReceiver) }
            registered = false
        }
    }

    fun close() {
        onPause()
        progressRunnable?.let(handler::removeCallbacks)
        executor.shutdownNow()
        dialog?.dismiss()
        dialog = null
    }

    private fun registerDownloadReceiver() {
        if (registered) return
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            activity.registerReceiver(downloadReceiver, filter)
        }
        registered = true
    }

    private fun activeDownloadId(): Long = prefs.getLong(KEY_DOWNLOAD_ID, -1L)

    private fun restoreDownload() {
        downloadId = activeDownloadId()
        if (downloadId <= 0L) return
        releaseForDownload = prefs.getString(KEY_RELEASE, null)?.let {
            runCatching { org.json.JSONObject(it) }.getOrNull()
        }
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        runCatching {
            manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                if (!cursor.moveToFirst()) return@use
                when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_SUCCESSFUL -> showInstallingAndOfferInstall()
                    DownloadManager.STATUS_RUNNING,
                    DownloadManager.STATUS_PENDING,
                    DownloadManager.STATUS_PAUSED -> {
                        showDownloading()
                        monitorProgress()
                    }
                    DownloadManager.STATUS_FAILED -> clearDownload()
                }
            }
        }.onFailure { android.util.Log.w(TAG, "Could not restore update download", it) }
    }

    fun checkForUpdate() {
        if (!checking.compareAndSet(false, true) || activity.isFinishing || activity.isDestroyed) return
        executor.execute {
            try {
                val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') +
                    "/rest/v1/chatwork_app_releases?select=version_code,version_name,apk_path,release_notes,min_supported_version_code" +
                    "&is_published=eq.true&order=version_code.desc&limit=1"
                val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    setRequestProperty("Accept", "application/json")
                }
                val payload = try {
                    if (connection.responseCode !in 200..299) {
                        throw IllegalStateException("Update check returned HTTP " + connection.responseCode)
                    }
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
                val rows = org.json.JSONArray(payload)
                if (rows.length() == 0) return@execute
                val release = rows.getJSONObject(0)
                val targetCode = release.optLong("version_code", 0L)
                val minimumCode = release.optLong("min_supported_version_code", 1L)
                val apkUrl = release.optString("apk_path", "")
                if (targetCode <= installedVersionCode() || !isAllowedReleaseUrl(apkUrl)) return@execute
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed && activeDownloadId() <= 0L) {
                        showUpdateAvailable(release, installedVersionCode() < minimumCode)
                    }
                }
            } catch (error: Exception) {
                android.util.Log.w(TAG, "Update check failed", error)
            } finally {
                checking.set(false)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun installedVersionCode(): Long = runCatching {
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }.getOrDefault(BuildConfig.VERSION_CODE.toLong())

    private fun isAllowedReleaseUrl(value: String): Boolean = runCatching {
        val uri = Uri.parse(value)
        uri.scheme == "https" &&
            uri.host in setOf("pub-e8cec40741a24d08bc49bd0c7070f8f3.r2.dev", "downloads.devs.surf") &&
            uri.path?.startsWith("/chatwork/releases/chatwork-v") == true &&
            uri.path?.endsWith("/ChatWork.apk") == true &&
            uri.userInfo == null
    }.getOrDefault(false)

    private fun showUpdateAvailable(release: org.json.JSONObject, required: Boolean) {
        val version = release.optString("version_name", release.optString("version_code"))
        val notes = release.optString("release_notes", "").trim()
        val detail = "Version " + version + if (notes.isNotBlank()) "\n\nWHAT'S NEW\n" + notes else ""
        showCard(
            "Update Available",
            "A new ChatWork version is ready",
            detail,
            "Download Update",
            if (required) null else "Later",
            { startDownload(release) },
            { dialog?.dismiss(); dialog = null }
        )
    }

    private fun startDownload(release: org.json.JSONObject) {
        val url = release.optString("apk_path", "")
        if (!isAllowedReleaseUrl(url)) {
            Toast.makeText(activity, "ChatWork update URL is not trusted.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val versionCode = release.optInt("version_code", 0)
            require(versionCode > installedVersionCode() && versionCode > 0) { "Update version is invalid." }
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("ChatWork Update")
                .setDescription("Downloading version " + release.optString("version_name"))
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, "chatwork-update-" + versionCode + ".apk")
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            downloadId = manager.enqueue(request)
            check(downloadId > 0L) { "Android could not queue the update download." }
            releaseForDownload = release
            prefs.edit().putLong(KEY_DOWNLOAD_ID, downloadId).putString(KEY_RELEASE, release.toString()).apply()
            showDownloading()
            monitorProgress()
        } catch (error: Exception) {
            android.util.Log.e(TAG, "Could not start update download", error)
            Toast.makeText(activity, "Could not start the update download.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDownloading() {
        val version = releaseForDownload?.optString("version_name", "latest version") ?: "latest version"
        showCard("Downloading Update", "ChatWork " + version, "Downloading securely. The progress below follows Android Download Manager.", null, null, {}, {})
        val body = dialog?.window?.decorView?.findViewWithTag<LinearLayout>("chatwork_update_body")
        if (body != null) {
            progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                isIndeterminate = true
            }
            body.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(7)).apply { topMargin = dp(18) })
            progressText = TextView(activity).apply {
                text = "Preparing download…"
                textSize = 12f
                setTextColor(secondaryColor())
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            }
            body.addView(progressText, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun monitorProgress() {
        progressRunnable?.let(handler::removeCallbacks)
        val runnable = object : Runnable {
            override fun run() {
                if (downloadId <= 0L || dialog?.isShowing != true) return
                val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                runCatching {
                    manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                        if (cursor.moveToFirst()) {
                            val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            if (total > 0L) {
                                val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                progressBar?.isIndeterminate = false
                                progressBar?.progress = percent
                                progressText?.text = percent.toString() + "% downloaded • " +
                                    android.text.format.Formatter.formatShortFileSize(activity, downloaded) + " / " +
                                    android.text.format.Formatter.formatShortFileSize(activity, total)
                            } else {
                                progressText?.text = "Downloading… " + android.text.format.Formatter.formatShortFileSize(activity, downloaded)
                            }
                        }
                    }
                }
                handler.postDelayed(this, 900L)
            }
        }
        progressRunnable = runnable
        handler.post(runnable)
    }

    private fun handleDownloadComplete(id: Long) {
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
            if (!cursor.moveToFirst()) return
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                showInstallingAndOfferInstall()
            } else {
                val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                clearDownload()
                showState("Download Failed", "ChatWork could not download the update (code " + reason + "). Please try again.", "OK")
            }
        }
    }

    private fun showInstallingAndOfferInstall() {
        progressRunnable?.let(handler::removeCallbacks)
        showCard(
            "Installing Update",
            "Download completed",
            "Android will now open its secure package installer. Approve the installation there.",
            "Continue",
            null,
            { installDownloadedApk() },
            {}
        )
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()

    private fun installDownloadedApk() {
        val id = activeDownloadId()
        if (id <= 0L) return
        if (!canInstallPackages()) {
            prefs.edit().putBoolean(KEY_INSTALL_PERMISSION_PENDING, true).apply()
            showCard(
                "Allow Installation",
                "One Android permission is required",
                "Enable “Allow from this source” for ChatWork, then return here to continue.",
                "Open Settings",
                null,
                {
                    val settings = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName))
                    activity.startActivity(settings)
                },
                {}
            )
            return
        }
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = manager.getUriForDownloadedFile(id)
        if (uri == null) {
            Toast.makeText(activity, "Downloaded APK could not be opened.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            prefs.edit().putBoolean(KEY_INSTALL_PERMISSION_PENDING, false).apply()
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(install)
            dialog?.dismiss()
            dialog = null
        } catch (error: Exception) {
            android.util.Log.e(TAG, "Could not open Android package installer", error)
            Toast.makeText(activity, "Could not open Android installer: " + (error.message ?: "unknown error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun clearDownload() {
        prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_RELEASE).putBoolean(KEY_INSTALL_PERMISSION_PENDING, false).apply()
        downloadId = -1L
        releaseForDownload = null
        progressRunnable?.let(handler::removeCallbacks)
    }

    private fun showState(title: String, detail: String, primary: String) {
        showCard(title, "ChatWork", detail, primary, null, { dialog?.dismiss(); dialog = null }, {})
    }

    private fun showCard(
        title: String,
        subtitle: String,
        detail: String,
        primary: String?,
        secondary: String?,
        onPrimary: () -> Unit,
        onSecondary: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        dialog?.dismiss()
        val dark = (activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val surface = if (dark) Color.rgb(17, 27, 45) else Color.WHITE
        val ink = if (dark) Color.rgb(244, 247, 252) else Color.rgb(25, 35, 48)
        val muted = if (dark) Color.rgb(169, 183, 202) else Color.rgb(75, 85, 98)
        val root = LinearLayout(activity).apply {
            tag = "chatwork_update_body"
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(22), dp(24), dp(14))
            background = GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), if (dark) Color.rgb(49, 66, 88) else Color.rgb(229, 235, 242))
            }
        }
        val badge = TextView(activity).apply {
            text = "✦  CHATWORK UPDATE"
            textSize = 10f
            letterSpacing = .1f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (dark) Color.rgb(111, 239, 205) else Color.rgb(13, 128, 100))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(if (dark) Color.rgb(25, 66, 66) else Color.rgb(226, 248, 241))
                cornerRadius = dp(30).toFloat()
            }
        }
        root.addView(badge, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(14) })
        root.addView(ImageView(activity).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(66), dp(66)).apply { bottomMargin = dp(12) })
        root.addView(TextView(activity).apply {
            text = "ChatWork"
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(ink)
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(activity).apply {
            text = subtitle
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(5), 0, dp(10))
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(activity).apply {
            text = title
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(ink)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(8))
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(activity).apply {
            text = detail
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2))
        if (primary != null || secondary != null) {
            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(18), 0, 0)
            }
            val leftLabel = secondary ?: "Close"
            actions.addView(Button(activity).apply {
                text = leftLabel
                isAllCaps = false
                textSize = 14f
                setTextColor(ink)
                background = GradientDrawable().apply {
                    setColor(if (dark) Color.rgb(37, 49, 66) else Color.rgb(239, 242, 246))
                    cornerRadius = dp(26).toFloat()
                }
                setOnClickListener {
                    if (secondary != null) onSecondary()
                    dialog?.dismiss()
                    dialog = null
                }
            }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(6) })
            actions.addView(Button(activity).apply {
                text = primary ?: "Close"
                isAllCaps = false
                textSize = 14f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.rgb(18, 160, 125))
                    cornerRadius = dp(26).toFloat()
                }
                setOnClickListener {
                    if (primary != null) onPrimary()
                    else { dialog?.dismiss(); dialog = null }
                }
            }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(6) })
            root.addView(actions, LinearLayout.LayoutParams(-1, dp(50)))
        }

        val next = Dialog(activity)
        next.setContentView(root)
        next.setCancelable(true)
        next.setCanceledOnTouchOutside(secondary != null)
        next.window?.setBackgroundDrawableResource(android.R.color.transparent)
        next.window?.setDimAmount(.62f)
        next.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        next.show()
        next.window?.setBackgroundDrawableResource(android.R.color.transparent)
        next.window?.setLayout(activity.resources.displayMetrics.widthPixels, WindowManager.LayoutParams.WRAP_CONTENT)
        next.window?.setGravity(Gravity.BOTTOM)
        next.window?.setWindowAnimations(android.R.style.Animation_InputMethod)
        dialog = next
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
    private fun secondaryColor(): Int =
        if ((activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != 0) Color.LTGRAY else Color.DKGRAY

    companion object {
        private const val TAG = "ChatWorkUpdater"
        private const val KEY_DOWNLOAD_ID = "active_download_id"
        private const val KEY_RELEASE = "active_release"
        private const val KEY_INSTALL_PERMISSION_PENDING = "install_permission_pending"
        private const val KEY_COMPLETED = "update_completed_pending"
    }
}
