package com.directgames.play

import android.content.Context
import android.media.AudioAttributes
import android.view.Surface
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenDecoders
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * The connection to a console on which a game runs: its picture and sound come here, the controllers go
 * there. Who gets the console and passes the two sides' offers along is the store engine
 * (native/stores/src/shop/xbox/stream.rs).
 *
 * From the native player of Even Better Xcloud (The412Banner, GPL-3.0); what is said on the four channels
 * is as in Greenlight's player by unknownskl (MIT).
 */
class Stream(private val context: Context, private val told: Told) : Pads.Way {
    /** Comes on any thread. */
    interface Told {
        fun size(width: Int, height: Int)
        /** null: it stands again. */
        fun state(problem: String?, over: Boolean)
        fun rumble(n: Int, strong: Int, weak: Int, ms: Int)
    }

    private val egl = EglBase.create()
    private val picture = ScreenDecoders(egl.eglBaseContext) { w, h -> told.size(w, h) }
    private var sound: JavaAudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    @Volatile private var peer: PeerConnection? = null
    @Volatile private var lines: Lines? = null
    @Volatile private var closed = false

    /** Where the picture goes; null: nowhere, before the old surface is gone. */
    fun screen(s: Surface?) = picture.screen(s)
    fun mute(on: Boolean) { sound?.setSpeakerMute(on) }

