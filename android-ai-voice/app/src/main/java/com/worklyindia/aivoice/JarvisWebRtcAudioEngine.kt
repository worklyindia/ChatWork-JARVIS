package com.worklyindia.aivoice

import android.content.Context
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.IceCandidate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Audio-only WebRTC media leg for app-owned ChatWork VoIP.
 *
 * Signaling is deliberately injected by the caller: never send SDP/ICE through a
 * public room or embed a TURN secret in the APK. A session must have TURN credentials
 * before it can be marked production-ready; STUN-only paths fail on many carrier NATs.
 */
internal class JarvisWebRtcAudioEngine(
    context: Context,
    private val turnServers: List<PeerConnection.IceServer>,
    stunServers: List<PeerConnection.IceServer> = emptyList(),
    private val listener: Listener
) : AutoCloseable {

    interface Listener {
        fun onLocalDescription(type: SessionDescription.Type, sdp: String)
        fun onLocalIceCandidate(candidate: IceCandidate)
        fun onConnectionState(state: PeerConnection.PeerConnectionState)
        fun onRemoteAudioTrack(track: AudioTrack)
        fun onFailure(message: String)
    }

    private val appContext = context.applicationContext
    private val closed = AtomicBoolean(false)
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private val factory: PeerConnectionFactory
    private val audioSource: AudioSource
    private val localAudioTrack: AudioTrack
    private val peer: PeerConnection

    init {
        require(turnServers.isNotEmpty()) {
            "TURN credentials are required before starting a production VoIP call."
        }
        initializeFactory(appContext)
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        audioSource = factory.createAudioSource(MediaConstraints())
        localAudioTrack = factory.createAudioTrack("chatwork-jarvis-mic", audioSource)
        localAudioTrack.setEnabled(true)

        val config = PeerConnection.RTCConfiguration(stunServers + turnServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = PeerConnection.IceTransportsType.ALL
        }
        peer = factory.createPeerConnection(config, observer())
            ?: error("WebRTC could not create a peer connection.")
        check(peer.addTrack(localAudioTrack, listOf("chatwork-audio")) != null) {
            "WebRTC could not attach the microphone audio track."
        }
    }

    fun createOffer() {
        checkOpen()
        peer.createOffer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(description: SessionDescription) {
                peer.setLocalDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        listener.onLocalDescription(description.type, description.description)
                    }
                    override fun onSetFailure(error: String) = fail("Could not set local offer: $error")
                }, description)
            }
            override fun onCreateFailure(error: String) = fail("Could not create VoIP offer: $error")
        }, MediaConstraints())
    }

    fun acceptOffer(sdp: String) {
        checkOpen()
        val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        peer.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                flushRemoteCandidates()
                peer.createAnswer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(answer: SessionDescription) {
                        peer.setLocalDescription(object : SdpObserverAdapter() {
                            override fun onSetSuccess() {
                                listener.onLocalDescription(answer.type, answer.description)
                            }
                            override fun onSetFailure(error: String) = fail("Could not set local answer: $error")
                        }, answer)
                    }
                    override fun onCreateFailure(error: String) = fail("Could not create VoIP answer: $error")
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String) = fail("Could not accept remote offer: $error")
        }, offer)
    }

    fun acceptAnswer(sdp: String) {
        checkOpen()
        peer.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() = flushRemoteCandidates()
            override fun onSetFailure(error: String) = fail("Could not accept remote answer: $error")
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    fun addRemoteIceCandidate(candidate: IceCandidate) {
        checkOpen()
        synchronized(pendingRemoteCandidates) {
            if (peer.remoteDescription == null) pendingRemoteCandidates += candidate
            else if (!peer.addIceCandidate(candidate)) fail("Could not add remote ICE candidate.")
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        if (!closed.get()) localAudioTrack.setEnabled(enabled)
    }

    private fun flushRemoteCandidates() {
        val queued = synchronized(pendingRemoteCandidates) {
            pendingRemoteCandidates.toList().also { pendingRemoteCandidates.clear() }
        }
        queued.forEach { if (!peer.addIceCandidate(it)) fail("Could not add queued remote ICE candidate.") }
    }

    private fun observer() = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidate(candidate: IceCandidate) = listener.onLocalIceCandidate(candidate)
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onAddStream(stream: org.webrtc.MediaStream) = Unit
        override fun onRemoveStream(stream: org.webrtc.MediaStream) = Unit
        override fun onDataChannel(channel: org.webrtc.DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out org.webrtc.MediaStream>) {
            (receiver.track() as? AudioTrack)?.let(listener::onRemoteAudioTrack)
        }
        override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
            (transceiver.receiver.track() as? AudioTrack)?.let(listener::onRemoteAudioTrack)
        }
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            listener.onConnectionState(state)
        }
    }

    private fun checkOpen() = check(!closed.get()) { "VoIP media engine is closed." }
    private fun fail(message: String) { if (!closed.get()) listener.onFailure(message.take(300)) }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { localAudioTrack.setEnabled(false) }
        runCatching { peer.close() }
        runCatching { peer.dispose() }
        runCatching { localAudioTrack.dispose() }
        runCatching { audioSource.dispose() }
        runCatching { factory.dispose() }
    }

    private abstract class SdpObserverAdapter : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = Unit
        override fun onSetFailure(error: String) = Unit
    }

    companion object {
        @Volatile private var initialized = false
        @Synchronized private fun initializeFactory(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context)
                    .createInitializationOptions()
            )
            initialized = true
        }

        fun iceServer(uri: String, username: String, password: String): PeerConnection.IceServer {
            require(uri.startsWith("turn:", true) || uri.startsWith("turns:", true)) {
                "Only TURN/TURNS endpoints are accepted as relay credentials."
            }
            require(username.isNotBlank() && password.isNotBlank()) {
                "Short-lived TURN username and credential are required."
            }
            return PeerConnection.IceServer.builder(uri)
                .setUsername(username)
                .setPassword(password)
                .createIceServer()
        }
    }
}
