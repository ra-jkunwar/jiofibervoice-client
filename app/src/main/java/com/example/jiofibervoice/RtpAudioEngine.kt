package com.example.jiofibervoice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Diagnostics snapshot for live RTP telemetry.
 */
data class RtpDiagnostics(
    val txPackets: Long = 0L,
    val rxPackets: Long = 0L,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val packetLoss: Long = 0L,
    val sequenceGaps: Long = 0L,
    val jitterMs: Double = 0.0,
    val decoderErrors: Long = 0L,
    val encoderErrors: Long = 0L,
    val currentRemoteRtpEndpoint: String = "none",
    val currentLocalRtpEndpoint: String = "none",
    val currentCodec: String = "None",
    val currentAmrMode: String = "None",
    val isOctetAligned: Boolean = false,
    val sampleRate: Int = 0
)

/**
 * HD-grade RTP (RFC 3550) Voice Engine for bidirectional VoIP audio streaming.
 * - Real-time THREAD_PRIORITY_URGENT_AUDIO on capture, receive, and playback threads
 * - Low-latency AudioTrack.Builder (USAGE_VOICE_COMMUNICATION) + hardware AEC/NS/AGC
 * - Accumulates partial AudioRecord reads so outgoing voice never drops samples
 * - Adaptive, non-stalling jitter buffer with SSRC-change reset (seamless 183 -> 200 OK)
 * - Soft-decay Packet Loss Concealment (PLC) eliminates clicks, pops & choppy silence loops
 * - Filters DTMF / Comfort Noise payloads out of the speech pipeline
 */
