package com.example.jiofibervoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GenericSipConfigTest {

    @Test
    fun testDefaultParameters() {
        val config = GenericSipConfig(
            server = "sip.provider.com",
            username = "alice",
            password = "secretpassword"
        )

        assertEquals("sip.provider.com", config.server)
        assertEquals(5060, config.port)
        assertEquals("TLS", config.transport)
        assertEquals("alice", config.username)
        assertEquals("secretpassword", config.password)
        assertEquals("", config.realm)
        assertEquals("", config.outboundProxy)
        assertEquals("", config.displayName)
    }

    @Test
    fun testJsonSerializationRoundTrip() {
        val original = GenericSipConfig(
            server = "ims.telecom.net",
            port = 5061,
            transport = "TCP",
            username = "user100",
            password = "supersecretpassword",
            realm = "telecom.net",
            outboundProxy = "proxy.telecom.net",
            displayName = "Voice User"
        )

        val json = original.toJson()
        val parsed = GenericSipConfig.fromJson(json)

        assertNotNull(parsed)
        assertEquals(original.server, parsed?.server)
        assertEquals(original.port, parsed?.port)
        assertEquals(original.transport, parsed?.transport)
        assertEquals(original.username, parsed?.username)
        assertEquals(original.password, parsed?.password)
        assertEquals(original.realm, parsed?.realm)
        assertEquals(original.outboundProxy, parsed?.outboundProxy)
        assertEquals(original.displayName, parsed?.displayName)
    }

    @Test
    fun testInvalidJsonHandling() {
        val invalid = GenericSipConfig.fromJson("not-a-valid-json")
        assertNull(invalid)

        val empty = GenericSipConfig.fromJson("")
        assertNull(empty)
    }
}
