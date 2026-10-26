package com.example.jiofibervoice

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log

/**
 * Platform AMR-WB (16 kHz) and AMR-NB (8 kHz) encoder & decoder
 * using Android MediaCodec for VoLTE/VoNR IMS VoIP calls.
 *
 * Implements RFC 4867 (RTP payload format for AMR/AMR-WB):
 * - Bandwidth-Efficient mode (Section 4.4.2) for payload 126 (WB) and 124 (NB)
 * - Octet-Aligned mode (Section 4.4.1) for payload 125 (WB) and 123 (NB)
 */
class AmrCodec(val isWideband: Boolean, var isOctetAligned: Boolean = false) {

    companion object {
        private const val TAG = "AmrCodec"
        const val MIME_AMR_WB = "audio/amr-wb"
        const val MIME_AMR_NB = "audio/3gpp"
        const val CMR_NO_REQ: Byte = 0xF0.toByte()

        // RFC 4867 Table 2: AMR-WB speech bits per mode (FT 0..9)
        val WB_SPEECH_BITS = intArrayOf(132, 177, 253, 285, 317, 365, 397, 461, 477, 40)
        val WB_MODE_NAMES = arrayOf(
            "6.60 kbps", "8.85 kbps", "12.65 kbps", "14.25 kbps",
            "15.85 kbps", "18.25 kbps", "19.85 kbps", "23.05 kbps",
            "23.85 kbps", "SID (Comfort Noise)"
        )

        // RFC 4867 Table 1: AMR-NB speech bits per mode (FT 0..8)
        val NB_SPEECH_BITS = intArrayOf(95, 103, 118, 134, 148, 159, 204, 244, 39)
        val NB_MODE_NAMES = arrayOf(
            "4.75 kbps", "5.15 kbps", "5.90 kbps", "6.70 kbps",
            "7.40 kbps", "7.95 kbps", "10.2 kbps", "12.2 kbps",
            "SID (Comfort Noise)"
        )

        /**
         * Packs a MediaCodec AMR storage-format frame into RFC 4867 Section 4.4.2 Bandwidth-Efficient format.
         */
        fun packBandwidthEfficient(storageFrame: ByteArray, isWideband: Boolean, cmr: Int = 0x0F): ByteArray {
            if (storageFrame.isEmpty()) return ByteArray(0)
            val h0 = storageFrame[0].toInt() and 0xFF
            val ft = (h0 ushr 3) and 0x0F
            val q = (h0 ushr 2) and 0x01
            val speech = storageFrame.copyOfRange(1, storageFrame.size)

            val bitsTable = if (isWideband) WB_SPEECH_BITS else NB_SPEECH_BITS
            val speechBits = if (ft < bitsTable.size) bitsTable[ft] else speech.size * 8
            val totalBits = 10 + speechBits
            val beLen = (totalBits + 7) / 8

            val out = ByteArray(beLen)
            out[0] = (((cmr and 0x0F) shl 4) or ((ft ushr 1) and 0x07)).toByte()
            val s0 = if (speech.isNotEmpty()) speech[0].toInt() and 0xFF else 0
            out[1] = (((ft and 0x01) shl 7) or ((q and 0x01) shl 6) or ((s0 ushr 2) and 0x3F)).toByte()

            for (i in speech.indices) {
                val prev = speech[i].toInt() and 0xFF
                val next = if (i + 1 < speech.size) speech[i + 1].toInt() and 0xFF else 0
                if (2 + i < beLen) {
                    out[2 + i] = (((prev and 0x03) shl 6) or ((next ushr 2) and 0x3F)).toByte()
                }
            }
            return out
        }

        /**
         * Unpacks an RFC 4867 Section 4.4.2 Bandwidth-Efficient payload into a MediaCodec AMR storage-format frame.
         */
        fun unpackBandwidthEfficient(
            bePayload: ByteArray,
            offset: Int,
            length: Int,
            isWideband: Boolean
        ): ByteArray {
            if (length < 2) return ByteArray(0)
            val b0 = bePayload[offset].toInt() and 0xFF
            val b1 = bePayload[offset + 1].toInt() and 0xFF
            val ft = ((b0 and 0x07) shl 1) or ((b1 ushr 7) and 0x01)
            val q = (b1 ushr 6) and 0x01

            val bitsTable = if (isWideband) WB_SPEECH_BITS else NB_SPEECH_BITS
            val speechBits = if (ft < bitsTable.size) bitsTable[ft] else (length * 8 - 10)
            val speechBytes = (speechBits + 7) / 8

            val storage = ByteArray(1 + speechBytes)
            storage[0] = (((ft and 0x0F) shl 3) or ((q and 0x01) shl 2)).toByte()

            for (i in 0 until speechBytes) {
                val currIdx = offset + 1 + i
                val nextIdx = offset + 2 + i
                val curr = if (currIdx < offset + length) bePayload[currIdx].toInt() and 0xFF else 0
                val next = if (nextIdx < offset + length) bePayload[nextIdx].toInt() and 0xFF else 0
                storage[1 + i] = (((curr and 0x3F) shl 2) or ((next ushr 6) and 0x03)).toByte()
            }
            return storage
        }
    }

