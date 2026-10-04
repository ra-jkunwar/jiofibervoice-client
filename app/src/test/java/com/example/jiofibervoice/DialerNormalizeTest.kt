package com.example.jiofibervoice

import org.junit.Assert.assertEquals
import org.junit.Test

class DialerNormalizeTest {

    @Test
    fun testNormalizeDialNumberForJioIms() {
        // Standard 10-digit mobile numbers prefixed with 0 for Jio IMS routing
        assertEquals("07974167979", SipEngine.normalizeDialNumber("7974167979"))
        assertEquals("07974167979", SipEngine.normalizeDialNumber("+917974167979"))
        assertEquals("07974167979", SipEngine.normalizeDialNumber("917974167979"))
        assertEquals("07974167979", SipEngine.normalizeDialNumber("07974167979"))

        // Formatted with spaces, dashes, parentheses
        assertEquals("07974167979", SipEngine.normalizeDialNumber("+91 (797) 416-7979"))
        assertEquals("07974167979", SipEngine.normalizeDialNumber("  79741-67979  "))

        // Landline with STD code
        assertEquals("02212345678", SipEngine.normalizeDialNumber("022-12345678"))

        // Short codes (toll-free / emergency) preserved
        assertEquals("198", SipEngine.normalizeDialNumber("198"))
        assertEquals("100", SipEngine.normalizeDialNumber("100"))
        assertEquals("1991", SipEngine.normalizeDialNumber("1991"))
    }

    @Test
    fun testFormatUuid() {
        val standardUuid = "e04d49a0-972c-11ef-b864-a63e9f45e33d"
        assertEquals(standardUuid, SipEngine.formatUuid(standardUuid))
        assertEquals(standardUuid, SipEngine.formatUuid("<urn:uuid:$standardUuid>"))
        assertEquals(standardUuid, SipEngine.formatUuid("urn:uuid:$standardUuid"))

        // Malformed UUID fallback
        assertEquals("00000000-0000-1000-8000-AABBCCDDEEFF", SipEngine.formatUuid("invalid-uuid"))
    }
}
