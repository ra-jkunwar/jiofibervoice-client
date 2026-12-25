package com.example.jiofibervoice

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import java.util.ArrayDeque

/**
 * Platform AMR-WB (16 kHz HD Voice) and AMR-NB (8 kHz) encoder & decoder
 * using Android MediaCodec for VoLTE/VoNR/JioFiber IMS VoIP calls.
 *
 * Implements RFC 4867 (RTP payload format for AMR/AMR-WB):
 * - Bandwidth-Efficient mode (Section 4.4.2) for payload 126 (WB) and 124 (NB)
 * - Octet-Aligned mode (Section 4.4.1) for payload 125 (WB) and 123 (NB)
 * - Proper multi-frame ToC (F=1) parsing & NO_DATA (FT=15) filtering
 * - Monotonic presentation timestamps (20 ms cadence) for glitch-free decoding
 */
class AmrCodec(val isWideband: Boolean, var isOctetAligned: Boolean = false) {

    companion object {
        private const val TAG = "AmrCodec"
        const val MIME_AMR_WB = "audio/amr-wb"
        const val MIME_AMR_NB = "audio/3gpp"
        const val CMR_NO_REQ: Byte = 0xF0.toByte()
        private const val FRAME_DURATION_US = 20_000L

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
         * Reads up to [bitCount] bits MSB-first from [data] starting at bit offset [bitPos].
         */
        private fun readBits(data: ByteArray, dataOffset: Int, dataEnd: Int, bitPos: Int, bitCount: Int): Int {
            var value = 0
            for (i in 0 until bitCount) {
                val absBit = bitPos + i
                val byteIdx = dataOffset + (absBit ushr 3)
                if (byteIdx >= dataEnd) {
                    value = value shl 1
                } else {
                    val shift = 7 - (absBit and 7)
                    val bit = (data[byteIdx].toInt() ushr shift) and 1
                    value = (value shl 1) or bit
                }
            }
            return value
        }

        /**
         * Packs a single MediaCodec AMR storage-format frame into RFC 4867 Section 4.4.2 Bandwidth-Efficient format.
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
            // Byte 0: CMR(4) | F=0(1) | FT[3..1](3)
            out[0] = (((cmr and 0x0F) shl 4) or ((ft ushr 1) and 0x07)).toByte()
            val s0 = if (speech.isNotEmpty()) speech[0].toInt() and 0xFF else 0
            // Byte 1: FT[0](1) | Q(1) | Speech[0..5](6)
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
         * Unpacks a single-frame RFC 4867 Bandwidth-Efficient payload into a MediaCodec storage-format frame.
         * Preserved for backward compatibility with existing callers/tests.
         */
        fun unpackBandwidthEfficient(
            bePayload: ByteArray,
            offset: Int,
            length: Int,
            isWideband: Boolean
        ): ByteArray {
            val frames = unpackAllBandwidthEfficient(bePayload, offset, length, isWideband)
            return frames.firstOrNull() ?: ByteArray(0)
        }

        /**
         * Unpacks ALL frames (supports multi-frame F=1 packing) from an RFC 4867 Bandwidth-Efficient payload.
         * Automatically skips NO_DATA (FT=15) and reserved/corrupt frame types.
         */
        fun unpackAllBandwidthEfficient(
            bePayload: ByteArray,
            offset: Int,
            length: Int,
            isWideband: Boolean
        ): List<ByteArray> {
            if (length < 2) return emptyList()
            val end = offset + length
            val totalBits = length * 8
            val bitsTable = if (isWideband) WB_SPEECH_BITS else NB_SPEECH_BITS

            // Skip 4-bit CMR header
            var bitPos = 4
            val tocs = ArrayList<Pair<Int, Int>>(2)
            while (bitPos + 6 <= totalBits && tocs.size < 8) {
                val f = readBits(bePayload, offset, end, bitPos, 1)
                val ft = readBits(bePayload, offset, end, bitPos + 1, 4)
                val q = readBits(bePayload, offset, end, bitPos + 5, 1)
                bitPos += 6
                tocs.add(ft to q)
                if (f == 0) break
            }

            val result = ArrayList<ByteArray>(tocs.size)
            for ((ft, q) in tocs) {
                // Skip NO_DATA (FT=15) and reserved/speech-lost modes
                if (ft >= bitsTable.size) {
                    continue
                }
                val speechBits = bitsTable[ft]
                val speechBytes = (speechBits + 7) / 8
                if (bitPos + speechBits > totalBits + 7) {
                    // Truncated packet — avoid feeding corrupt bits into MediaCodec
                    break
                }

                val storage = ByteArray(1 + speechBytes)
                storage[0] = (((ft and 0x0F) shl 3) or ((q and 0x01) shl 2)).toByte()

                for (i in 0 until speechBytes) {
                    val remaining = minOf(8, speechBits - i * 8)
                    val bits = readBits(bePayload, offset, end, bitPos + i * 8, remaining)
                    storage[1 + i] = (bits shl (8 - remaining)).toByte()
                }
                bitPos += speechBits
                result.add(storage)
            }
            return result
        }

        /**
         * Unpacks ALL frames (supports multi-frame F=1 packing) from an RFC 4867 Octet-Aligned payload.
         * Automatically skips NO_DATA (FT=15) and handles leading CMR byte safely.
         */
        fun unpackAllOctetAligned(
            oaPayload: ByteArray,
            offset: Int,
            length: Int,
            isWideband: Boolean
        ): List<ByteArray> {
            if (length < 2) return emptyList()
            val end = offset + length
            val bitsTable = if (isWideband) WB_SPEECH_BITS else NB_SPEECH_BITS

            // Byte 0 is always CMR(4) | RRRR(4=0) in RFC 4867 Section 4.4.1
            var pos = offset + 1
            val tocs = ArrayList<Pair<Int, Int>>(2)
            while (pos < end && tocs.size < 8) {
                val toc = oaPayload[pos].toInt() and 0xFF
                val f = (toc ushr 7) and 1
                val ft = (toc ushr 3) and 0x0F
                val q = (toc ushr 2) and 1
                pos++
                tocs.add(ft to q)
                if (f == 0) break
            }

            val result = ArrayList<ByteArray>(tocs.size)
            for ((ft, q) in tocs) {
                if (ft >= bitsTable.size) {
                    continue
                }
                val speechBytes = (bitsTable[ft] + 7) / 8
                if (pos + speechBytes > end) break

                val storage = ByteArray(1 + speechBytes)
                storage[0] = (((ft and 0x0F) shl 3) or ((q and 0x01) shl 2)).toByte()
                System.arraycopy(oaPayload, pos, storage, 1, speechBytes)
                pos += speechBytes
                result.add(storage)
            }
            return result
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

    private var encPtsUs = 0L
    private var decPtsUs = 0L
    private val pendingEncodedFrames = ArrayDeque<ByteArray>()
    private val pendingDecodedFrames = ArrayDeque<ShortArray>()

    fun init() {
        try {
            val encFormat = MediaFormat.createAudioFormat(mime, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, if (isWideband) 23850 else 12200)
                setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1)
                setInteger(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, samplesPerFrame * 2 * 2)
            }
            encoder = MediaCodec.createEncoderByType(mime).apply {
                configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            isEncoderInitialized = true
            encPtsUs = 0L
            Log.i(TAG, "Initialized HD AMR encoder: mime=$mime rate=$sampleRate octetAligned=$isOctetAligned")
        } catch (e: Exception) {
            Log.w(TAG, "AMR encoder not supported/failed ($mime): ${e.message}")
        }

        try {
            val decFormat = MediaFormat.createAudioFormat(mime, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1)
                setInteger(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256)
            }
            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(decFormat, null, null, 0)
                start()
            }
            isDecoderInitialized = true
            decPtsUs = 0L
            Log.i(TAG, "Initialized HD AMR decoder: mime=$mime rate=$sampleRate octetAligned=$isOctetAligned")
        } catch (e: Exception) {
            Log.w(TAG, "AMR decoder not supported/failed ($mime): ${e.message}")
        }
    }

    /**
     * Encodes 1 frame (20 ms) of linear PCM shorts into RFC 4867 AMR payload.
     */
    fun encodeFrame(pcm: ShortArray, offset: Int = 0, length: Int = samplesPerFrame): ByteArray? {
        val enc = encoder ?: return null
        if (!isEncoderInitialized) return null

        try {
            val inputIndex = enc.dequeueInputBuffer(5000L)
            if (inputIndex >= 0) {
                val inputBuffer = enc.getInputBuffer(inputIndex)
                if (inputBuffer != null) {
                    inputBuffer.clear()
                    val byteCount = length * 2
                    for (i in 0 until length) {
                        val s = pcm[offset + i].toInt()
                        inputBuffer.put((s and 0xFF).toByte())
                        inputBuffer.put(((s shr 8) and 0xFF).toByte())
                    }
                    enc.queueInputBuffer(inputIndex, 0, byteCount, encPtsUs, 0)
                    encPtsUs += FRAME_DURATION_US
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
     * Decodes an RFC 4867 AMR RTP payload (supports multi-frame F=1 & NO_DATA filtering) into linear PCM shorts.
     */
    fun decodeFrame(amrPayload: ByteArray, offset: Int, length: Int, outPcm: ShortArray, outOffset: Int = 0): Int {
        val dec = decoder ?: return 0
        if (!isDecoderInitialized) return 0

        try {
            if (length >= 2) {
                val storageFrames = if (isOctetAligned) {
                    unpackAllOctetAligned(amrPayload, offset, length, isWideband)
                } else {
                    unpackAllBandwidthEfficient(amrPayload, offset, length, isWideband)
                }

                for (storageFrame in storageFrames) {
                    if (storageFrame.isEmpty()) continue
                    val h0 = storageFrame[0].toInt() and 0xFF
                    val ft = (h0 ushr 3) and 0x0F
                    val modeTable = if (isWideband) WB_MODE_NAMES else NB_MODE_NAMES
                    lastDecodedMode = if (ft < modeTable.size) {
                        "${if (isWideband) "WB" else "NB"} ${modeTable[ft]} (FT $ft)"
                    } else {
                        "FT $ft"
                    }

                    // Skip SID frames if codec crashes on them? No, MediaCodec supports SID properly
                    // when formatted cleanly with exact RFC 4867 bit length.
                    val inputIndex = dec.dequeueInputBuffer(5000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = dec.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            inputBuffer.put(storageFrame)
                            dec.queueInputBuffer(inputIndex, 0, storageFrame.size, decPtsUs, 0)
                            decPtsUs += FRAME_DURATION_US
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

    /**
     * Drains any extra decoded PCM frames queued when a multi-frame packet was unpacked.
     */
    fun pollPendingDecodedFrame(outPcm: ShortArray, outOffset: Int = 0): Int {
        val frame = pendingDecodedFrames.poll() ?: return 0
        val copyCount = minOf(frame.size, outPcm.size - outOffset)
        System.arraycopy(frame, 0, outPcm, outOffset, copyCount)
        return copyCount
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
