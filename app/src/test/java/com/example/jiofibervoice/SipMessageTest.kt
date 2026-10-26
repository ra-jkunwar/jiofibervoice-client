package com.example.jiofibervoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SipMessageTest {

    @Test
    fun testParseSipResponse() {
        val raw = "SIP/2.0 183 Session Progress\r\n" +
                "Via: SIP/2.0/TLS 192.168.31.96:59280;branch=z9hG4bKabcdef123456\r\n" +
                "From: <sip:+917672359689@mp.wln.ims.jio.com>;tag=fromtag123\r\n" +
                "To: <sip:07974167979@mp.wln.ims.jio.com>;tag=totag456\r\n" +
                "Call-ID: callid-test-999\r\n" +
                "CSeq: 1 INVITE\r\n" +
                "RSeq: 1001\r\n" +
                "Require: 100rel\r\n" +
                "Content-Type: application/sdp\r\n" +
                "Content-Length: 180\r\n\r\n" +
                "v=0\r\n" +
                "o=- 12345 12345 IN IP4 192.168.31.1\r\n" +
                "s=-\r\n" +
                "c=IN IP4 192.168.31.1\r\n" +
                "t=0 0\r\n" +
                "m=audio 49000 RTP/AVP 126 125 124 123 8 0\r\n" +
                "a=rtpmap:126 AMR-WB/16000\r\n" +
                "a=fmtp:126 mode-change-capability=2;max-red=0\r\n" +
                "a=rtpmap:125 AMR-WB/16000\r\n" +
                "a=fmtp:125 octet-align=1\r\n"

        val msg = SipMessage.parse(raw)

        assertTrue(msg.isResponse)
        assertFalse(msg.isRequest)
        assertEquals(183, msg.statusCode)
        assertEquals("Session Progress", msg.reasonPhrase)
        assertEquals("callid-test-999", msg.callId)
        assertEquals("1 INVITE", msg.cseq)
        assertEquals(1L, msg.cseqNumber)
        assertEquals("INVITE", msg.cseqMethod)
        assertEquals("fromtag123", msg.fromTag)
        assertEquals("totag456", msg.toTag)
        assertEquals("z9hG4bKabcdef123456", msg.viaBranch)
        assertEquals(1001L, msg.rseq)
        assertTrue(msg.is100relRequired)

        // SDP properties
        assertEquals("192.168.31.1", msg.sdpAudioIp)
        assertEquals(49000, msg.sdpAudioPort)
        assertEquals(126, msg.sdpAudioPayload)

        // Payload alignment: 126 has no octet-align -> Bandwidth-Efficient (false)
        assertFalse(msg.isPayloadOctetAligned(126))
        // 125 has octet-align=1 -> true
        assertTrue(msg.isPayloadOctetAligned(125))
    }

    @Test
    fun testParseSipRequest() {
        val raw = "UPDATE sip:+917672359689@192.168.31.96:59280;transport=tls SIP/2.0\r\n" +
                "Via: SIP/2.0/TLS 192.168.31.1:5068;branch=z9hG4bKupdatebranch\r\n" +
                "From: <sip:07974167979@mp.wln.ims.jio.com>;tag=remote-tag-789\r\n" +
                "To: <sip:+917672359689@mp.wln.ims.jio.com>;tag=local-tag-123\r\n" +
                "Call-ID: active-call-id-abc\r\n" +
                "CSeq: 2 UPDATE\r\n" +
                "Max-Forwards: 69\r\n" +
                "Content-Length: 0\r\n\r\n"

        val msg = SipMessage.parse(raw)

        assertTrue(msg.isRequest)
        assertFalse(msg.isResponse)
        assertEquals("UPDATE", msg.method)
        assertEquals("sip:+917672359689@192.168.31.96:59280;transport=tls", msg.uri)
        assertEquals("active-call-id-abc", msg.callId)
        assertEquals(2L, msg.cseqNumber)
        assertEquals("UPDATE", msg.cseqMethod)
        assertEquals("remote-tag-789", msg.fromTag)
        assertEquals("local-tag-123", msg.toTag)
        assertEquals("z9hG4bKupdatebranch", msg.viaBranch)
    }

    @Test
    fun testWireSerialization() {
        val headers = linkedMapOf(
            "via" to "SIP/2.0/TLS 192.168.31.96:5060;branch=z9hG4bKtest",
            "from" to "<sip:user@test.com>;tag=123",
            "to" to "<sip:target@test.com>",
            "call-id" to "cid-test-1",
            "cseq" to "1 REGISTER"
        )
        val msg = SipMessage(
            startLine = "REGISTER sip:test.com SIP/2.0",
            headers = headers,
            body = ""
        )

        val wire = msg.toWireString()
        assertTrue(wire.startsWith("REGISTER sip:test.com SIP/2.0\r\n"))
        assertTrue(wire.contains("Call-ID: cid-test-1\r\n"))
        assertTrue(wire.contains("CSeq: 1 REGISTER\r\n"))
        assertTrue(wire.endsWith("\r\n\r\n"))
    }

    @Test
    fun testLeadingCrlfResilience() {
        // RFC 3261 Section 7.5: CRLF keep-alives preceding a message must be ignored
        val rawWithPings = "\r\n\r\nSIP/2.0 200 OK\r\n" +
                "Via: SIP/2.0/TLS 192.168.29.15:5068;branch=z9hG4bKxyz\r\n" +
                "From: <sip:+917672359689@mp.wln.ims.jio.com>;tag=from123\r\n" +
                "To: <sip:+917672359689@mp.wln.ims.jio.com>;tag=to456\r\n" +
                "Call-ID: cid-crlf-test\r\n" +
                "CSeq: 1 REGISTER\r\n" +
                "Content-Length: 0\r\n\r\n"

        val msg = SipMessage.parse(rawWithPings)
        assertTrue(msg.isResponse)
        assertEquals(200, msg.statusCode)
        assertEquals("cid-crlf-test", msg.callId)
        assertEquals("REGISTER", msg.cseqMethod)
    }

    @Test
    fun testRecordRouteExtraction() {
        val raw = "SIP/2.0 200 OK\r\n" +
                "Via: SIP/2.0/TLS 192.168.29.15:5068;branch=z9hG4bKxyz\r\n" +
                "Record-Route: <sip:proxy1.jio.com;lr>\r\n" +
                "Record-Route: <sip:proxy2.jio.com;lr>\r\n" +
                "From: <sip:caller@jio.com>;tag=from123\r\n" +
                "To: <sip:callee@jio.com>;tag=to456\r\n" +
                "Call-ID: cid-rr-test\r\n" +
                "CSeq: 1 INVITE\r\n" +
                "Content-Length: 0\r\n\r\n"

        val msg = SipMessage.parse(raw)
        assertEquals(2, msg.recordRouteList.size)
        assertEquals("<sip:proxy1.jio.com;lr>", msg.recordRouteList[0])
        assertEquals("<sip:proxy2.jio.com;lr>", msg.recordRouteList[1])
    }

    @Test
    fun testSdpPayloadsAndDtmf() {
        val raw = "SIP/2.0 200 OK\r\n" +
                "Content-Type: application/sdp\r\n" +
                "Content-Length: 120\r\n\r\n" +
                "v=0\r\n" +
                "c=IN IP4 192.168.29.1\r\n" +
                "m=audio 40000 RTP/AVP 126 125 8 122 101\r\n" +
                "a=rtpmap:126 AMR-WB/16000\r\n" +
                "a=rtpmap:122 telephone-event/16000\r\n"

        val msg = SipMessage.parse(raw)
        assertEquals(listOf(126, 125, 8, 122, 101), msg.sdpAudioPayloads)
        assertEquals(126, msg.sdpAudioPayload)
        assertEquals(122, msg.sdpDtmfPayload)
    }
}