    val sampleRate = if (isWideband) 16000 else 8000
    val samplesPerFrame = if (isWideband) 320 else 160
    private val mime = if (isWideband) MIME_AMR_WB else MIME_AMR_NB

    private var encoder: MediaCodec? = null
    private var decoder: MediaCodec? = null
    var isEncoderInitialized = false
        private set
    var isDecoderInitialized = false
        private set

    var encoderErrorCount: Long = 0L
        private set
    var decoderErrorCount: Long = 0L
        private set
    var lastDecodedMode: String = "Idle"
        private set

    fun init() {
        try {
            val encFormat = MediaFormat.createAudioFormat(mime, sampleRate, 1)
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, if (isWideband) 23850 else 12200)
            encFormat.setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1)
            encFormat.setInteger(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
            encoder = MediaCodec.createEncoderByType(mime).apply {
                configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            isEncoderInitialized = true
            Log.i(TAG, "Initialized AMR encoder: mime=$mime rate=$sampleRate octetAligned=$isOctetAligned")
        } catch (e: Exception) {
            Log.w(TAG, "AMR encoder not supported/failed ($mime): ${e.message}")
        }

        try {
            val decFormat = MediaFormat.createAudioFormat(mime, sampleRate, 1)
            decFormat.setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1)
            decFormat.setInteger(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(decFormat, null, null, 0)
                start()
            }
            isDecoderInitialized = true
            Log.i(TAG, "Initialized AMR decoder: mime=$mime rate=$sampleRate octetAligned=$isOctetAligned")
        } catch (e: Exception) {
            Log.w(TAG, "AMR decoder not supported/failed ($mime): ${e.message}")
        }
    }

    private val pendingEncodedFrames = java.util.ArrayDeque<ByteArray>()
    private val pendingDecodedFrames = java.util.ArrayDeque<ShortArray>()

    /**
     * Encodes 1 frame of linear PCM shorts into RFC 4867 AMR payload.
     * Drains MediaCodec lookahead/pipeline without dropping frames.
     */
    fun encodeFrame(pcm: ShortArray, offset: Int = 0, length: Int = samplesPerFrame): ByteArray? {
        val enc = encoder ?: return null
        if (!isEncoderInitialized) return null

        try {
            val inputIndex = enc.dequeueInputBuffer(4000L)
            if (inputIndex >= 0) {
                val inputBuffer = enc.getInputBuffer(inputIndex)
                if (inputBuffer != null) {
                    inputBuffer.clear()
                    val byteCount = length * 2
                    for (i in 0 until length) {
                        val s = pcm[offset + i]
                        inputBuffer.put((s.toInt() and 0xFF).toByte())
                        inputBuffer.put(((s.toInt() shr 8) and 0xFF).toByte())
                    }
                    enc.queueInputBuffer(inputIndex, 0, byteCount, 0, 0)
                }
            }

            val bufferInfo = MediaCodec.BufferInfo()
            while (true) {
                val outputIndex = enc.dequeueOutputBuffer(bufferInfo, 0L)
                if (outputIndex >= 0) {
                    val outputBuffer = enc.getOutputBuffer(outputIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        val frameData = ByteArray(bufferInfo.size)
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.get(frameData)

                        val rtpPayload = if (isOctetAligned) {
                            val payload = ByteArray(1 + frameData.size)
                            payload[0] = CMR_NO_REQ
                            System.arraycopy(frameData, 0, payload, 1, frameData.size)
                            payload
                        } else {
                            packBandwidthEfficient(frameData, isWideband, cmr = 0x0F)
                        }
                        pendingEncodedFrames.add(rtpPayload)
                    }
                    enc.releaseOutputBuffer(outputIndex, false)
                } else {
                    break
                }
            }

            if (pendingEncodedFrames.isNotEmpty()) {
                return pendingEncodedFrames.poll()
            }
        } catch (e: Exception) {
            encoderErrorCount++
            Log.w(TAG, "encodeFrame error: ${e.message}")
        }
        return null
    }

    /**
     * Decodes an RFC 4867 AMR RTP payload into linear PCM shorts.
     * Handles both Octet-Aligned and Bandwidth-Efficient payloads based on isOctetAligned.
     * Completely drains decoder pipeline into pending queue to prevent audio starvation.
     */
    fun decodeFrame(amrPayload: ByteArray, offset: Int, length: Int, outPcm: ShortArray, outOffset: Int = 0): Int {
        val dec = decoder ?: return 0
        if (!isDecoderInitialized) return 0

        try {
            if (length > 0) {
                val storageFrame: ByteArray = if (isOctetAligned) {
                    val hasCmr = (amrPayload[offset].toInt() and 0x0F) == 0 && length > 1
                    val dataOffset = if (hasCmr) offset + 1 else offset
                    val dataLen = if (hasCmr) length - 1 else length
                    amrPayload.copyOfRange(dataOffset, dataOffset + dataLen)
                } else {
                    unpackBandwidthEfficient(amrPayload, offset, length, isWideband)
                }

                if (storageFrame.isNotEmpty()) {
                    val h0 = storageFrame[0].toInt() and 0xFF
                    val ft = (h0 ushr 3) and 0x0F
                    val modeTable = if (isWideband) WB_MODE_NAMES else NB_MODE_NAMES
                    lastDecodedMode = if (ft < modeTable.size) {
                        "${if (isWideband) "WB" else "NB"} ${modeTable[ft]} (FT $ft)"
                    } else {
                        "FT $ft"
                    }

                    val inputIndex = dec.dequeueInputBuffer(4000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = dec.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            inputBuffer.put(storageFrame)
                            dec.queueInputBuffer(inputIndex, 0, storageFrame.size, 0, 0)
                        }
                    }
                }
            }

            val bufferInfo = MediaCodec.BufferInfo()
            while (true) {
                val outputIndex = dec.dequeueOutputBuffer(bufferInfo, 0L)
                if (outputIndex >= 0) {
                    val outputBuffer = dec.getOutputBuffer(outputIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        val sampleCount = bufferInfo.size / 2
                        val pcm = ShortArray(sampleCount)
                        for (i in 0 until sampleCount) {
                            val low = outputBuffer.get().toInt() and 0xFF
                            val high = outputBuffer.get().toInt()
                            pcm[i] = ((high shl 8) or low).toShort()
                        }
                        pendingDecodedFrames.add(pcm)
                    }
                    dec.releaseOutputBuffer(outputIndex, false)
                } else {
                    break
                }
            }

            // Fill outPcm from pending decoded frames
            if (pendingDecodedFrames.isNotEmpty()) {
                val frame = pendingDecodedFrames.poll() ?: return 0
                val copyCount = minOf(frame.size, outPcm.size - outOffset)
                System.arraycopy(frame, 0, outPcm, outOffset, copyCount)
                return copyCount
            }
        } catch (e: Exception) {
            decoderErrorCount++
            Log.w(TAG, "decodeFrame error: ${e.message}")
        }
        return 0
    }

    fun release() {
        pendingEncodedFrames.clear()
        pendingDecodedFrames.clear()
        try {
            encoder?.stop()
            encoder?.release()
        } catch (_: Exception) {}
        try {
            decoder?.stop()
            decoder?.release()
        } catch (_: Exception) {}
        encoder = null
        decoder = null
        isEncoderInitialized = false
        isDecoderInitialized = false
    }
}
