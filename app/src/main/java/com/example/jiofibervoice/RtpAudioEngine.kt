package com.example.jiofibervoice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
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
 * RTP (RFC 3550) Voice Engine for bidirectional VoIP audio streaming.
 * Supports AMR-WB (16 kHz), AMR-NB (8 kHz), G.711 A-law/u-law (8 kHz) and RFC 4733 DTMF.
 * Handles both RFC 4867 Bandwidth-Efficient and Octet-Aligned payload modes.
 */
class RtpAudioEngine(private val context: Context) {
    companion object {
        private const val TAG = "RtpAudioEngine"
        const val PAYLOAD_PCMU = 0
        const val PAYLOAD_PCMA = 8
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

    var isMuted: Boolean = false
    var isHeld: Boolean = false
    var manageAudioMode: Boolean = true
    var isSpeakerOn: Boolean = false
        set(value) {
            field = value
            try {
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

    private var ssrc: Int = SecureRandom().nextInt()
    private var seqNum: Short = SecureRandom().nextInt().toShort()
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
    private var lastTransit: Long = 0L
    private var jitterEst: Double = 0.0

    private val jitterBuffer = RtpJitterBuffer(targetDepth = 3)

    /**
     * Pre-allocates and binds the local RTP UDP socket before SDP is sent.
     * Guarantees the local port in the SDP offer/answer is open and listening.
     */
    @Synchronized
    fun allocateLocalPort(): Int {
        if (socket == null || socket!!.isClosed) {
            try {
                socket = DatagramSocket().apply {
                    soTimeout = 500
                    trafficClass = 0x10 or 0x08 // IPTOS_LOWDELAY | IPTOS_THROUGHPUT
                }
                boundLocalPort = socket?.localPort ?: 52000
            } catch (e: Exception) {
                Log.e(TAG, "Failed to allocate dynamic RTP socket: ${e.message}")
                boundLocalPort = 52000
            }
        }
        return boundLocalPort
    }

    /**
     * Start RTP audio streaming with the given remote endpoint and codec.
     */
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
                (localPort == 0 || localPort == boundLocalPort)) {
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

        this.ssrc = SecureRandom().nextInt()
        this.seqNum = (SecureRandom().nextInt() and 0xFFFF).toShort()
        this.timestamp = SecureRandom().nextInt()

        if (socket == null || socket!!.isClosed) {
            try {
                socket = DatagramSocket(if (localPort > 0) localPort else 0).apply {
                    soTimeout = 500
                    trafficClass = 0x10 or 0x08
                }
                boundLocalPort = socket?.localPort ?: localPort
            } catch (e: Exception) {
                Log.e(TAG, "Failed binding RTP socket to port $localPort, falling back to dynamic: ${e.message}")
                socket = DatagramSocket().apply {
                    soTimeout = 500
                    trafficClass = 0x10 or 0x08
                }
                boundLocalPort = socket?.localPort ?: 0
            }
        }

        if (manageAudioMode) {
            try {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.isSpeakerphoneOn = isSpeakerOn
            } catch (e: Exception) {
                Log.w(TAG, "Failed setting audio mode: ${e.message}")
            }
        }

        isRunning.set(true)
        punchNatHole()
        startPlayback()
        startRecording()
        Log.i(TAG, "RTP Audio Engine started: local=$boundLocalPort -> remote=$remoteHost:$remotePort (payload=$payloadType, octetAlign=$isOctetAligned, rate=$sampleRate)")
    }

    /**
     * Sends immediate symmetric RTP packets to punch stateful NAT pinholes on home routers.
     */
    private fun punchNatHole() {
        val targetAddr = remoteAddress ?: return
        val targetP = remotePort
        if (targetP <= 0) return
        val sock = socket ?: return

        Thread({
            try {
                val dummy = ByteArray(12)
                dummy[0] = 0x80.toByte()
                dummy[1] = (payloadType and 0x7F).toByte()
                dummy[2] = ((seqNum.toInt() shr 8) and 0xFF).toByte()
                dummy[3] = (seqNum.toInt() and 0xFF).toByte()
                val packet = DatagramPacket(dummy, dummy.size, targetAddr, targetP)
                for (i in 0 until 3) {
                    if (!sock.isClosed) {
                        sock.send(packet)
                    }
                    Thread.sleep(10)
                }
                Log.d(TAG, "Symmetric RTP NAT hole punched to $remoteHostStr:$targetP")
            } catch (e: Exception) {
                Log.w(TAG, "NAT hole punch skipped: ${e.message}")
            }
        }, "RtpNatPunchThread").start()
    }

    /**
     * Seamlessly updates remote endpoint and codec parameters without interrupting audio streaming if identical.
     * Reinitializes audio tracks safely if sample rate changes to avoid chipmunk/demon pitch voice.
     */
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

        if (!endpointChanged && !codecChanged) {
            return
        }

        val oldRate = sampleRate
        val isWideband = codecPayload in listOf(PAYLOAD_AMR_WB, PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB_BE)
        val isNarrowband = codecPayload in listOf(PAYLOAD_AMR, PAYLOAD_AMR_OA, PAYLOAD_AMR_BE)
        val newRate = if (isWideband) 16000 else 8000

        if (endpointChanged) {
            this.remoteHostStr = remoteHost
            this.remoteAddress = InetAddress.getByName(remoteHost)
            this.remotePort = remotePort
            punchNatHole()
            Log.i(TAG, "RTP remote endpoint updated to $remoteHost:$remotePort")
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
                Log.i(TAG, "RTP payload parameter updated: payload=$codecPayload, octetAligned=$isOctetAligned")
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
        lastTransit = 0L
        jitterEst = 0.0
    }

    fun getDiagnostics(): RtpDiagnostics {
        val codecName = when (payloadType) {
            PAYLOAD_AMR_WB_BE -> "AMR-WB (BE)"
            PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB -> "AMR-WB (OA)"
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
            jitterMs = minOf(maxOf(jitterMsValue, 0.0), 999.0),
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
            val minBuf = AudioRecord.getMinBufferSize(
                sRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = maxOf(minBuf, fSize * 4)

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

            try {
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                    android.media.audiofx.AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                        enabled = true
                    }
                }
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                    android.media.audiofx.NoiseSuppressor.create(recorder.audioSessionId)?.apply {
                        enabled = true
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio effect setup skipped: ${e.message}")
            }

            try {
                recorder.startRecording()
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord startRecording failed: ${e.message}")
                recorder.release()
                return@Thread
            }

            val pcmBuffer = ShortArray(fSize)
            val rtpHeader = ByteArray(12)

            while (isRunning.get()) {
                val readSamples = recorder.read(pcmBuffer, 0, fSize)
                if (readSamples < fSize) continue

                // Build RTP Header (12 bytes per RFC 3550)
                rtpHeader[0] = 0x80.toByte() // V=2, P=0, X=0, CC=0
                rtpHeader[1] = (pt and 0x7F).toByte()

                // Sequence number (16-bit)
                rtpHeader[2] = ((seqNum.toInt() shr 8) and 0xFF).toByte()
                rtpHeader[3] = (seqNum.toInt() and 0xFF).toByte()
                seqNum = (seqNum + 1).toShort()

                // Timestamp (32-bit)
                rtpHeader[4] = ((timestamp shr 24) and 0xFF).toByte()
                rtpHeader[5] = ((timestamp shr 16) and 0xFF).toByte()
                rtpHeader[6] = ((timestamp shr 8) and 0xFF).toByte()
                rtpHeader[7] = (timestamp and 0xFF).toByte()
                timestamp += fSize

                // SSRC (32-bit)
                rtpHeader[8] = ((ssrc shr 24) and 0xFF).toByte()
                rtpHeader[9] = ((ssrc shr 16) and 0xFF).toByte()
                rtpHeader[10] = ((ssrc shr 8) and 0xFF).toByte()
                rtpHeader[11] = (ssrc and 0xFF).toByte()

                val packetBytes: ByteArray?
                if (codec != null) {
                    if (isMuted || isHeld) {
                        pcmBuffer.fill(0)
                    }
                    val amrPayload = codec.encodeFrame(pcmBuffer, 0, fSize)
                    if (amrPayload != null) {
                        packetBytes = ByteArray(12 + amrPayload.size)
                        System.arraycopy(rtpHeader, 0, packetBytes, 0, 12)
                        System.arraycopy(amrPayload, 0, packetBytes, 12, amrPayload.size)
                    } else {
                        packetBytes = null
                    }
                } else {
                    // G.711 fallback
                    val g711Data = ByteArray(fSize)
                    if (isMuted || isHeld) {
                        val silence = if (pt == PAYLOAD_PCMA) G711Codec.linearToAlaw(0) else G711Codec.linearToUlaw(0)
                        g711Data.fill(silence)
                    } else {
                        if (pt == PAYLOAD_PCMA) {
                            for (i in 0 until fSize) {
                                g711Data[i] = G711Codec.linearToAlaw(pcmBuffer[i])
                            }
                        } else {
                            for (i in 0 until fSize) {
                                g711Data[i] = G711Codec.linearToUlaw(pcmBuffer[i])
                            }
                        }
                    }
                    packetBytes = ByteArray(12 + fSize)
                    System.arraycopy(rtpHeader, 0, packetBytes, 0, 12)
                    System.arraycopy(g711Data, 0, packetBytes, 12, fSize)
                }

                // Send UDP packet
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
                    } catch (e: Exception) {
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
        }, "RtpRecordThread").apply { start() }
    }

    private fun startPlayback() {
        val sRate = sampleRate
        val fSize = samplesPerFrame
        val codec = amrCodec

        // 1. Receiver Thread: Reads UDP packets into jitterBuffer and updates RFC 3550 telemetry
        recvThread = Thread({
            val recvBuffer = ByteArray(1500)
            while (isRunning.get()) {
                val sock = socket ?: break
                if (sock.isClosed) break

                val packet = DatagramPacket(recvBuffer, recvBuffer.size)
                try {
                    sock.receive(packet)
                } catch (e: Exception) {
                    continue
                }

                val len = packet.length
                if (len < 12) continue

                val v = (recvBuffer[0].toInt() and 0xC0) ushr 6
                if (v != 2) continue

                rxPackets.incrementAndGet()
                rxBytes.addAndGet(len.toLong())

                // RFC 3550 Sequence & Loss Telemetry
                val seq = (((recvBuffer[2].toInt() and 0xFF) shl 8) or (recvBuffer[3].toInt() and 0xFF))
                if (lastRxSeq != -1) {
                    val delta = (seq - lastRxSeq) and 0xFFFF
                    if (delta in 2..3000) {
                        sequenceGaps.incrementAndGet()
                        packetLoss.addAndGet((delta - 1).toLong())
                    }
                }
                lastRxSeq = seq

                // 64-bit Transit & Jitter Telemetry (eliminates 32-bit signed integer overflow)
                val rtpTs = ((recvBuffer[4].toLong() and 0xFF) shl 24) or
                        ((recvBuffer[5].toLong() and 0xFF) shl 16) or
                        ((recvBuffer[6].toLong() and 0xFF) shl 8) or
                        (recvBuffer[7].toLong() and 0xFF)
                val arrivalMs = (System.nanoTime() - sessionStartNs) / 1_000_000L
                val arrivalRtp = arrivalMs * (sRate / 1000)
                val transit = arrivalRtp - rtpTs
                if (lastTransit != 0L) {
                    val d = Math.abs(transit - lastTransit)
                    jitterEst += (d - jitterEst) / 16.0
                }
                lastTransit = transit

                val pt = recvBuffer[1].toInt() and 0x7F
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

        // 2. Playback Thread: Decodes buffered frames at steady 20ms pacing into AudioTrack
        playThread = Thread({
            val minBuf = AudioTrack.getMinBufferSize(
                sRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = maxOf(minBuf, fSize * 4)

            var track: AudioTrack? = null
            try {
                track = AudioTrack(
                    AudioManager.STREAM_VOICE_CALL,
                    sRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                    AudioTrack.MODE_STREAM
                )
                track.play()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize AudioTrack: ${e.message}")
                return@Thread
            }

            val pcmOut = ShortArray(fSize)

            while (isRunning.get()) {
                val entry = jitterBuffer.get()
                if (entry != null) {
                    val pt = entry.pt
                    val payload = entry.payload

                    if (codec != null && (pt in listOf(PAYLOAD_AMR_WB, PAYLOAD_AMR_WB_OA, PAYLOAD_AMR_WB_BE, PAYLOAD_AMR, PAYLOAD_AMR_OA, PAYLOAD_AMR_BE))) {
                        val decoded = codec.decodeFrame(payload, 0, payload.size, pcmOut, 0)
                        if (decoded > 0) {
                            track.write(pcmOut, 0, decoded)
                        } else {
                            pcmOut.fill(0)
                            track.write(pcmOut, 0, fSize)
                        }
                    } else if (pt == PAYLOAD_PCMA) {
                        val samples = minOf(payload.size, fSize)
                        for (i in 0 until samples) {
                            pcmOut[i] = G711Codec.alawToLinear(payload[i])
                        }
                        track.write(pcmOut, 0, samples)
                    } else if (pt == PAYLOAD_PCMU) {
                        val samples = minOf(payload.size, fSize)
                        for (i in 0 until samples) {
                            pcmOut[i] = G711Codec.ulawToLinear(payload[i])
                        }
                        track.write(pcmOut, 0, samples)
                    } else {
                        pcmOut.fill(0)
                        track.write(pcmOut, 0, fSize)
                    }
                } else {
                    // Buffer underflow / concealment: write 20ms silence to prevent hardware glitching
                    pcmOut.fill(0)
                    track.write(pcmOut, 0, fSize)
                    try {
                        Thread.sleep(10)
                    } catch (_: Exception) {}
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

    /**
     * Send RFC 4733 / RFC 2833 DTMF telephone-event packet.
     */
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

                val dtmfPacket = ByteArray(16) // 12 bytes RTP + 4 bytes RFC 4733
                dtmfPacket[0] = 0x80.toByte()
                dtmfPacket[1] = (dtmfPt and 0x7F).toByte()

                val duration = 160 // 20ms
                for (step in 1..3) {
                    val isEnd = step == 3
                    dtmfPacket[2] = ((seqNum.toInt() shr 8) and 0xFF).toByte()
                    dtmfPacket[3] = (seqNum.toInt() and 0xFF).toByte()
                    seqNum = (seqNum + 1).toShort()

                    dtmfPacket[4] = ((timestamp shr 24) and 0xFF).toByte()
                    dtmfPacket[5] = ((timestamp shr 16) and 0xFF).toByte()
                    dtmfPacket[6] = ((timestamp shr 8) and 0xFF).toByte()
                    dtmfPacket[7] = (timestamp and 0xFF).toByte()

                    dtmfPacket[8] = ((ssrc shr 24) and 0xFF).toByte()
                    dtmfPacket[9] = ((ssrc shr 16) and 0xFF).toByte()
                    dtmfPacket[10] = ((ssrc shr 8) and 0xFF).toByte()
                    dtmfPacket[11] = (ssrc and 0xFF).toByte()

                    dtmfPacket[12] = eventCode.toByte()
                    dtmfPacket[13] = if (isEnd) 0x80.toByte() else 0x00
                    val currentDur = duration * step
                    dtmfPacket[14] = ((currentDur shr 8) and 0xFF).toByte()
                    dtmfPacket[15] = (currentDur and 0xFF).toByte()

                    val packet = DatagramPacket(dtmfPacket, dtmfPacket.size, targetAddr, targetP)
                    sock.send(packet)
                    txPackets.incrementAndGet()
                    txBytes.addAndGet(dtmfPacket.size.toLong())
                    Thread.sleep(20)
                }
                timestamp += duration * 3
            } catch (e: Exception) {
                Log.w(TAG, "Failed sending DTMF event: ${e.message}")
            }
        }.start()
    }

    /**
     * Stop RTP audio streaming and release audio resources.
     */
    @Synchronized
    fun stop() {
        if (!isRunning.getAndSet(false)) return

        try {
            socket?.close()
        } catch (_: Exception) {}
        socket = null

        try {
            recordThread?.interrupt()
        } catch (_: Exception) {}
        recordThread = null

        try {
            recvThread?.interrupt()
        } catch (_: Exception) {}
        recvThread = null

        try {
            playThread?.interrupt()
        } catch (_: Exception) {}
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
        Log.i(TAG, "RTP Audio Engine stopped")
    }
}

/**
 * Lightweight, thread-safe RTP Jitter Buffer for Wi-Fi jitter absorption and packet reordering.
 */
private data class RtpPacketEntry(
    val seq: Int,
    val payload: ByteArray,
    val pt: Int
)

private class RtpJitterBuffer(private val targetDepth: Int = 3) {
    private val queue = java.util.PriorityQueue<RtpPacketEntry> { a, b ->
        val diff = (a.seq - b.seq) and 0xFFFF
        if (diff < 32768) -1 else 1
    }
    private var lastPoppedSeq = -1
    private var isBuffering = true

    @Synchronized
    fun put(seq: Int, data: ByteArray, offset: Int, length: Int, pt: Int) {
        if (lastPoppedSeq != -1) {
            val age = (lastPoppedSeq - seq) and 0xFFFF
            if (age in 1..32767) {
                // Packet arrived too late after its playback deadline
                return
            }
        }
        val copy = ByteArray(length)
        System.arraycopy(data, offset, copy, 0, length)
        queue.add(RtpPacketEntry(seq, copy, pt))

        if (queue.size > targetDepth * 5) {
            queue.poll() // Discard oldest to bound latency
        }
        if (isBuffering && queue.size >= targetDepth) {
            isBuffering = false
        }
    }

    @Synchronized
    fun get(): RtpPacketEntry? {
        if (isBuffering) return null
        if (queue.isEmpty()) {
            isBuffering = true
            return null
        }
        val entry = queue.poll()
        if (entry != null) {
            lastPoppedSeq = entry.seq
        }
        return entry
    }

    @Synchronized
    fun clear() {
        queue.clear()
        lastPoppedSeq = -1
        isBuffering = true
    }
}
