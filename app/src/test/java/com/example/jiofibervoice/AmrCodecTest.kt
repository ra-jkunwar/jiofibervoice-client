package com.example.jiofibervoice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmrCodecTest {

    @Test
    fun testAmrWbBandwidthEfficientPackAndUnpack() {
        // Mode 8: 23.85 kbps (477 speech bits -> 60 bytes)
        val ft = 8
        val q = 1
        val speechBits = AmrCodec.WB_SPEECH_BITS[ft] // 477
        val speechBytes = (speechBits + 7) / 8 // 60

        val original = ByteArray(1 + speechBytes)
        // Storage header: FT in bits 6..3, Q in bit 2
        original[0] = (((ft and 0x0F) shl 3) or ((q and 0x01) shl 2)).toByte()
        for (i in 1..speechBytes) {
            original[i] = ((i * 37) and 0xFF).toByte()
        }

        // Pack into Bandwidth-Efficient RFC 4867 format (CMR=8)
        val packed = AmrCodec.packBandwidthEfficient(original, isWideband = true, cmr = 8)
        val expectedBits = 10 + speechBits // 10 + 477 = 487 bits
        val expectedBytes = (expectedBits + 7) / 8 // 61 bytes
        assertEquals("Packed BE size must match RFC 4867 formula", expectedBytes, packed.size)

        // Check header: CMR=8 (0x80) | (FT >> 1 = 4: 0x04) = 0x84
        val b0 = packed[0].toInt() and 0xFF
        assertEquals("CMR and FT high bits in first byte", 0x84, b0)

        // Unpack back to storage format
        val unpacked = AmrCodec.unpackBandwidthEfficient(packed, 0, packed.size, isWideband = true)
        assertEquals("Unpacked storage size", original.size, unpacked.size)

        // Check header byte
        val unpackedHeader = unpacked[0].toInt() and 0xFF
        val unpackedFt = (unpackedHeader ushr 3) and 0x0F
        val unpackedQ = (unpackedHeader ushr 2) and 0x01
        assertEquals("Frame type must match", ft, unpackedFt)
        assertEquals("Quality bit must match", q, unpackedQ)

        // Check speech data: all full bytes should match exactly.
        // For the last byte, only the valid speech bits (477 % 8 = 5 bits) are preserved.
        for (i in 1 until speechBytes) {
            assertEquals("Speech byte $i mismatch", original[i], unpacked[i])
        }
        val lastMask = (0xFF shl (8 - (speechBits % 8))) and 0xFF
        assertEquals(
            "Last speech byte masked bits",
            original[speechBytes].toInt() and lastMask,
            unpacked[speechBytes].toInt() and lastMask
        )
    }

    @Test
    fun testAmrNbBandwidthEfficientPackAndUnpack() {
        // Mode 7: 12.2 kbps (244 speech bits -> 31 bytes)
        val ft = 7
        val q = 1
        val speechBits = AmrCodec.NB_SPEECH_BITS[ft] // 244
        val speechBytes = (speechBits + 7) / 8 // 31

        val original = ByteArray(1 + speechBytes)
        original[0] = (((ft and 0x0F) shl 3) or ((q and 0x01) shl 2)).toByte()
        for (i in 1..speechBytes) {
            original[i] = ((i * 53) and 0xFF).toByte()
        }

        val packed = AmrCodec.packBandwidthEfficient(original, isWideband = false, cmr = 7)
        val expectedBits = 10 + speechBits // 10 + 244 = 254 bits
        val expectedBytes = (expectedBits + 7) / 8 // 32 bytes
        assertEquals("Packed BE size for NB mode 7", expectedBytes, packed.size)

        val unpacked = AmrCodec.unpackBandwidthEfficient(packed, 0, packed.size, isWideband = false)
        assertEquals("Unpacked storage size", original.size, unpacked.size)

        val unpackedHeader = unpacked[0].toInt() and 0xFF
        val unpackedFt = (unpackedHeader ushr 3) and 0x0F
        val unpackedQ = (unpackedHeader ushr 2) and 0x01
        assertEquals("NB frame type must match", ft, unpackedFt)
        assertEquals("NB quality bit must match", q, unpackedQ)

        for (i in 1 until speechBytes) {
            assertEquals("NB speech byte $i mismatch", original[i], unpacked[i])
        }
    }

    @Test
    fun testEdgeCases() {
        // Empty frame packing
        val emptyPacked = AmrCodec.packBandwidthEfficient(ByteArray(0), isWideband = true)
        assertEquals(0, emptyPacked.size)

        // Truncated packet unpacking
        val truncatedUnpacked = AmrCodec.unpackBandwidthEfficient(byteArrayOf(0x01), 0, 1, isWideband = true)
        assertEquals(0, truncatedUnpacked.size)

        // Offset unpacking
        val buffer = ByteArray(100)
        val validPacked = AmrCodec.packBandwidthEfficient(
            byteArrayOf(((8 shl 3) or (1 shl 2)).toByte(), 0x12, 0x34),
            isWideband = true
        )
        System.arraycopy(validPacked, 0, buffer, 10, validPacked.size)
        val fromOffset = AmrCodec.unpackBandwidthEfficient(buffer, 10, validPacked.size, isWideband = true)
        assertTrue(fromOffset.isNotEmpty())
        val ft = (fromOffset[0].toInt() and 0xFF ushr 3) and 0x0F
        assertEquals(8, ft)
    }

    @Test
    fun testRfc4867BitTableDefinitions() {
        assertEquals("AMR-WB mode count", 10, AmrCodec.WB_SPEECH_BITS.size)
        assertEquals("AMR-WB 23.85k speech bits", 477, AmrCodec.WB_SPEECH_BITS[8])
        assertEquals("AMR-WB SID speech bits", 40, AmrCodec.WB_SPEECH_BITS[9])

        assertEquals("AMR-NB mode count", 9, AmrCodec.NB_SPEECH_BITS.size)
        assertEquals("AMR-NB 12.2k speech bits", 244, AmrCodec.NB_SPEECH_BITS[7])
        assertEquals("AMR-NB SID speech bits", 39, AmrCodec.NB_SPEECH_BITS[8])
    }

    @Test
    fun testNoDataFramesAreFilteredOut() {
        // RFC 4867 Octet-Aligned NO_DATA: CMR=0xF0, ToC=(F=0, FT=15, Q=1) -> 0x7C
        val oaNoData = byteArrayOf(0xF0.toByte(), 0x7C.toByte())
        val oaFrames = AmrCodec.unpackAllOctetAligned(oaNoData, 0, oaNoData.size, isWideband = true)
        assertTrue("Octet-aligned NO_DATA must yield 0 frames", oaFrames.isEmpty())

        // RFC 4867 Bandwidth-Efficient NO_DATA: CMR=0xF(1111), F=0, FT=15(1111), Q=1 -> 1111_0_111 = 0xF7, 1_1_000000 = 0xC0
        val beNoData = byteArrayOf(0xF7.toByte(), 0xC0.toByte())
        val beFrames = AmrCodec.unpackAllBandwidthEfficient(beNoData, 0, beNoData.size, isWideband = true)
        assertTrue("Bandwidth-efficient NO_DATA must yield 0 frames", beFrames.isEmpty())
    }

    @Test
    fun testOctetAlignedMultiFrameUnpacking() {
        // Two AMR-WB SID frames (FT=9, 40 bits = 5 bytes each)
        val cmr = 0xF0.toByte()
        val toc1 = ((1 shl 7) or (9 shl 3) or (1 shl 2)).toByte() // F=1
        val toc2 = ((0 shl 7) or (9 shl 3) or (1 shl 2)).toByte() // F=0
        val payload = byteArrayOf(
            cmr, toc1, toc2,
            1, 2, 3, 4, 5,
            6, 7, 8, 9, 10
        )
        val frames = AmrCodec.unpackAllOctetAligned(payload, 0, payload.size, isWideband = true)
        assertEquals("Must unpack both octet-aligned frames", 2, frames.size)
        assertEquals(6, frames[0].size)
        assertEquals(6, frames[1].size)
        assertEquals(1.toByte(), frames[0][1])
        assertEquals(6.toByte(), frames[1][1])
    }

    @Test
    fun testAmrWbAllModesPackAndUnpackCleanly() {
        for (ft in 0..8) {
            val bits = AmrCodec.WB_SPEECH_BITS[ft]
            val speechBytes = (bits + 7) / 8
            val orig = ByteArray(1 + speechBytes)
            orig[0] = ((ft shl 3) or (1 shl 2)).toByte()
            for (i in 1..speechBytes) orig[i] = ((i * 19 + ft * 7) and 0xFF).toByte()
            val packed = AmrCodec.packBandwidthEfficient(orig, isWideband = true, cmr = 0x0F)
            val unpacked = AmrCodec.unpackBandwidthEfficient(packed, 0, packed.size, isWideband = true)
            assertEquals("Mode $ft size", orig.size, unpacked.size)
            assertEquals("Mode $ft FT", ft, ((unpacked[0].toInt() and 0xFF) ushr 3) and 0x0F)
            for (i in 1 until speechBytes) {
                assertEquals("Mode $ft byte $i", orig[i], unpacked[i])
            }
        }
    }
}