    /** [ask] asks the engine. Not on the main thread. */
    fun connect(library: File, ask: (String, JSONObject) -> Any?) {
        // Pictures are not held back to even them out: for a game early counts more than even.
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
            .setFieldTrials("WebRTC-ForcePlayoutDelay/min_ms:0,max_ms:0/WebRTC-ZeroPlayoutDelay/min_pacing:0ms,max_decode_queue_size:8/")
            .setNativeLibraryLoader { System.load(library.path); true }.createInitializationOptions())
        // As a game's sound, not as a call's: in stereo, and wherever the phone plays its sound.
        val sound = JavaAudioDeviceModule.builder(context).setUseStereoOutput(true)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).createAudioDeviceModule()
        this.sound = sound
        val factory = PeerConnectionFactory.builder().setAudioDeviceModule(sound).setVideoDecoderFactory(picture)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)).createPeerConnectionFactory()
        this.factory = factory
        val peer = factory.createPeerConnection(PeerConnection.RTCConfiguration(emptyList()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }, Watch()) ?: throw IOException("The connection could not be made")
        this.peer = peer
        peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV))
        peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        lines = Lines(peer)

        val offer = SessionDescription(SessionDescription.Type.OFFER, offer(wait { peer.createOffer(it, MediaConstraints()) }!!.description))
        wait { peer.setLocalDescription(it, offer) }
        val answer = ask("stream_offer", JSONObject().put("sdp", offer.description)) as String
        wait { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
        found.await(3, TimeUnit.SECONDS)
        val ours = synchronized(ways) { ways.toList() }.map { JSONObject().put("candidate", it.sdp).put("sdpMid", it.sdpMid).put("sdpMLineIndex", it.sdpMLineIndex).put("usernameFragment", JSONObject.NULL) }
        val theirs = ask("stream_paths", JSONObject().put("paths", JSONArray(ours))) as JSONArray
        for (i in 0 until theirs.length()) theirs.getJSONObject(i).let { peer.addIceCandidate(IceCandidate(it.getString("mid"), it.getInt("index"), it.getString("line"))) }
    }

    private fun wait(start: (SdpObserver) -> Unit): SessionDescription? {
        val done = CompletableFuture<SessionDescription?>()
        start(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) { done.complete(d) }
            override fun onSetSuccess() { done.complete(null) }
            override fun onCreateFailure(why: String?) { done.completeExceptionally(IOException(why)) }
            override fun onSetFailure(why: String?) { done.completeExceptionally(IOException(why)) }
        })
        return done.get(15, TimeUnit.SECONDS)
    }

    private val ways = ArrayList<IceCandidate>()
    private val found = CountDownLatch(1)

    private inner class Watch : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) { synchronized(ways) { ways += c } }
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) { if (s == PeerConnection.IceGatheringState.COMPLETE) found.countDown() }
        override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
            android.util.Log.i("DirectGames", "stream: $s")
            if (!closed) when (s) {
                PeerConnection.PeerConnectionState.CONNECTED -> told.state(null, false)
                PeerConnection.PeerConnectionState.DISCONNECTED -> told.state("Connection lost…", false)
                PeerConnection.PeerConnectionState.FAILED -> told.state("The connection to the console was lost", true)
                else -> {}
            }
        }
        override fun onSignalingChange(s: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(b: Boolean) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
        override fun onAddStream(s: MediaStream) {}
        override fun onRemoveStream(s: MediaStream) {}
        override fun onDataChannel(c: DataChannel) {}
        override fun onRenegotiationNeeded() {}
    }

    /** "1920 × 1080 · 60 FPS · 24 ms", since this was last asked. */
    fun facts(say: (String) -> Unit) {
        val p = peer ?: return
        if (closed) return
        p.getStats { r ->
            val video = r.statsMap.values.firstOrNull { it.type == "inbound-rtp" && it.members["kind"] == "video" }?.members ?: return@getStats
            val pair = r.statsMap.values.filter { it.type == "candidate-pair" && it.members["currentRoundTripTime"] != null }.maxByOrNull { (it.members["lastPacketReceivedTimestamp"] as? Number)?.toDouble() ?: 0.0 }
            fun n(k: String) = (video[k] as? Number)?.toInt() ?: 0
            say(listOfNotNull("${n("frameWidth")} × ${n("frameHeight")}".takeIf { n("frameWidth") > 0 }, "${n("framesPerSecond")} FPS", (pair?.members?.get("currentRoundTripTime") as? Number)?.let { "${(it.toDouble() * 1000).toInt()} ms" }).joinToString(" · "))
        }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { lines?.close() }
        runCatching { peer?.dispose() }
        peer = null
        runCatching { factory?.dispose() }
        runCatching { sound?.release() }
        picture.release()
        runCatching { egl.release() }
    }

    // ---- controllers

    private val pads = Array(Pads.PLACES) { Pad() }
    private val here = BooleanArray(Pads.PLACES)
    /** The console's own button, for a moment. */
    fun guide() { lines?.guide() }

    override fun open(n: Int) { here[n] = true; lines?.announce(n) }
    override fun tell(n: Int, buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float, l2: Float, r2: Float, directions: Int) { pads[n] = Pad(buttons(buttons, directions), lx, ly, rx, ry, l2, r2); lines?.changed() }
    override fun close(n: Int, opened: Boolean) {}

    /** The four channels. Everything that is sent goes through one thread. */
    private inner class Lines(p: PeerConnection) {
        private val chat = line(p, "chat", "chatV1")
        private val control = line(p, "control", "controlV1")
        private val input = line(p, "input", "1.0")
        private val message = line(p, "message", "messageV1")
        private val thread = Executors.newSingleThreadScheduledExecutor { Thread(it, "stream-input") }
        @Volatile private var ready = false
        private var number = 0
        private val sent = arrayOfNulls<Pad>(Pads.PLACES)
        private var sentAt = 0L
        private var guideUntil = 0L

        private fun line(p: PeerConnection, name: String, protocol: String): DataChannel = p.createDataChannel(name, DataChannel.Init().apply { ordered = true; this.protocol = protocol }).also { c ->
            c.registerObserver(object : DataChannel.Observer {
                private var open = false
                override fun onBufferedAmountChange(before: Long) {}
                override fun onStateChange() { if (!open && c.state() == DataChannel.State.OPEN) { open = true; if (name == "message") say(c, JSONObject().put("type", "Handshake").put("version", "messageV1").put("id", "be0bfc6d-1e83-4c8a-90ed-fa8601c5a179").put("cv", "0")) } }
                override fun onMessage(b: DataChannel.Buffer) {
                    runCatching {
                        when (name) {
                            "message" -> heard(JSONObject(Charsets.UTF_8.decode(b.data).toString()))
                            "input" -> rumble(b.data)?.let { told.rumble(it[0], it[1], it[2], it[3]) }
                        }
                    }.onFailure { android.util.Log.w("DirectGames", "stream: $name", it) }
                }
            })
        }

        private fun say(c: DataChannel, o: JSONObject) { if (c.state() == DataChannel.State.OPEN) c.send(DataChannel.Buffer(ByteBuffer.wrap(o.toString().toByteArray()), false)) }
        private fun send(b: ByteBuffer) { if (input.state() == DataChannel.State.OPEN) input.send(DataChannel.Buffer(b, true)) }

        private fun heard(o: JSONObject) {
            when (o.optString("type")) {
                "HandshakeAck" -> thread.execute { runCatching { begin() }.onFailure { android.util.Log.w("DirectGames", "stream", it) } }
                "TransactionStart", "Message" -> when (o.optString("target")) {
                    "/streaming/sessionLifetimeManagement/serverInitiatedDisconnect" -> {
                        answer(o, "\"\"")
                        val why = runCatching { JSONObject(o.optString("content")).optString("reason") }.getOrDefault("")
                        // Said first when nobody has pressed anything for a while.
                        if (why != "WarningForBeingIdle" && !closed) told.state("The console has ended the game", true)
                    }
                    "/streaming/systemUi/messages/ShowMessageDialog" -> answer(o, "{\"Result\":0}")
                }
            }
        }

        private fun answer(o: JSONObject, content: String) = say(message, JSONObject().put("type", "TransactionComplete").put("content", content).put("id", o.optString("id")).put("cv", ""))

        private fun pad(n: Int, there: Boolean) = say(control, JSONObject().put("message", "gamepadChanged").put("gamepadIndex", n).put("wasAdded", there))

        private fun begin() {
            say(control, JSONObject().put("message", "authorizationRequest").put("accessKey", "4BDB3609-C1F1-4195-9B37-FEFF45DA8B8E"))
            // As Greenlight does it: the first one comes, goes, and comes again once the rest is settled.
            pad(0, true); pad(0, false)
            send(packet(8, 1).put(1).apply { flip() })
            fun tell(path: String, o: JSONObject) = say(message, JSONObject().put("type", "Message").put("content", o.toString()).put("id", UUID.randomUUID().toString()).put("target", path).put("cv", ""))
            tell("/streaming/systemUi/configuration", JSONObject().put("version", JSONArray(listOf(0, 2, 0))).put("systemUis", JSONArray()))
            tell("/streaming/properties/clientappinstallidchanged", JSONObject().put("clientAppInstallId", "c97d7ee0-73b2-4239-bf1d-9d805a338429"))
            tell("/streaming/characteristics/orientationchanged", JSONObject().put("orientation", 0))
            tell("/streaming/characteristics/touchinputenabledchanged", JSONObject().put("touchInputEnabled", false))
            tell("/streaming/characteristics/clientdevicecapabilities", JSONObject())
            tell("/streaming/characteristics/dimensionschanged", JSONObject().put("horizontal", 1920).put("vertical", 1080).put("preferredWidth", 1920).put("preferredHeight", 1080)
                .put("safeAreaLeft", 0).put("safeAreaTop", 0).put("safeAreaRight", 1920).put("safeAreaBottom", 1080).put("supportsCustomResolution", true))
            here[0] = true
            for (n in here.indices) if (here[n]) pad(n, true)
            say(control, JSONObject().put("message", "videoKeyframeRequested").put("ifrRequested", true))
            ready = true
            thread.scheduleWithFixedDelay({ runCatching { report() } }, 16, 16, TimeUnit.MILLISECONDS)
        }

        fun announce(n: Int) { if (n > 0) runCatching { thread.execute { if (ready) pad(n, true) } } }
        fun guide() { runCatching { thread.execute { guideUntil = System.nanoTime() + 200_000_000 } } }
        /** Told at once, but not more often than every 4 ms: a stick sends more than anyone needs. */
        fun changed() { if (ready && System.nanoTime() - sentAt > 4_000_000) runCatching { thread.execute { runCatching { report() } } } }

        private fun packet(type: Int, more: Int) = head(type, number++, System.nanoTime() / 1e6, more)

        private fun report() {
            val t = System.nanoTime()
            val now = here.indices.filter { here[it] }.map { n -> n to pads[n].let { if (n == 0 && t < guideUntil) it.copy(buttons = it.buttons or 2) else it } }
            if (now.none { (n, p) -> p.news(sent[n]) } && t - sentAt < 33_000_000) return
            for ((n, p) in now) sent[n] = p
            sentAt = t
            send(put(packet(2, 1 + 23 * now.size), now))
        }

        fun close() { ready = false; thread.shutdownNow(); thread.awaitTermination(1, TimeUnit.SECONDS); for (c in listOf(chat, control, input, message)) runCatching { c.unregisterObserver(); c.close(); c.dispose() } }
    }

    internal data class Pad(val buttons: Int = 0, val lx: Float = 0f, val ly: Float = 0f, val rx: Float = 0f, val ry: Float = 0f, val l2: Float = 0f, val r2: Float = 0f) {
        /** Small changes of a stick wait for the next regular report. */
        fun news(o: Pad?): Boolean {
            if (o == null || buttons != o.buttons || abs(l2 - o.l2) > 0.01f || abs(r2 - o.r2) > 0.01f) return true
            fun moved(a: Float, b: Float) = abs(a - b) > 0.08f || abs(a) > 0.15f
            return moved(lx, o.lx) || moved(ly, o.ly) || moved(rx, o.rx) || moved(ry, o.ry)
        }
    }

    companion object {
        /** A, B, X, Y, L1, R1, Select, Start, L3, R3 by the console's bits. */
        private val BITS = intArrayOf(16, 32, 64, 128, 4096, 8192, 8, 4, 16384, 32768)

        internal fun buttons(ours: Int, directions: Int): Int {
            var b = 0
            for (i in BITS.indices) if (ours and (1 shl i) != 0) b = b or BITS[i]
            // Up, right, down, left.
            intArrayOf(256, 2048, 512, 1024).forEachIndexed { i, d -> if (directions and (1 shl i) != 0) b = b or d }
            return b
        }

        internal fun head(type: Int, number: Int, ms: Double, more: Int): ByteBuffer = ByteBuffer.allocateDirect(14 + more).order(ByteOrder.LITTLE_ENDIAN).putShort(type.toShort()).putInt(number).putDouble(ms)

        internal fun put(b: ByteBuffer, pads: List<Pair<Int, Pad>>): ByteBuffer {
            fun stick(v: Float) = b.putShort((v * 32767).toInt().coerceIn(-32767, 32767).toShort())
            fun trigger(v: Float) = b.putShort((v.coerceIn(0f, 1f) * 65535).toInt().toShort())
            b.put(pads.size.toByte())
            for ((n, p) in pads) {
                b.put(n.toByte()).putShort(p.buttons.toShort())
                // There a stick goes up.
                stick(p.lx); stick(-p.ly); stick(p.rx); stick(-p.ry)
                trigger(p.l2); trigger(p.r2)
                b.putInt(1).putInt(0x01000000)
            }
            b.flip()
            return b
        }

        /** Which controller, its two motors from 0 to 65535, and for how long. */
        internal fun rumble(from: ByteBuffer): IntArray? {
            val b = from.slice().order(ByteOrder.LITTLE_ENDIAN)
            if (b.remaining() < 10 || b.get(0).toInt() and 0xff != 128) return null
            fun motor(at: Int) = minOf(b.get(at).toInt() and 0xff, 100) * 65535 / 100
            return intArrayOf(b.get(3).toInt() and 0xff, motor(4), motor(5), b.getShort(8).toInt() and 0xffff).takeIf { it[0] < Pads.PLACES }
        }

        /** Stereo, and first of the ways to send the picture the one the consoles are best at. */
        internal fun offer(sdp: String): String {
            val s = sdp.replace("useinbandfec=1", "useinbandfec=1; stereo=1")
            val best = Regex("a=fmtp:(\\d+).*profile-level-id=4d[0-9a-f]{4}").findAll(s).map { it.groupValues[1] }.toList()
            return s.split("\r\n").joinToString("\r\n") { l -> if (!l.startsWith("m=video") || best.isEmpty()) l else l.trim().split(" ").let { w -> (w.take(3) + best.filter { it in w } + w.drop(3).filter { it !in best }).joinToString(" ") } }
        }
    }
}
