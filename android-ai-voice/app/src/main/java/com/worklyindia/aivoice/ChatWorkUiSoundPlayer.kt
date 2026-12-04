package com.worklyindia.aivoice

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/**
 * Native playback catalogue for the Workly India UI sound set ported to ChatWork.
 * Call initialize() once from the owning Activity, then play() from the matching
 * UI event handlers. Charging sounds remain owned by ChatWorkChargingMonitorService.
 */
object ChatWorkUiSoundPlayer {
    enum class Sound {
        BUTTON_CLICK, ERROR, FAVORITE, MESSAGE_RECEIVED, MESSAGE_SENT,
        NOTIFICATION, PAGE_TRANSITION, PULL_REFRESH, SUCCESS, SWIPE, TAB_SWITCH, TAP
    }

    @Volatile private var pool: SoundPool? = null
    private val loaded = mutableMapOf<Sound, Int>()
    private val ready = mutableSetOf<Int>()

    @Synchronized
    fun initialize(context: Context) {
        if (pool != null) return
        val soundPool = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            synchronized(ready) {
                if (status == 0) ready.add(sampleId)
            }
        }
        pool = soundPool
        val app = context.applicationContext
        val resources = mapOf(
            Sound.BUTTON_CLICK to R.raw.ui_button_click,
            Sound.ERROR to R.raw.ui_error,
            Sound.FAVORITE to R.raw.ui_favorite,
            Sound.MESSAGE_RECEIVED to R.raw.ui_message_received,
            Sound.MESSAGE_SENT to R.raw.ui_message_sent,
            Sound.NOTIFICATION to R.raw.ui_notification,
            Sound.PAGE_TRANSITION to R.raw.ui_page_transition,
            Sound.PULL_REFRESH to R.raw.ui_pull_refresh,
            Sound.SUCCESS to R.raw.ui_success,
            Sound.SWIPE to R.raw.ui_swipe,
            Sound.TAB_SWITCH to R.raw.ui_tab_switch,
            Sound.TAP to R.raw.ui_tap
        )
        resources.forEach { (sound, resourceId) ->
            loaded[sound] = soundPool.load(app, resourceId, 1)
        }
    }

    fun play(sound: Sound, volume: Float = 1f) {
        val soundPool = pool ?: return
        val sampleId = synchronized(this) { loaded[sound] } ?: return
        val isReady = synchronized(ready) { ready.contains(sampleId) }
        if (!isReady) return
        val gain = volume.coerceIn(0f, 1f)
        soundPool.play(sampleId, gain, gain, 1, 0, 1f)
    }

    @Synchronized
    fun release() {
        pool?.release()
        pool = null
        loaded.clear()
        synchronized(ready) { ready.clear() }
    }
}
