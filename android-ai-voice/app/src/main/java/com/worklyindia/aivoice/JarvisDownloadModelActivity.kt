package com.worklyindia.aivoice

import androidx.activity.ComponentActivity
import android.app.AlertDialog
import android.os.Bundle
import android.content.Intent
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import android.os.StatFs

/** Dedicated, user-controlled page for downloading the multilingual semantic memory model. */
class JarvisDownloadModelActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var mobileButton: Button
    private var linuxDownloadButton: Button? = null
    private var linuxDeleteButton: Button? = null
    private var linuxSizeLabel: TextView? = null
    @Volatile private var linuxSizeMeasurementRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 20), JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 20), JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 20), JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 24))
        }
        root.addView(TextView(this).apply {
            text = "Download Model"
            textSize = 26f
            setPadding(0, 0, 0, 12)
        })
        val linuxCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 14), JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 12), JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 14), JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFFF2F2EF.toInt())
                cornerRadius = JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 16).toFloat()
                setStroke(JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 1), 0xFFDADAD5.toInt())
            }
        }
        linuxCard.addView(TextView(this).apply {
            text = "Debian ARM64"
            textSize = 16f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(0xFF171816.toInt())
            setPadding(0, 0, 0, JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 5))
        })
        val linuxSizeLabelView = TextView(this).apply {
            text = "Download size varies by Debian image; exact installed size is measured after setup."
            textSize = 12f
            setTextColor(0xFF62645F.toInt())
            setPadding(0, 0, 0, JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 10))
        }
        linuxSizeLabel = linuxSizeLabelView
        linuxCard.addView(linuxSizeLabelView)
        val linuxActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val linuxDownload = Button(this).apply {
            text = "Download Model · size varies"
            contentDescription = "Download Debian ARM64. The exact installed size is measured after setup."
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(this@JarvisDownloadModelActivity, JarvisLinuxEnvironmentActivity::class.java)
                    .putExtra(JarvisLinuxEnvironmentActivity.EXTRA_AUTO_INSTALL, true))
            }
        }
        val linuxDelete = Button(this).apply {
            text = "Delete"
            isAllCaps = false
            setOnClickListener { confirmDeleteDebian() }
        }
        linuxDownloadButton = linuxDownload
        linuxDeleteButton = linuxDelete
        linuxActions.addView(JarvisUiStyle.styleButton(this, linuxDownload), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        linuxActions.addView(JarvisUiStyle.styleButton(this, linuxDelete), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 8) })
        linuxCard.addView(linuxActions)
        root.addView(linuxCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = JarvisUiStyle.dp(this@JarvisDownloadModelActivity, 16) })
        refreshLinuxCard(linuxDownload, linuxDelete)
        root.addView(TextView(this).apply {
            text = "JARVIS Semantic Memory Model"
            textSize = 19f
            setPadding(0, 4, 0, 8)
        })
        root.addView(TextView(this).apply {
            text = "Multilingual E5 Small · Approximately 475 MB model + tokenizer"
            textSize = 14f
            setPadding(0, 0, 0, 16)
        })
        root.addView(TextView(this).apply {
            text = "WHAT THIS MODEL DOES\n\n• Finds saved memories and imported information by meaning, not only exact keywords.\n• Improves semantic search across Hindi, Gujarati and English.\n• Helps JARVIS retrieve relevant details when you phrase the same idea in different words.\n• Runs on this phone after installation; your search text and memory embeddings are not sent to the model host.\n\nThis is a memory-retrieval model, not a chat/voice model. It does not independently learn new facts or guarantee that every answer is correct."
            setPadding(0, 0, 0, 18)
        })
        root.addView(TextView(this).apply {
            text = "MOBILE DATA ONLY"
            textSize = 14f
            setPadding(0, 0, 0, 8)
        })
        mobileButton = Button(this).apply {
            text = "Download using Mobile Data"
            isAllCaps = false
            setOnClickListener { confirmDownload() }
        }
        root.addView(JarvisUiStyle.styleButton(this, mobileButton), JarvisUiStyle.buttonParams(this))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 12).apply {
            topMargin = 18
            bottomMargin = 10
        })
        status = TextView(this).apply {
            text = currentStorageText()
            setPadding(0, 4, 0, 16)
        }
        root.addView(status)
        val cancel = Button(this).apply {
            text = "Cancel Download"
            isAllCaps = false
            setOnClickListener {
                WorkManager.getInstance(this@JarvisDownloadModelActivity)
                    .cancelUniqueWork("jarvis_semantic_e5_model_download")
                status.text = "Cancellation requested. Android may take a moment to stop the download."
            }
        }
        root.addView(JarvisUiStyle.styleButton(this, cancel), JarvisUiStyle.buttonParams(this))
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Back"
            setOnClickListener { finish() }
        }), JarvisUiStyle.buttonParams(this))
        setContentView(JarvisUiStyle.scrollView(this, root))
        observeDownload()
        refreshInstalledState()
    }

    private fun refreshLinuxCard(download: Button, delete: Button) {
        val runner = JarvisLinuxCommandRunner(this)
        val installed = runCatching { runner.isDebianInstalled() }.getOrDefault(false)
        download.visibility = if (installed) ViewGroup.GONE else ViewGroup.VISIBLE
        delete.visibility = if (installed) ViewGroup.VISIBLE else ViewGroup.GONE
        val sizeLabel = linuxSizeLabel
        if (!installed) {
            sizeLabel?.text = "Download size varies by Debian image; exact installed size is measured after setup."
            return
        }
        sizeLabel?.text = "Installed size: measuring…"
        if (linuxSizeMeasurementRunning) return
        linuxSizeMeasurementRunning = true
        Thread {
            val sizeMb = runCatching { runner.installedSizeMb() }.getOrNull()
            runOnUiThread {
                linuxSizeMeasurementRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                linuxSizeLabel?.text = if (sizeMb != null && sizeMb >= 0L) {
                    "Installed model size: $sizeMb MB"
                } else {
                    "Debian ARM64 installed · size unavailable"
                }
            }
        }.start()
    }

    private fun confirmDeleteDebian() {
        AlertDialog.Builder(this)
            .setTitle("Delete Debian ARM64?")
            .setMessage("This removes the Debian environment and its Linux coding workspace. Other ChatWork models and settings stay untouched.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                Thread {
                    val result = runCatching { JarvisLinuxCommandRunner(this).deleteDebian() }
                    runOnUiThread {
                        result.onSuccess {
                            Toast.makeText(this, "Debian ARM64 deleted.", Toast.LENGTH_SHORT).show()
                            recreate()
                        }.onFailure {
                            Toast.makeText(this, it.message ?: "Could not delete Debian.", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }.show()
    }

    override fun onResume() {
        super.onResume()
        val download = linuxDownloadButton
        val delete = linuxDeleteButton
        if (download != null && delete != null) refreshLinuxCard(download, delete)
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun currentStorageText(): String {
        val available = runCatching { StatFs(filesDir.absolutePath).availableBytes / (1024L * 1024L) }.getOrNull()
        return if (available == null) "App storage availability could not be read."
        else "Available app storage: $available MB. Keep at least 600 MB free before downloading."
    }

    private fun refreshInstalledState() {
        if (JarvisSemanticModelManager.isInstalled(this)) {
            status.text = "Model status: Installed and SHA-256 verified.\n\n" + currentStorageText()
            progress.progress = 100
        }
    }

    private fun confirmDownload() {
        if (JarvisSemanticModelManager.isInstalled(this)) {
            Toast.makeText(this, "The semantic memory model is already installed.", Toast.LENGTH_LONG).show()
            refreshInstalledState()
            return
        }
        val message = "This download is approximately 475 MB plus a small tokenizer file. It will use a cellular mobile-data connection only; Wi-Fi will not be used. Mobile data charges may apply. Continue?"
        AlertDialog.Builder(this)
            .setTitle("Confirm Mobile Data Download")
            .setMessage(message)
            .setNegativeButton("Not now", null)
            .setPositiveButton("Start Download") { _, _ ->
                JarvisSemanticModelManager.enqueueDownload(this)
                status.text = "Download queued. Network policy: mobile data only.\n\n" + currentStorageText()
                Toast.makeText(this, "Semantic model download queued.", Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun observeDownload() {
        WorkManager.getInstance(this)
            .getWorkInfosForUniqueWorkLiveData("jarvis_semantic_e5_model_download")
            .observe(this, Observer { infos ->
                val work = infos?.firstOrNull() ?: return@Observer
                val percent = work.progress.getInt("progress", 0).coerceIn(0, 100)
                progress.progress = percent
                when (work.state) {
                    WorkInfo.State.ENQUEUED -> status.text = "Waiting for a cellular mobile-data connection. Wi-Fi is not used.\n\n" + currentStorageText()
                    WorkInfo.State.RUNNING -> status.text = "Downloading and verifying model: $percent%\n\n" + currentStorageText()
                    WorkInfo.State.SUCCEEDED -> {
                        progress.progress = 100
                        status.text = if (JarvisSemanticModelManager.isInstalled(this))
                            "Download complete. Model files passed SHA-256 verification and are ready for local semantic search.\n\n" + currentStorageText()
                        else "Download finished, but model verification is not complete. Please retry."
                        mobileButton.isEnabled = !JarvisSemanticModelManager.isInstalled(this)
                    }
                    WorkInfo.State.FAILED -> {
                        val error = work.outputData.getString("error") ?: "Download failed. Check your connection and try again."
                        status.text = "Download failed: $error\n\n" + currentStorageText()
                    }
                    WorkInfo.State.CANCELLED -> status.text = "Download cancelled. You can start it again at any time.\n\n" + currentStorageText()
                    WorkInfo.State.BLOCKED -> status.text = "Download is waiting for its prerequisites."
                }
            })
    }
}
