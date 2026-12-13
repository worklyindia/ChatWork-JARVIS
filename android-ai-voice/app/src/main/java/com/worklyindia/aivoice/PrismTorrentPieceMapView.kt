package com.worklyindia.aivoice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Compact visual map of aria2's hex-encoded torrent piece bitfield. */
internal class PrismTorrentPieceMapView(context: Context) : View(context) {
    private var bitfield: String = ""
    private val present = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val missing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val separator = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun setPieceBitfield(value: String, darkMode: Boolean) {
        bitfield = value.removePrefix("0x").filter { it in "0123456789abcdefABCDEF" }.take(2048)
        present.color = Color.rgb(22, 163, 74)
        missing.color = if (darkMode) Color.rgb(65, 72, 84) else Color.rgb(218, 224, 232)
        separator.color = if (darkMode) Color.rgb(24, 28, 35) else Color.WHITE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bitfield.isBlank() || width <= 0 || height <= 0) return
        val bitCount = min(bitfield.length * 4, MAX_VISIBLE_PIECES)
        val columns = min(64, max(8, bitCount))
        val rows = ceil(bitCount.toDouble() / columns).toInt().coerceAtLeast(1)
        val cellWidth = width.toFloat() / columns
        val cellHeight = height.toFloat() / rows
        for (index in 0 until bitCount) {
            val nibble = bitfield[index / 4].digitToInt(16)
            val isPresent = (nibble and (1 shl (3 - index % 4))) != 0
            val left = (index % columns) * cellWidth
            val top = (index / columns) * cellHeight
            val paint = if (isPresent) present else missing
            canvas.drawRect(left + 0.5f, top + 0.5f, left + cellWidth - 0.5f, top + cellHeight - 0.5f, paint)
        }
    }

    private companion object {
        const val MAX_VISIBLE_PIECES = 2048
    }
}
