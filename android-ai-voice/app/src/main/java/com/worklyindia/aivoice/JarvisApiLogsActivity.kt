package com.worklyindia.aivoice

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Date
import java.util.Locale

/** Workly India Developer API Logs-inspired viewer for ChatWork's local provider request history. */
class JarvisApiLogsActivity : Activity() {
    private var rows = emptyList<JarvisApiLogStore.Log>()
    private var total = 0
    private var loading = false
    private var offset = 0
    private lateinit var list: LinearLayout
    private lateinit var subtitleLabel: TextView
    private val pageSize = 3
    private val dark get() = ChatWorkTheme.isDark(this)
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = if (dark) 0xFF171A1F.toInt() else 0xFFFFFFFF.toInt()
    private val ink get() = if (dark) 0xFFECEEF2.toInt() else 0xFF171816.toInt()
    private val muted get() = if (dark) 0xFF9BA3AF.toInt() else 0xFF5F605A.toInt()
    private val line get() = if (dark) 0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt()
    private val accent = 0xFFE4572E.toInt()
    private fun dateFormat(value: Long = System.currentTimeMillis()) = java.text.SimpleDateFormat("d MMM yyyy", Locale("en", "IN")).format(Date(value))
    private fun timeFormat(value: Long) = java.text.SimpleDateFormat("h:mm:ss a", Locale("en", "IN")).format(Date(value))

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun since(): Long {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
        calendar.set(java.util.Calendar.MINUTE, 0)
        calendar.set(java.util.Calendar.SECOND, 0)
        calendar.set(java.util.Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        buildPage()
        refresh()
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun outlinedButton(label: String, action: () -> Unit): TextView =
        text(label, 21f, ink).apply {
            gravity = Gravity.CENTER
            minWidth = dp(42)
            minHeight = dp(44)
            contentDescription = label
            background = GradientDrawable().apply {
                setColor(surface)
                setStroke(dp(1), line)
                cornerRadius = dp(13).toFloat()
            }
            setOnClickListener { action() }
        }

    private fun buildPage() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = android.graphics.drawable.ColorDrawable(bg)
        }
        header.addView(outlinedButton("‹") { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(text("API Logs", 20f, ink, true).apply { setPadding(dp(12), 0, 0, 0) },
            LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(outlinedButton("↓") { downloadCompleteReport() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header, LinearLayout.LayoutParams(-1, dp(56)))
        root.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(20))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(18), dp(2), dp(13))
        }
        subtitleLabel = text("Generated ${dateFormat()} · Loading requests…", 11f, muted).apply {
            setPadding(0, dp(6), 0, 0)
        }
        section.addView(subtitleLabel)
        content.addView(section)
        content.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)
        setContentView(root)
    }

    private fun rounded(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(radius).toFloat()
    }