class RtpAudioEngine(private val context: Context) {
    companion object {
        private const val TAG = "RtpAudioEngine"
        const val PAYLOAD_PCMU = 0
        const val PAYLOAD_PCMA = 8
        const val PAYLOAD_CN = 13
        const val PAYLOAD_AMR = 118
        const val PAYLOAD_AMR_WB = 120
        const val PAYLOAD_AMR_OA = 123
        const val PAYLOAD_AMR_BE = 124
        const val PAYLOAD_AMR_WB_OA = 125
        const val PAYLOAD_AMR_WB_BE = 126
        const val PAYLOAD_DTMF_WB = 122
        const val PAYLOAD_DTMF_NB = 121
        const val PAYLOAD_DTMF = 101
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var socket: DatagramSocket? = null
    private var recordThread: Thread? = null
    private var recvThread: Thread? = null
    private var playThread: Thread? = null
    private val isRunning = AtomicBoolean(false)

    @Volatile var isMuted: Boolean = false
    @Volatile var isHeld: Boolean = false
    var manageAudioMode: Boolean = true
    var isSpeakerOn: Boolean = false
        set(value) {
            field = value
            try {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = value
            } catch (e: Exception) {
                Log.e(TAG, "Error toggling speakerphone: ${e.message}")
            }
        }

    private var remoteAddress: InetAddress? = null
    private var remoteHostStr: String = ""
    private var remotePort: Int = 0
    private var boundLocalPort: Int = 0
    private var payloadType: Int = PAYLOAD_AMR_WB_BE
    private var isOctetAlignedMode: Boolean = false
    private var sampleRate: Int = 16000
    private var samplesPerFrame: Int = 320
    private var amrCodec: AmrCodec? = null

    private val rtpLock = Any()
    private var ssrc: Int = SecureRandom().nextInt()
    private var seqNum: Int = SecureRandom().nextInt() and 0xFFFF
    private var timestamp: Int = SecureRandom().nextInt()
    private var sessionStartNs: Long = System.nanoTime()

    // Telemetry & Diagnostics
    private val txPackets = AtomicLong(0)
    private val rxPackets = AtomicLong(0)
    private val txBytes = AtomicLong(0)
    private val rxBytes = AtomicLong(0)
    private val packetLoss = AtomicLong(0)
    private val sequenceGaps = AtomicLong(0)
    private var lastRxSeq: Int = -1
    private var lastRxSsrc: Int = 0
    private var hasRxSsrc: Boolean = false
    private var lastTransit: Long = 0L
    private var jitterEst: Double = 0.0

    // Adaptive jitter buffer: initial cushion of 3 frames (60ms), adapts smoothly up to 6 frames
    private val jitterBuffer = AdaptiveJitterBuffer(initialDepth = 3, maxDepth = 10)

    @Synchronized
    fun allocateLocalPort(): Int {
        if (socket == null || socket!!.isClosed) {
            try {
                socket = createTunedSocket(0)
                boundLocalPort = socket?.localPort ?: 52000
            } catch (e: Exception) {
                Log.e(TAG, "Failed to allocate dynamic RTP socket: ${e.message}")
                boundLocalPort = 52000
            }
        }
        return boundLocalPort
    }

    private fun createTunedSocket(localPort: Int): DatagramSocket {
        return DatagramSocket(if (localPort > 0) localPort else 0).apply {
            soTimeout = 100
            trafficClass = 0xB8 // DSCP EF (Expedited Forwarding) for VoIP priority over Wi-Fi WMM
            try { receiveBufferSize = 131072 } catch (_: Exception) {}
            try { sendBufferSize = 65536 } catch (_: Exception) {}
        }
    }

    @Synchronized
    fun start(
        localPort: Int,
        remoteHost: String,
        remotePort: Int,
        codecPayload: Int = PAYLOAD_AMR_WB_BE,
        isOctetAligned: Boolean = (codecPayload == PAYLOAD_AMR_WB_OA || codecPayload == PAYLOAD_AMR_OA)
    ) {
        if (isRunning.get()) {
            if (remoteHost == remoteHostStr && remotePort == this.remotePort &&
                codecPayload == this.payloadType && isOctetAligned == this.isOctetAlignedMode &&
                (localPort == 0 || localPort == boundLocalPort)
            ) {
                return
            }
            stop()
        }

        resetMetrics()
        sessionStartNs = System.nanoTime()
        jitterBuffer.clear()
        this.remoteHostStr = remoteHost
        this.remoteAddress = InetAddress.getByName(remoteHost)
        this.remotePort = remotePort
        this.payloadType = codecPayload
        this.isOctetAlignedMode = isOctetAligned

        val isWideband = codecPayload in listOf(PAYLOAD_AMR_WB, PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB_BE)
        val isNarrowband = codecPayload in listOf(PAYLOAD_AMR, PAYLOAD_AMR_OA, PAYLOAD_AMR_BE)

        if (isWideband) {
            sampleRate = 16000
            samplesPerFrame = 320
            amrCodec = AmrCodec(isWideband = true, isOctetAligned = isOctetAligned).apply { init() }
        } else if (isNarrowband) {
            sampleRate = 8000
            samplesPerFrame = 160
            amrCodec = AmrCodec(isWideband = false, isOctetAligned = isOctetAligned).apply { init() }
        } else {
            sampleRate = 8000
            samplesPerFrame = 160
            amrCodec = null
        }

        synchronized(rtpLock) {
            this.ssrc = SecureRandom().nextInt()
            this.seqNum = SecureRandom().nextInt() and 0xFFFF
            this.timestamp = SecureRandom().nextInt()
        }

        if (socket == null || socket!!.isClosed) {
            try {
                socket = createTunedSocket(localPort)
                boundLocalPort = socket?.localPort ?: localPort
            } catch (e: Exception) {
                Log.e(TAG, "Failed binding RTP socket to port $localPort, falling back to dynamic: ${e.message}")
                socket = createTunedSocket(0)
                boundLocalPort = socket?.localPort ?: 0
            }
        }

        if (manageAudioMode) {
            try {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = isSpeakerOn
            } catch (e: Exception) {
                Log.w(TAG, "Failed setting audio mode: ${e.message}")
            }
        }

        isRunning.set(true)
        punchNatHole()
        startPlayback()
        startRecording()
        Log.i(TAG, "HD RTP Engine started: local=$boundLocalPort -> remote=$remoteHost:$remotePort (payload=$payloadType, octetAlign=$isOctetAligned, rate=$sampleRate)")
    }

    private fun punchNatHole() {
        val targetAddr = remoteAddress ?: return
        val targetP = remotePort
        if (targetP <= 0) return
        val sock = socket ?: return
        val pt = payloadType

        Thread({
            try {
                // Send harmless RFC 3550 empty RTP packet with current SSRC without duplicating speech seqNums
                val dummy = ByteArray(12)
                dummy[0] = 0x80.toByte()
                dummy[1] = (pt and 0x7F).toByte()
                synchronized(rtpLock) {
                    val s = (seqNum - 1) and 0xFFFF
                    dummy[2] = ((s shr 8) and 0xFF).toByte()
                    dummy[3] = (s and 0xFF).toByte()
                    dummy[8] = ((ssrc shr 24) and 0xFF).toByte()
                    dummy[9] = ((ssrc shr 16) and 0xFF).toByte()
                    dummy[10] = ((ssrc shr 8) and 0xFF).toByte()
                    dummy[11] = (ssrc and 0xFF).toByte()
                }
                val packet = DatagramPacket(dummy, dummy.size, targetAddr, targetP)
                for (i in 0 until 2) {
                    if (!sock.isClosed) sock.send(packet)
                    Thread.sleep(15)
                }
            } catch (e: Exception) {
                Log.w(TAG, "NAT hole punch skipped: ${e.message}")
            }
        }, "RtpNatPunchThread").start()
    }

    @Synchronized
    fun updateRemoteEndpoint(
        localPort: Int,
        remoteHost: String,
        remotePort: Int,
        codecPayload: Int,
        isOctetAligned: Boolean
    ) {
        if (!isRunning.get()) {
            start(localPort, remoteHost, remotePort, codecPayload, isOctetAligned)
            return
        }

        val endpointChanged = (remoteHost != remoteHostStr || remotePort != this.remotePort)
        val codecChanged = (codecPayload != this.payloadType || isOctetAligned != this.isOctetAlignedMode)
        if (!endpointChanged && !codecChanged) return

        val oldRate = sampleRate
        val isWideband = codecPayload in listOf(PAYLOAD_AMR_WB, PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB_BE)
        val newRate = if (isWideband) 16000 else 8000

        if (endpointChanged) {
            this.remoteHostStr = remoteHost
            this.remoteAddress = InetAddress.getByName(remoteHost)
            this.remotePort = remotePort
            // Reset jitter buffer cleanly on 183 early-media -> 200 OK media server handoff
            jitterBuffer.clear()
            hasRxSsrc = false
            lastRxSeq = -1
            punchNatHole()
            Log.i(TAG, "RTP remote endpoint updated to $remoteHost:$remotePort (jitter buffer reset)")
        }

        if (codecChanged) {
            this.payloadType = codecPayload
            this.isOctetAlignedMode = isOctetAligned
            if (newRate != oldRate) {
                Log.i(TAG, "Sample rate changed ($oldRate -> $newRate), restarting audio pipelines")
                start(localPort, remoteHost, remotePort, codecPayload, isOctetAligned)
                return
            } else {
                amrCodec?.isOctetAligned = isOctetAligned
                Log.i(TAG, "RTP payload updated: payload=$codecPayload, octetAligned=$isOctetAligned")
            }
        }
    }

    val localPort: Int
        get() = socket?.localPort ?: boundLocalPort

    private fun resetMetrics() {
        txPackets.set(0)
        rxPackets.set(0)
        txBytes.set(0)
        rxBytes.set(0)
        packetLoss.set(0)
        sequenceGaps.set(0)
        lastRxSeq = -1
        lastRxSsrc = 0
        hasRxSsrc = false
        lastTransit = 0L
        jitterEst = 0.0
    }

    fun getDiagnostics(): RtpDiagnostics {
        val codecName = when (payloadType) {
            PAYLOAD_AMR_WB_BE -> "AMR-WB HD (BE)"
            PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB -> "AMR-WB HD (OA)"
            PAYLOAD_AMR_BE -> "AMR (BE)"
            PAYLOAD_AMR_OA, PAYLOAD_AMR -> "AMR (OA)"
            PAYLOAD_PCMA -> "PCMA (G.711a)"
            PAYLOAD_PCMU -> "PCMU (G.711u)"
            else -> "Payload $payloadType"
        }
        val rate = sampleRate
        val localEp = if (boundLocalPort > 0) "127.0.0.1:$boundLocalPort" else "unbound"
        val remoteEp = if (remotePort > 0) "$remoteHostStr:$remotePort" else "none"
        val amrMode = amrCodec?.lastDecodedMode ?: if (payloadType in listOf(PAYLOAD_PCMA, PAYLOAD_PCMU)) "64 kbps" else "Active"
        val decErr = amrCodec?.decoderErrorCount ?: 0L
        val encErr = amrCodec?.encoderErrorCount ?: 0L
        val jitterMsValue = if (rate > 0) jitterEst / (rate / 1000.0) else 0.0

        return RtpDiagnostics(
            txPackets = txPackets.get(),
            rxPackets = rxPackets.get(),
            txBytes = txBytes.get(),
            rxBytes = rxBytes.get(),
            packetLoss = packetLoss.get(),
            sequenceGaps = sequenceGaps.get(),
            jitterMs = jitterMsValue.coerceIn(0.0, 999.0),
            decoderErrors = decErr,
            encoderErrors = encErr,
            currentRemoteRtpEndpoint = remoteEp,
            currentLocalRtpEndpoint = localEp,
            currentCodec = codecName,
            currentAmrMode = amrMode,
            isOctetAligned = isOctetAlignedMode,
            sampleRate = rate
        )
    }

    private fun startRecording() {
        val sRate = sampleRate
        val fSize = samplesPerFrame
        val codec = amrCodec
        val pt = payloadType

        recordThread = Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}

            val minBuf = AudioRecord.getMinBufferSize(
                sRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            // Generous 8-frame internal capture ring prevents overrun drops on CPU spikes
            val bufferSize = maxOf(minBuf * 2, fSize * 8 * 2)

            var recorder: AudioRecord? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord VOICE_COMMUNICATION failed, falling back to MIC: ${e.message}")
                try {
                    recorder = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                } catch (e2: Exception) {
                    Log.e(TAG, "Failed to initialize AudioRecord: ${e2.message}")
                    return@Thread
                }
            }

            // Enable hardware AEC, NS, and AGC for clean, studio-like outgoing voice
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                if (AutomaticGainControl.isAvailable()) {
                    agc = AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio effect setup skipped: ${e.message}")
            }

            try {
                recorder.startRecording()
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord startRecording failed: ${e.message}")
                aec?.release(); ns?.release(); agc?.release()
                recorder.release()
                return@Thread
            }

            val pcmBuffer = ShortArray(fSize)
            val rtpHeader = ByteArray(12)

            while (isRunning.get()) {
                // Accumulate exact 20ms frame so partial AudioRecord reads NEVER discard voice samples
                var filled = 0
                while (filled < fSize && isRunning.get()) {
                    val read = recorder.read(pcmBuffer, filled, fSize - filled)
                    if (read > 0) {
                        filled += read
                    } else if (read < 0) {
                        break
                    }
                }
                if (!isRunning.get() || filled < fSize) continue

                if (isMuted || isHeld) {
                    pcmBuffer.fill(0)
                }

                val packetBytes: ByteArray? = if (codec != null) {
                    val amrPayload = codec.encodeFrame(pcmBuffer, 0, fSize)
                    if (amrPayload != null && amrPayload.isNotEmpty()) {
                        val out = ByteArray(12 + amrPayload.size)
                        fillRtpHeader(rtpHeader, pt, fSize)
                        System.arraycopy(rtpHeader, 0, out, 0, 12)
                        System.arraycopy(amrPayload, 0, out, 12, amrPayload.size)
                        out
                    } else {
                        null
                    }
                } else {
                    val g711Data = ByteArray(fSize)
                    if (isMuted || isHeld) {
                        val silence = if (pt == PAYLOAD_PCMA) G711Codec.linearToAlaw(0) else G711Codec.linearToUlaw(0)
                        g711Data.fill(silence)
                    } else if (pt == PAYLOAD_PCMA) {
                        for (i in 0 until fSize) g711Data[i] = G711Codec.linearToAlaw(pcmBuffer[i])
                    } else {
                        for (i in 0 until fSize) g711Data[i] = G711Codec.linearToUlaw(pcmBuffer[i])
                    }
                    val out = ByteArray(12 + fSize)
                    fillRtpHeader(rtpHeader, pt, fSize)
                    System.arraycopy(rtpHeader, 0, out, 0, 12)
                    System.arraycopy(g711Data, 0, out, 12, fSize)
                    out
                }

                if (packetBytes != null) {
                    try {
                        val targetAddr = remoteAddress
                        val targetP = remotePort
                        val sock = socket
                        if (targetAddr != null && targetP > 0 && sock != null && !sock.isClosed) {
                            val packet = DatagramPacket(packetBytes, packetBytes.size, targetAddr, targetP)
                            sock.send(packet)
                            txPackets.incrementAndGet()
                            txBytes.addAndGet(packetBytes.size.toLong())
                        }
                    } catch (_: Exception) {
                        if (!isRunning.get()) break
                    }
                }
            }

            try {
                recorder.stop()
                recorder.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing AudioRecord: ${e.message}")
            }
            try { aec?.release() } catch (_: Exception) {}
            try { ns?.release() } catch (_: Exception) {}
            try { agc?.release() } catch (_: Exception) {}
        }, "RtpRecordThread").apply { start() }
    }

    private fun fillRtpHeader(rtpHeader: ByteArray, pt: Int, fSize: Int) {
        synchronized(rtpLock) {
            rtpHeader[0] = 0x80.toByte()
            rtpHeader[1] = (pt and 0x7F).toByte()
            rtpHeader[2] = ((seqNum shr 8) and 0xFF).toByte()
            rtpHeader[3] = (seqNum and 0xFF).toByte()
            seqNum = (seqNum + 1) and 0xFFFF

            rtpHeader[4] = ((timestamp shr 24) and 0xFF).toByte()
            rtpHeader[5] = ((timestamp shr 16) and 0xFF).toByte()
            rtpHeader[6] = ((timestamp shr 8) and 0xFF).toByte()
            rtpHeader[7] = (timestamp and 0xFF).toByte()
            timestamp += fSize

            rtpHeader[8] = ((ssrc shr 24) and 0xFF).toByte()
            rtpHeader[9] = ((ssrc shr 16) and 0xFF).toByte()
            rtpHeader[10] = ((ssrc shr 8) and 0xFF).toByte()
            rtpHeader[11] = (ssrc and 0xFF).toByte()
        }
    }

    private fun createVoiceAudioTrack(sRate: Int, fSize: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        // Smooth 6-frame output buffer prevents AudioFlinger hardware underruns without adding noticeable lag
        val bufferSize = maxOf(minBuf * 2, fSize * 6 * 2)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val builder = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        return builder.build()
    }

    private fun startPlayback() {
        val sRate = sampleRate
        val fSize = samplesPerFrame
        val codec = amrCodec

        // 1. Receiver Thread: Urgent priority, filters non-speech payloads, resets on SSRC switch
        recvThread = Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}
            val recvBuffer = ByteArray(1500)
            while (isRunning.get()) {
                val sock = socket ?: break
                if (sock.isClosed) break

                val packet = DatagramPacket(recvBuffer, recvBuffer.size)
                try {
                    sock.receive(packet)
                } catch (_: Exception) {
                    continue
                }

                val len = packet.length
                if (len < 12) continue

                val v = (recvBuffer[0].toInt() and 0xC0) ushr 6
                if (v != 2) continue

                val pt = recvBuffer[1].toInt() and 0x7F
                // Skip non-speech packets (DTMF telephone-event & Comfort Noise) so they never glitch speech
                if (pt == PAYLOAD_DTMF || pt == PAYLOAD_DTMF_NB || pt == PAYLOAD_DTMF_WB || pt == PAYLOAD_CN) {
                    continue
                }

                rxPackets.incrementAndGet()
                rxBytes.addAndGet(len.toLong())

                val pktSsrc = ((recvBuffer[8].toInt() and 0xFF) shl 24) or
                    ((recvBuffer[9].toInt() and 0xFF) shl 16) or
                    ((recvBuffer[10].toInt() and 0xFF) shl 8) or
                    (recvBuffer[11].toInt() and 0xFF)

                // Handle seamless SSRC handoff (e.g. Jio IMS switching ringback server -> live peer)
                if (hasRxSsrc && pktSsrc != lastRxSsrc) {
                    Log.i(TAG, "Remote SSRC changed — resetting jitter buffer cleanly")
                    jitterBuffer.clear()
                    lastRxSeq = -1
                    lastTransit = 0L
                }
                lastRxSsrc = pktSsrc
                hasRxSsrc = true

                val seq = ((recvBuffer[2].toInt() and 0xFF) shl 8) or (recvBuffer[3].toInt() and 0xFF)
                if (lastRxSeq != -1) {
                    val delta = (seq - lastRxSeq) and 0xFFFF
                    if (delta in 2..500) {
                        sequenceGaps.incrementAndGet()
                        packetLoss.addAndGet((delta - 1).toLong())
                    } else if (delta > 3000 && delta < 62536) {
                        // Large sequence jump — reset jitter window instead of dropping good packets forever
                        jitterBuffer.clear()
                    }
                }
                lastRxSeq = seq

                val rtpTs = ((recvBuffer[4].toLong() and 0xFF) shl 24) or
                    ((recvBuffer[5].toLong() and 0xFF) shl 16) or
                    ((recvBuffer[6].toLong() and 0xFF) shl 8) or
                    (recvBuffer[7].toLong() and 0xFF)
                val arrivalMs = (System.nanoTime() - sessionStartNs) / 1_000_000L
                val arrivalRtp = arrivalMs * (sRate / 1000)
                val transit = arrivalRtp - rtpTs
                if (lastTransit != 0L) {
                    val d = kotlin.math.abs(transit - lastTransit)
                    jitterEst += (d - jitterEst) / 16.0
                }
                lastTransit = transit

                val cc = recvBuffer[0].toInt() and 0x0F
                var offset = 12 + (cc * 4)
                val x = (recvBuffer[0].toInt() and 0x10) != 0
                if (x && len >= offset + 4) {
                    val extLen = ((recvBuffer[offset + 2].toInt() and 0xFF) shl 8) or
                        (recvBuffer[offset + 3].toInt() and 0xFF)
                    offset += 4 + (extLen * 4)
                }

                val payloadLen = len - offset
                if (payloadLen <= 0 || isHeld) continue

                jitterBuffer.put(seq, recvBuffer, offset, payloadLen, pt)
            }
        }, "RtpRecvThread").apply { start() }

        // 2. Playback Thread: Strict monotonic 20ms pacing + smooth PLC fade (no silence clicks!)
        playThread = Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}

            val track: AudioTrack = try {
                createVoiceAudioTrack(sRate, fSize).apply { play() }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize HD AudioTrack: ${e.message}")
                return@Thread
            }

            val pcmOut = ShortArray(fSize)
            val lastGoodFrame = ShortArray(fSize)
            var consecutiveMisses = 0
            val framePeriodNs = 20_000_000L
            var nextFrameTimeNs = System.nanoTime()

            while (isRunning.get()) {
                // First drain any extra frame produced by a multi-frame RFC 4867 packet
                var writtenCount = 0
                if (codec != null) {
                    writtenCount = codec.pollPendingDecodedFrame(pcmOut, 0)
                }

                if (writtenCount == 0) {
                    val entry = jitterBuffer.get()
                    if (entry != null && !isHeld) {
                        val pt = entry.pt
                        val payload = entry.payload

                        if (codec != null && pt in listOf(
                                PAYLOAD_AMR_WB, PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB_BE,
                                PAYLOAD_AMR, PAYLOAD_AMR_OA, PAYLOAD_AMR_BE
                            )
                        ) {
                            writtenCount = codec.decodeFrame(payload, 0, payload.size, pcmOut, 0)
                        } else if (pt == PAYLOAD_PCMA) {
                            val samples = minOf(payload.size, fSize)
                            for (i in 0 until samples) pcmOut[i] = G711Codec.alawToLinear(payload[i])
                            writtenCount = samples
                        } else if (pt == PAYLOAD_PCMU) {
                            val samples = minOf(payload.size, fSize)
                            for (i in 0 until samples) pcmOut[i] = G711Codec.ulawToLinear(payload[i])
                            writtenCount = samples
                        }
                    }
                }

                if (writtenCount > 0) {
                    consecutiveMisses = 0
                    val saveCount = minOf(writtenCount, fSize)
                    System.arraycopy(pcmOut, 0, lastGoodFrame, 0, saveCount)
                    if (saveCount < fSize) lastGoodFrame.fill(0, saveCount, fSize)
                    track.write(pcmOut, 0, writtenCount)
                } else {
                    // Smooth Packet-Loss Concealment: gently decay last frame instead of hard zero clicks!
                    consecutiveMisses++
                    val decay = when (consecutiveMisses) {
                        1 -> 0.70f
                        2 -> 0.45f
                        3 -> 0.22f
                        else -> 0f
                    }
                    if (decay > 0f && !isHeld) {
                        for (i in 0 until fSize) {
                            pcmOut[i] = (lastGoodFrame[i] * decay).toInt().toShort()
                        }
                    } else {
                        pcmOut.fill(0)
                    }
                    track.write(pcmOut, 0, fSize)
                }

                // Precise monotonic 20ms pacing prevents burst-dumping and AudioTrack starvation
                nextFrameTimeNs += framePeriodNs
                val sleepNs = nextFrameTimeNs - System.nanoTime()
                if (sleepNs > 1_000_000L) {
                    try {
                        Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
                    } catch (_: InterruptedException) {
                        break
                    }
                } else if (sleepNs < -framePeriodNs * 4) {
                    // Resync clock if thread was stalled briefly
                    nextFrameTimeNs = System.nanoTime()
                }
            }

            try {
                track.stop()
                track.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing AudioTrack: ${e.message}")
            }
        }, "RtpPlayThread").apply { start() }
    }

    fun sendDtmf(digit: Char) {
        val eventCode = when (digit) {
            in '0'..'9' -> digit - '0'
            '*' -> 10
            '#' -> 11
            'A', 'a' -> 12
            'B', 'b' -> 13
            'C', 'c' -> 14
            'D', 'd' -> 15
            else -> return
        }

        val dtmfPt = when (payloadType) {
            PAYLOAD_AMR_WB, PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB_BE -> PAYLOAD_DTMF_WB
            PAYLOAD_AMR, PAYLOAD_AMR_OA, PAYLOAD_AMR_BE -> PAYLOAD_DTMF_NB
            else -> PAYLOAD_DTMF
        }

        Thread {
            try {
                val targetAddr = remoteAddress ?: return@Thread
                val targetP = remotePort
                val sock = socket ?: return@Thread
                if (sock.isClosed) return@Thread

                val dtmfPacket = ByteArray(16)
                val duration = 160
                val fixedTs: Int
                val currentSsrc: Int
                synchronized(rtpLock) {
                    fixedTs = timestamp
                    currentSsrc = ssrc
                }

                for (step in 1..3) {
                    val isEnd = step == 3
                    val seq: Int
                    synchronized(rtpLock) {
                        seq = seqNum
                        seqNum = (seqNum + 1) and 0xFFFF
                    }
                    dtmfPacket[0] = 0x80.toByte()
                    dtmfPacket[1] = if (step == 1) (0x80 or (dtmfPt and 0x7F)).toByte() else (dtmfPt and 0x7F).toByte()
                    dtmfPacket[2] = ((seq shr 8) and 0xFF).toByte()
                    dtmfPacket[3] = (seq and 0xFF).toByte()
                    dtmfPacket[4] = ((fixedTs shr 24) and 0xFF).toByte()
                    dtmfPacket[5] = ((fixedTs shr 16) and 0xFF).toByte()
                    dtmfPacket[6] = ((fixedTs shr 8) and 0xFF).toByte()
                    dtmfPacket[7] = (fixedTs and 0xFF).toByte()
                    dtmfPacket[8] = ((currentSsrc shr 24) and 0xFF).toByte()
                    dtmfPacket[9] = ((currentSsrc shr 16) and 0xFF).toByte()
                    dtmfPacket[10] = ((currentSsrc shr 8) and 0xFF).toByte()
                    dtmfPacket[11] = (currentSsrc and 0xFF).toByte()
                    dtmfPacket[12] = eventCode.toByte()
                    dtmfPacket[13] = if (isEnd) 0x80.toByte() else 0x00
                    val currentDur = duration * step
                    dtmfPacket[14] = ((currentDur shr 8) and 0xFF).toByte()
                    dtmfPacket[15] = (currentDur and 0xFF).toByte()

                    sock.send(DatagramPacket(dtmfPacket, dtmfPacket.size, targetAddr, targetP))
                    txPackets.incrementAndGet()
                    txBytes.addAndGet(dtmfPacket.size.toLong())
                    Thread.sleep(20)
                }
                synchronized(rtpLock) { timestamp += duration * 3 }
            } catch (e: Exception) {
                Log.w(TAG, "Failed sending DTMF event: ${e.message}")
            }
        }.start()
    }

    @Synchronized
    fun stop() {
        if (!isRunning.getAndSet(false)) return
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        try { recordThread?.interrupt() } catch (_: Exception) {}
        recordThread = null
        try { recvThread?.interrupt() } catch (_: Exception) {}
        recvThread = null
        try { playThread?.interrupt() } catch (_: Exception) {}
        playThread = null
        jitterBuffer.clear()
        amrCodec?.release()
        amrCodec = null
        if (manageAudioMode) {
            try {
                audioManager.mode = AudioManager.MODE_NORMAL
            } catch (e: Exception) {
                Log.w(TAG, "Failed resetting audio mode: ${e.message}")
            }
        }
        Log.i(TAG, "HD RTP Audio Engine stopped")
    }
}

