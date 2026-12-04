package com.worklyindia.aivoice

import android.content.Context

internal object ChatWorkChargingReporter {
    fun capture(context: Context, module: String, severity: String, vararg details: Any?, source: String? = null) {
        val throwable = details.filterIsInstance<Throwable>().firstOrNull()
        val detail = details.filterNot { it is Throwable }.joinToString(" ") { it.toString() }
        val error = throwable ?: IllegalStateException(
            listOf(detail, source?.let { "source=" + it }.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
        )
        JarvisErrorReporter.report(context.applicationContext, error, "charging_" + module)
    }
}
