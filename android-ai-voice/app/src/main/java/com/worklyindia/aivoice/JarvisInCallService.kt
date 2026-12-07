package com.worklyindia.aivoice

import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService

/** Carrier/SIM call bridge. Android binds this only when ChatWork is the selected dialer. */
class JarvisInCallService : InCallService() {
    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = publish(call)
        override fun onDetailsChanged(call: Call, details: Call.Details) = publish(call)
        override fun onCallDestroyed(call: Call) {
            if (activeCall === call) activeCall = null
            publish(null)
        }
    }
    override fun onCreate() { super.onCreate(); instance = this }
    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        activeCall?.unregisterCallback(callback)
        activeCall = call
        call.registerCallback(callback)
        publish(call)
        runCatching {
            startActivity(Intent(this, JarvisPhoneActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(JarvisPhoneActivity.EXTRA_FROM_TELECOM, true))
        }
    }
    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callback)
        if (activeCall === call) activeCall = null
        publish(activeCall)
        super.onCallRemoved(call)
    }
    fun answer() { activeCall?.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY) }
    fun reject() { activeCall?.reject(false, null) }
    fun disconnect() { activeCall?.disconnect() }
    fun hold() { activeCall?.hold() }
    fun unhold() { activeCall?.unhold() }
    fun mute(value: Boolean) { setMuted(value) }
    fun speaker(value: Boolean) {
        setAudioRoute(if (value) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE)
    }
    override fun onDestroy() {
        activeCall?.unregisterCallback(callback)
        if (instance === this) instance = null
        super.onDestroy()
    }
    companion object {
        const val ACTION_CALL_CHANGED = "com.worklyindia.chatwork.CALL_CHANGED"
        const val EXTRA_STATE = "state"
        const val EXTRA_NUMBER = "number"
        const val EXTRA_INCOMING = "incoming"
        @Volatile var instance: JarvisInCallService? = null
            private set
        @Volatile var activeCall: Call? = null
            private set
        fun publish(call: Call?) {
            val service = instance ?: return
            service.sendBroadcast(Intent(ACTION_CALL_CHANGED).setPackage(service.packageName)
                .putExtra(EXTRA_STATE, call?.state ?: Call.STATE_DISCONNECTED)
                .putExtra(EXTRA_NUMBER, call?.details?.handle?.schemeSpecificPart.orEmpty())
                .putExtra(EXTRA_INCOMING, call?.details?.callDirection == Call.Details.DIRECTION_INCOMING))
        }
    }
}