    private fun refresh() {
        offset = 0
        rows = emptyList()
        total = 0
        loading = true
        list.removeAllViews()
        Thread({
            val count = JarvisApiLogStore.count(this, since())
            val data = JarvisApiLogStore.recent(this, since(), pageSize, 0)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                total = count
                rows = data
                offset = data.size
                loading = false
                renderRows()
            }
        }, "ChatWork-api-logs").start()
    }

    private fun renderRows() {
        list.removeAllViews()
        subtitleLabel.text = "Generated ${dateFormat()} · $total ${if (total == 1) "request" else "requests"} stored locally"
        if (rows.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(55), dp(20), dp(55))
                addView(text("◷", 34f, muted))
                addView(text("No API requests today", 15f, ink, true).apply { setPadding(0, dp(12), 0, 0) })
                addView(text("Requests made through saved AI APIs will appear here.", 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
            }
            list.addView(empty)
        } else {
            rows.forEach { log ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(2), dp(14), dp(2), dp(14))
                    setOnClickListener { showDetails(log) }
                    isClickable = true
                    background = android.graphics.drawable.ColorDrawable(bg)
                }
                val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                top.addView(text(log.method, 10f, ink, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(7), dp(4), dp(7), dp(4))
                    background = rounded(if (dark) 0xFF252B34.toInt() else 0xFFEAEAE5.toInt(), line, 4)
                })
                top.addView(text(log.endpoint, 12f, ink, true).apply {
                    maxLines = 2
                    setPadding(dp(8), 0, dp(4), 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                val code = if (log.statusCode < 0) "ERR" else log.statusCode.toString()
                top.addView(text(code, 11f, statusColor(log.statusCode), true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = rounded(statusColor(log.statusCode).and(0x00FFFFFF) or 0x12000000, line, 4)
                })
                item.addView(top)
                item.addView(text(log.provider + " · " + log.model, 11f, muted).apply { setPadding(0, dp(7), 0, 0) })
                if (!log.errorMessage.isNullOrBlank()) item.addView(text(log.errorMessage, 11f, 0xFFE05252.toInt()).apply { setPadding(0, dp(6), 0, 0); maxLines = 3 })
                item.addView(text(dateFormat(log.createdAt) + " · " + timeFormat(log.createdAt) + "     ◷ " + log.responseTimeMs + " ms",
                    10f, muted).apply { setPadding(0, dp(8), 0, 0) })
                list.addView(item)
                list.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }
    }

    private fun statusColor(status: Int): Int = when {
        status < 0 -> 0xFFE05252.toInt()
        status >= 500 -> 0xFFE05252.toInt()
        status >= 400 -> 0xFFE5A13A.toInt()
        status >= 300 -> 0xFF438BD6.toInt()
        else -> 0xFF2E9B68.toInt()
    }

    private fun showDetails(log: JarvisApiLogStore.Log) {
        val dialog = Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        header.addView(outlinedButton("‹") { dialog.dismiss() })
        val title = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        title.addView(text("API Log Details", 18f, ink, true))
        title.addView(text(log.provider + " · " + log.model, 10f, muted))
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text(if (log.statusCode < 0) "ERR" else log.statusCode.toString(), 12f, statusColor(log.statusCode), true))
        root.addView(header)
        root.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))

        var rawMode = false
        val tabRow = LinearLayout(this).apply {
            setPadding(dp(14), dp(10), dp(14), dp(8))
        }
        val detailsTab = Button(this).apply { text = "Details"; isAllCaps = false }
        val rawTab = Button(this).apply { text = "Raw"; isAllCaps = false }
        tabRow.addView(detailsTab, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabRow.addView(rawTab, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(8) })
        root.addView(tabRow)
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(20))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun addDetail(label: String, value: String) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.TOP
                setPadding(0, dp(11), 0, dp(11))
            }
            row.addView(text(label, 12f, muted), LinearLayout.LayoutParams(dp(112), -2))
            row.addView(text(value, 11f, if (label == "error" && log.errorMessage != null) 0xFFE05252.toInt() else ink).apply {
                typeface = Typeface.MONOSPACE
            }, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(row)
            body.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        fun renderBody() {
            body.removeAllViews()
            if (rawMode) {
                val raw = log.rawJson()
                body.addView(text(raw, 11f, ink).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    setPadding(0, dp(10), 0, dp(10))
                })
                body.addView(Button(this).apply {
                    text = "Copy raw log"
                    isAllCaps = false
                    setOnClickListener { copy(raw); Toast.makeText(this@JarvisApiLogsActivity, "Copied", Toast.LENGTH_SHORT).show() }
                })
            } else {
                addDetail("id", log.id.toString())
                addDetail("timestamp", dateFormat(log.createdAt) + " · " + timeFormat(log.createdAt))
                addDetail("service", log.provider)
                addDetail("action", "chat_completion")
                addDetail("method", log.method)
                addDetail("status", if (log.statusCode < 0) "Network / client error" else log.statusCode.toString())
                addDetail("level", if (log.statusCode >= 500 || log.statusCode < 0) "error" else if (log.statusCode >= 400) "warning" else "info")
                addDetail("response_time", log.responseTimeMs.toString() + " ms")
                addDetail("response_size", log.responseSizeBytes.toString() + " bytes")
                addDetail("path", log.endpoint)
                addDetail("model", log.model)
                addDetail("error", log.errorMessage ?: "—")
                body.addView(Button(this).apply {
                    text = "Copy details"
                    isAllCaps = false
                    setOnClickListener {
                        val summary = log.rawJson()
                        copy(summary)
                        Toast.makeText(this@JarvisApiLogsActivity, "Copied", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
        detailsTab.setOnClickListener { rawMode = false; renderBody() }
        rawTab.setOnClickListener { rawMode = true; renderBody() }
        renderBody()
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }


    private fun downloadCompleteReport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "ChatWork-API-Logs-" + java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".csv")
        }
        runCatching { startActivityForResult(intent, 902) }
            .onFailure { Toast.makeText(this, "Could not open report download: " + (it.message ?: "unknown error"), Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Legacy document picker callback for report export")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 902 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread({
            try {
                val allRows = JarvisApiLogStore.all(this, since())
                fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
                val report = buildString {
                    appendLine("id,provider,model,endpoint,method,status,response_time_ms,error,created_at,response_size_bytes")
                    allRows.forEach { log ->
                        appendLine(listOf(
                            log.id.toString(), csv(log.provider), csv(log.model), csv(log.endpoint), csv(log.method),
                            log.statusCode.toString(), log.responseTimeMs.toString(), csv(log.errorMessage.orEmpty()),
                            csv(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(log.createdAt))),
                            log.responseSizeBytes.toString()
                        ).joinToString(","))
                    }
                }
                contentResolver.openOutputStream(uri, "w")?.use { it.write(report.toByteArray(Charsets.UTF_8)) }
                    ?: error("Could not write the selected file.")
                runOnUiThread { Toast.makeText(this, "Complete API log report saved · " + allRows.size + " requests", Toast.LENGTH_LONG).show() }
            } catch (error: Exception) {
                runOnUiThread { Toast.makeText(this, "Report download failed: " + (error.message ?: error.javaClass.simpleName), Toast.LENGTH_LONG).show() }
            }
        }, "ChatWork-api-log-export").start()
    }

    private fun copy(value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ChatWork API log", value))
    }

}
