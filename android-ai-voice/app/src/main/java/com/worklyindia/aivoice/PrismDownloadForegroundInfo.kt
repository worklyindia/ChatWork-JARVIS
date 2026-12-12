package com.worklyindia.aivoice

import android.app.Notification
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.ForegroundInfo

/**
 * WorkManager must receive the foreground-service type in ForegroundInfo on
 * Android 10+. The merged SystemForegroundService manifest declaration alone
 * does not supply the runtime type passed to startForeground().
 */
internal object PrismDownloadForegroundInfo {
    fun dataSync(notificationId: Int, notification: Notification): ForegroundInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }
}
