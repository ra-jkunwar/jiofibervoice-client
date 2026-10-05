package com.example.jiofibervoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrophoneDiagnosticsTest {

    @Test
    fun testMicrophoneDiagnosticsDefaultsAndFormatting() {
        val diag = MicrophoneDiagnostics(
            permissionGranted = true,
            serviceState = "FOREGROUND (phoneCall|microphone)",
            audioRecordState = "ACTIVE",
            audioFocusState = "GAINED",
            audioRoute = "EARPIECE",
            encoderState = "STREAMING",
            encoderFrames = 120L,
            rtpTxPackets = 120L,
            rtpRxPackets = 125L
        )

        assertTrue(diag.permissionGranted)
        assertEquals("FOREGROUND (phoneCall|microphone)", diag.serviceState)
        assertEquals("ACTIVE", diag.audioRecordState)
        assertEquals("GAINED", diag.audioFocusState)
        assertEquals("EARPIECE", diag.audioRoute)
        assertEquals("STREAMING", diag.encoderState)
        assertEquals(120L, diag.encoderFrames)
        assertEquals(120L, diag.rtpTxPackets)
        assertEquals(125L, diag.rtpRxPackets)
    }
}
