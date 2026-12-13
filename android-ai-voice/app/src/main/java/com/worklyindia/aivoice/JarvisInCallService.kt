package com.worklyindia.aivoice

import android.content.Intent
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile

/**
 * Android Telecom bridge for real carrier/SIM calls.
 * Handles multiple simultaneous calls so call waiting can be surfaced by the UI.
 */
class JarvisInCallService : InCallService() {
    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state == Call.STATE_DISCONNECTED) removeCall(call)
            else publish(call)
        }
        override fun onDetailsChanged(call: Call, details: Call.Details) = publish(call)
        override fun onCallDestroyed(call: Call) = removeCall(call)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        synchronized(calls) {
            if (!calls.contains(call)) calls.add(call)
            activeCall = call
        }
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
        removeCall(call)
        super.onCallRemoved(call)
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        super.onCallAudioStateChanged(audioState)
        currentAudioRoute = audioState.route
        supportedAudioRoutes = audioState.supportedRouteMask
        publish(activeCall)
    }

    fun answer() {
        activeCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    fun reject() {
        activeCall?.reject(false, null)
    }

    fun disconnect() {
        activeCall?.disconnect()
    }

    fun hold() {
        activeCall?.hold()
    }

    fun unhold() {
        activeCall?.unhold()
    }

    fun mute(value: Boolean) {
        setMuted(value)
    }

    fun setRoute(route: Int) {
        if (supportedAudioRoutes and route != 0) setAudioRoute(route)
    }

    fun playDtmf(digit: Char) {
        if (digit in "0123456789*#") activeCall?.playDtmfTone(digit)
    }

    fun stopDtmf() {
        activeCall?.stopDtmfTone()
    }

    fun switchCall() {
        val current = activeCall ?: return
        val other = synchronized(calls) {
            calls.lastOrNull { it !== current && it.state != Call.STATE_DISCONNECTED && it.state != Call.STATE_NEW }
        } ?: return
        runCatching {
            when (current.state) {
                Call.STATE_ACTIVE -> current.hold()
                Call.STATE_RINGING -> {
                    // Answering the waiting call lets Telecom hold the existing active call.
                    current.answer(VideoProfile.STATE_AUDIO_ONLY)
                    activeCall = current
                    publish(current)
                    return
                }
            }
            when (other.state) {
                Call.STATE_HOLDING -> other.unhold()
                Call.STATE_RINGING -> other.answer(VideoProfile.STATE_AUDIO_ONLY)
            }
            activeCall = other
            publish(other)
        }
    }

    private fun removeCall(call: Call) {
        call.unregisterCallback(callback)
        synchronized(calls) {
            calls.remove(call)
            if (activeCall === call) {
                activeCall = calls.lastOrNull {
                    it.state != Call.STATE_DISCONNECTED && it.state != Call.STATE_NEW
                }
            }
        }
        publish(activeCall)
    }

    override fun onDestroy() {
        synchronized(calls) {
            calls.toList().forEach { it.unregisterCallback(callback) }
            calls.clear()
            activeCall = null
        }
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_CALL_CHANGED = "com.worklyindia.chatwork.CALL_CHANGED"
        const val EXTRA_STATE = "state"
        const val EXTRA_NUMBER = "number"
        const val EXTRA_INCOMING = "incoming"
        const val EXTRA_CALL_COUNT = "call_count"
        const val EXTRA_AUDIO_ROUTE = "audio_route"
        const val EXTRA_SUPPORTED_ROUTES = "supported_routes"

        @Volatile var instance: JarvisInCallService? = null
            private set
        @Volatile var activeCall: Call? = null
            private set
        val calls: MutableList<Call> = java.util.Collections.synchronizedList(mutableListOf())
        @Volatile var currentAudioRoute: Int = CallAudioState.ROUTE_EARPIECE
            private set
        @Volatile var supportedAudioRoutes: Int = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER
            private set

        fun publish(call: Call?) {
            val service = instance ?: return
            val callCount = synchronized(calls) { calls.count { it.state != Call.STATE_DISCONNECTED } }
            service.sendBroadcast(Intent(ACTION_CALL_CHANGED).setPackage(service.packageName)
                .putExtra(EXTRA_STATE, call?.state ?: Call.STATE_DISCONNECTED)
                .putExtra(EXTRA_NUMBER, call?.details?.handle?.schemeSpecificPart.orEmpty())
                .putExtra(EXTRA_INCOMING, call?.details?.callDirection == Call.Details.DIRECTION_INCOMING)
                .putExtra(EXTRA_CALL_COUNT, callCount)
                .putExtra(EXTRA_AUDIO_ROUTE, currentAudioRoute)
                .putExtra(EXTRA_SUPPORTED_ROUTES, supportedAudioRoutes))
        }
    }
}