private data class RtpPacketEntry(
    val seq: Int,
    val payload: ByteArray,
    val pt: Int
)

/**
 * Non-stalling adaptive jitter buffer for smooth Wi-Fi VoIP playback.
 * Pre-buffers only on initial start (not after every single dropped packet!), preventing
 * repeated 60ms silence stutter loops.
 */
private class AdaptiveJitterBuffer(
    private val initialDepth: Int = 3,
    private val maxDepth: Int = 10
) {
    private val queue = PriorityQueue<RtpPacketEntry> { a, b ->
        val diff = (a.seq - b.seq) and 0xFFFF
        when {
            diff == 0 -> 0
            diff < 32768 -> 1  // a is newer/greater than b -> pop b first (chronological order!)
            else -> -1         // a is older/smaller than b -> pop a first
        }
    }
    private var lastPoppedSeq = -1
    private var initialBuffering = true
    private var emptyTicks = 0

    @Synchronized
    fun put(seq: Int, data: ByteArray, offset: Int, length: Int, pt: Int) {
        if (lastPoppedSeq != -1) {
            val age = (lastPoppedSeq - seq) and 0xFFFF
            if (age in 1..1500) {
                // Genuinely too late — drop
                return
            }
        }
        // Prevent duplicate seq insertion
        if (queue.any { it.seq == seq }) return

        val copy = ByteArray(length)
        System.arraycopy(data, offset, copy, 0, length)
        queue.add(RtpPacketEntry(seq, copy, pt))

        // Trim only if queue grows noticeably past target ceiling (keeps latency crisp)
        while (queue.size > maxDepth) {
            val dropped = queue.poll()
            if (dropped != null) lastPoppedSeq = dropped.seq
        }

        if (initialBuffering && queue.size >= initialDepth) {
            initialBuffering = false
            emptyTicks = 0
        }
    }

    @Synchronized
    fun get(): RtpPacketEntry? {
        if (initialBuffering) return null
        val entry = queue.poll()
        if (entry != null) {
            lastPoppedSeq = entry.seq
            emptyTicks = 0
            return entry
        }
        // Do NOT slam back into 60ms re-buffering on a single late packet!
        // Only re-prime cushion if the remote goes quiet for >= 12 frames (240ms).
        emptyTicks++
        if (emptyTicks >= 12) {
            initialBuffering = true
            emptyTicks = 0
        }
        return null
    }

    @Synchronized
    fun clear() {
        queue.clear()
        lastPoppedSeq = -1
        initialBuffering = true
        emptyTicks = 0
    }
}
