package com.example.jiofibervoice

import android.content.Context
import android.os.Build
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class JioGatewayClient(private val context: Context, var gatewayIp: String) {
    private val prefs = context.getSharedPreferences("client", Context.MODE_PRIVATE)

    val clientMac: String
        get() = prefs.getString("client_mac", null) ?: run {
            val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
            // Standard 00:00: prefix matching jfc_configure.py and Discussion #70
            bytes[0] = 0x00
            bytes[1] = 0x00
            val mac = bytes.joinToString(":") { "%02x".format(it) }
            prefs.edit().putString("client_mac", mac).apply()
            mac
        }

    fun resetAppIdentifier(): String {
        val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
        bytes[0] = 0x00
        bytes[1] = 0x00
        val mac = bytes.joinToString(":") { "%02x".format(it) }
        prefs.edit().putString("client_mac", mac).remove("juice_cookie").apply()
        return mac
    }

    var cookie: String?
        get() = prefs.getString("juice_cookie", null)
        set(value) {
            if (value == null) {
                prefs.edit().remove("juice_cookie").apply()
            } else {
                prefs.edit().putString("juice_cookie", value).apply()
            }
        }

    data class HttpResponse(
        val status: Int,
        val headers: Map<String, String>,
        val rawHeaderLines: List<String>,
        val body: String
    )

    fun requestAccount(): HttpResponse = httpPlain("GET", "/request_account")

    private fun getSanitizedDeviceName(): String {
        val raw = Build.MODEL.ifBlank { "android" }
        val clean = raw.replace(Regex("[^a-zA-Z0-9]"), "")
        return clean.take(16).ifEmpty { "android" }
    }

    /**
     * Builds WITS query matching Discussion #70 reference implementation:
     * This vendor returns "Set-Cookie: WITRCSeConfigCookie=<uuid>" and "x-amn: <number>".
     */
    private fun buildWitsQuery(opTypeAdd: Boolean, isEth: Boolean): String {
        val nwk = if (isEth) "eth" else "wifi"
        val params = linkedMapOf(
            "IMEI" to "",
            "rcs_profile" to "joyn_blackbird",
            "SMS_port" to "0",
            "default_sms_app" to "1",
            "msisdn" to "",
            "rcs_state" to "0",
            "vers" to "0",
            "terminal_vendor" to "sams",
            "terminal_model" to "aosp",
            "provisioning_version" to "2.0",
            "rcs_version" to "5.1B",
            "device_type" to "vvm",
            "act_type" to "volatile",
            "terminal_sw_version" to "7.1.2",
            "default_vvm_app" to "0",
            "IMSI" to "",
            "client_vendor" to "WITS",
            "client_version" to "RCSAndrd-5.3",
            "alias" to "itsyourap",
            "mac_address" to clientMac,
            "nwk_intf" to nwk
        )
        if (opTypeAdd) {
            params["op_type"] = "add"
        }
        return params.entries.joinToString("&") { "${it.key}=${it.value}" }
    }

    /**
     * Builds JUIC query matching JioJoin native app / STB implementation:
     */
    private fun buildJuicQuery(opTypeAdd: Boolean, isEth: Boolean): String {
        val hostname = getSanitizedDeviceName()
        val nwk = if (isEth) "eth" else "wifi"
        val params = linkedMapOf(
            "terminal_sw_version" to "RCSAndrd",
            "terminal_vendor" to hostname,
            "terminal_model" to hostname,
            "SMS_port" to "0",
            "act_type" to "volatile",
            "IMSI" to "",
            "msisdn" to "",
            "IMEI" to "",
            "vers" to "0",
            "token" to "",
            "rcs_state" to "0",
            "rcs_version" to "5.1B",
            "rcs_profile" to "joyn_blackbird",
            "client_vendor" to "JUIC",
            "default_sms_app" to "2",
            "default_vvm_app" to "0",
            "device_type" to "vvm",
            "client_version" to "JSEAndrd-1.0",
            "mac_address" to clientMac,
            "alias" to hostname,
            "nwk_intf" to nwk
        )
        if (opTypeAdd) {
            params["op_type"] = "add"
        }
        return params.entries.joinToString("&") { "${it.key}=${it.value}" }
    }

    /**
     * Attempts to fetch SIP provisioning directly without sending OTP.
     * Tries STB bypass (nwk_intf=eth) using both WITS and JUIC formats.
     * Jio ONTs return the XML provisioning document for STBs without requiring OTP.
     */
    fun checkDirectProvisioning(useEthBypass: Boolean = true): HttpResponse {
        if (useEthBypass) {
            // Attempt 1: WITS eth query
            val witsEth = buildWitsQuery(opTypeAdd = false, isEth = true)
            val r1 = httpsLocal("GET", "/?$witsEth", emptyMap())
            if (r1.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return r1
            }

            // Attempt 2: JUIC eth query
            val juicEth = buildJuicQuery(opTypeAdd = false, isEth = true)
            val r2 = httpsLocal("GET", "/?$juicEth", emptyMap())
            if (r2.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return r2
            }
        }

        // Fallback: check if already whitelisted via wifi query
        val wifiQuery = buildWitsQuery(opTypeAdd = false, isEth = false)
        val rWifi = httpsLocal("GET", "/?$wifiQuery", emptyMap())
        if (rWifi.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
            return rWifi
        }
        val juicWifi = buildJuicQuery(opTypeAdd = false, isEth = false)
        return httpsLocal("GET", "/?$juicWifi", emptyMap())
    }

    /**
     * Initiates the OTP registration request against the local gateway HTTPS port.
     * Tries the native JioJoin / Juice client format (client_vendor=JUIC) on port 8443 and 7443 first,
     * followed by legacy WITS format on 8443 and 7443.
     * Extracts and persists any session cookie (e.g. WITRCSeConfigCookie) returned by the router.
     */
    fun requestOtp(): HttpResponse {
        cookie = null

        // 1. Try JUIC query on 8443 matching jfc_configure.py (Host: jiofiber.local.html)
        val juicQuery = buildJuicQuery(opTypeAdd = true, isEth = false)
        val plainHeaders = mapOf("Host" to "jiofiber.local.html")
        val rJuic = try {
            val r = httpsLocal("GET", "/?$juicQuery&", plainHeaders, port = 8443)
            extractAndSaveCookie(r)
            r
        } catch (_: Exception) { null }

        if (cookie != null && rJuic != null) {
            return rJuic
        }

        // 2. Canonical WITS OTP request on 8443 (Discussion #70 reference query)
        val witsQuery = buildWitsQuery(opTypeAdd = true, isEth = false)
        val rWits = try {
            val r = httpsLocal("GET", "/?$witsQuery", plainHeaders, port = 8443)
            extractAndSaveCookie(r)
            r
        } catch (_: Exception) { null }

        if (cookie != null && rWits != null) {
            return rWits
        }

        // 3. Try with port in Host header
        val portHostHeaders = mapOf("Host" to "jiofiber.local.html:8443")
        val rWitsPort = try {
            val r = httpsLocal("GET", "/?$witsQuery", portHostHeaders, port = 8443)
            extractAndSaveCookie(r)
            r
        } catch (_: Exception) { null }

        if (cookie != null && rWitsPort != null) {
            return rWitsPort
        }

        // 4. Try on port 7443
        val r7443 = try {
            val r = httpsLocal("GET", "/?$juicQuery&", plainHeaders, port = 7443)
            extractAndSaveCookie(r)
            r
        } catch (_: Exception) { null }

        if (cookie != null && r7443 != null) {
            return r7443
        }

        return rJuic ?: rWits ?: rWitsPort ?: r7443 ?: httpsLocal("GET", "/?$witsQuery", emptyMap(), port = 8443)
    }

    private fun extractAndSaveCookie(response: HttpResponse) {
        val extractedCookies = mutableMapOf<String, String>()

        // 1. Scan rawHeaderLines for Set-Cookie: ...
        for (line in response.rawHeaderLines) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                val name = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                if (name.equals("Set-Cookie", ignoreCase = true)) {
                    parseCookieString(value, extractedCookies)
                }
            }
        }

        // 2. Also check headers["set-cookie"]
        response.headers["set-cookie"]?.let {
            parseCookieString(it, extractedCookies)
        }

        // 3. Fallback regex across raw header lines & response body
        val allText = response.rawHeaderLines.joinToString("\n") + "\n" + response.body
        val witMatch = Regex("""WITRCSeConfigCookie=([^;\r\n\s",]+)""", RegexOption.IGNORE_CASE).find(allText)
        if (witMatch != null) {
            extractedCookies["WITRCSeConfigCookie"] = witMatch.groupValues[1]
        }

        val sessionMatch = Regex("""(?:session_id|sessionid|jsessionid)=([^;\r\n\s",]+)""", RegexOption.IGNORE_CASE).find(allText)
        if (sessionMatch != null && !extractedCookies.containsKey("WITRCSeConfigCookie")) {
            extractedCookies["session"] = sessionMatch.groupValues[1]
        }

        if (extractedCookies.isNotEmpty()) {
            cookie = extractedCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }

    private fun parseCookieString(raw: String, target: MutableMap<String, String>) {
        val parts = raw.split(';')
        for (part in parts) {
            val trimmed = part.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx > 0) {
                val name = trimmed.substring(0, eqIdx).trim()
                val value = trimmed.substring(eqIdx + 1).trim()
                val lower = name.lowercase()
                if (lower !in setOf("path", "domain", "expires", "max-age", "samesite", "secure", "httponly", "version")) {
                    target[name] = value
                }
            }
        }
    }

    /**
     * Verifies the OTP sent to user's mobile.
     * Sends the captured session cookie.
     * If verification succeeds (HTTP 200) but response does not contain the SIP configuration XML directly,
     * it automatically triggers the follow-up provisioning query (ims_request add_req=False) to fetch the XML,
     * matching the two-step registration flow of JioJoin and jfc_configure.py.
     */
    fun verifyOtp(otp: String): HttpResponse {
        require(otp.matches(Regex("""\d{4,8}"""))) { "OTP must be numeric" }

        val headers = linkedMapOf<String, String>(
            "Host" to "jiofiber.local.html",
            "User-Agent" to "RCSAndrd-5.3",
            "Accept" to "*/*"
        )
        val curCookie = cookie
        if (!curCookie.isNullOrBlank()) {
            headers["Cookie"] = curCookie
        }

        var verifyResp: HttpResponse? = null

        // Attempt 1: Standard verify on 8443: GET /?OTP=<otp>
        try {
            val r8443 = httpsLocal("GET", "/?OTP=$otp", headers, port = 8443)
            verifyResp = r8443
            if (r8443.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return r8443
            }
        } catch (_: Exception) {}

        // Attempt 2: Verify with mac_address query param: GET /?OTP=<otp>&mac_address=<mac>
        try {
            val rMac = httpsLocal("GET", "/?OTP=$otp&mac_address=$clientMac", headers, port = 8443)
            if (verifyResp == null || rMac.status == 200) {
                verifyResp = rMac
            }
            if (rMac.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return rMac
            }
        } catch (_: Exception) {}

        // Attempt 3: Verify on 7443 (JioJoin port)
        try {
            val r7443 = httpsLocal("GET", "/?OTP=$otp", headers, port = 7443)
            if (verifyResp == null || r7443.status == 200) {
                verifyResp = r7443
            }
            if (r7443.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return r7443
            }
        } catch (_: Exception) {}

        val finalVerify = verifyResp ?: httpsLocal("GET", "/?OTP=$otp", headers, port = 8443)

        // If OTP verification succeeded with HTTP 200, the device MAC has been whitelisted on the router!
        // In JioJoin and jfc_configure.py, the router returns HTTP 200 (without XML body).
        // The SIP provisioning XML is then retrieved by requesting ims_request(add_req=False)!
        if (finalVerify.status == 200 && !finalVerify.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
            val provWifi = checkDirectProvisioning(useEthBypass = false)
            if (provWifi.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return provWifi
            }
            val provEth = checkDirectProvisioning(useEthBypass = true)
            if (provEth.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                return provEth
            }
        }

        return finalVerify
    }

    private fun httpPlain(method: String, path: String): HttpResponse {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(gatewayIp, 8080), 4000)
            socket.soTimeout = 5000
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $gatewayIp:8080\r\n")
                append("User-Agent: JSEAndrd-1.0\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
            return readHttp(socket)
        }
    }

    private fun httpsLocal(
        method: String,
        path: String,
        extra: Map<String, String>,
        port: Int? = null
    ): HttpResponse {
        val ports = if (port != null) listOf(port) else listOf(8443, 7443)
        var lastException: Exception? = null

        for (p in ports) {
            try {
                val socketFactory = insecureLocalSslFactory()
                val socket = socketFactory.createSocket() as SSLSocket
                socket.use { s ->
                    s.connect(InetSocketAddress(gatewayIp, p), 6000)
                    val params = s.sslParameters
                    params.serverNames = listOf(javax.net.ssl.SNIHostName("jiofiber.local.html"))
                    s.sslParameters = params
                    s.soTimeout = 8000
                    s.startHandshake()
                    val hostHeader = extra["Host"] ?: (if (p == 443) "jiofiber.local.html" else "jiofiber.local.html:$p")
                    val req = buildString {
                        append("$method $path HTTP/1.1\r\n")
                        append("Host: $hostHeader\r\n")
                        if (!extra.containsKey("User-Agent")) {
                            append("User-Agent: RCSAndrd-5.3\r\n")
                        }
                        if (!extra.containsKey("Accept")) {
                            append("Accept: */*\r\n")
                        }
                        append("Connection: close\r\n")
                        extra.forEach { (k, v) ->
                            if (!k.equals("Host", ignoreCase = true) && !k.equals("Connection", ignoreCase = true)) {
                                append("$k: $v\r\n")
                            }
                        }
                        append("\r\n")
                    }
                    s.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                    return readHttp(s)
                }
            } catch (e: Exception) {
                lastException = e
            }
        }
        throw (lastException ?: RuntimeException("Failed to connect to gateway HTTPS"))
    }

    private fun readHttp(socket: Socket): HttpResponse {
        val inStream = socket.getInputStream()
        val rawBuffer = java.io.ByteArrayOutputStream()
        val temp = ByteArray(4096)

        var headerEnd = -1
        var delimLen = 0

        while (true) {
            val n = inStream.read(temp)
            if (n < 0) break
            rawBuffer.write(temp, 0, n)

            val currentBytes = rawBuffer.toByteArray()
            if (headerEnd == -1) {
                val found = findHeaderDelimiter(currentBytes)
                if (found != null) {
                    headerEnd = found.first
                    delimLen = found.second
                }
            }

            if (headerEnd != -1) {
                val headerText = String(currentBytes, 0, headerEnd, Charsets.UTF_8)
                val cl = extractContentLength(headerText)
                if (cl != null) {
                    val bodyStart = headerEnd + delimLen
                    val bodyRead = currentBytes.size - bodyStart
                    if (bodyRead >= cl) {
                        break
                    }
                }
            }
        }

        val allBytes = rawBuffer.toByteArray()
        val actualHeaderEnd = if (headerEnd != -1) headerEnd else allBytes.size
        val actualDelimLen = if (headerEnd != -1) delimLen else 0

        val headerText = String(allBytes, 0, actualHeaderEnd, Charsets.UTF_8)
        // Normalize line breaks: embedded router firmware (JUICEJFV-1.5.4) emits \r\r\n which prematurely truncated BufferedReader
        val normalized = headerText.replace("\r\r\n", "\n").replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

        val statusLine = lines.firstOrNull() ?: error("Empty HTTP response")
        val status = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: -1

        val headers = linkedMapOf<String, String>()
        val rawHeaderLines = mutableListOf<String>()
        val setCookieLines = mutableListOf<String>()

        for (i in 1 until lines.size) {
            val line = lines[i]
            rawHeaderLines.add(line)
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                if (key == "set-cookie") {
                    setCookieLines.add(value)
                }
                if (!headers.containsKey(key)) {
                    headers[key] = value
                } else if (key == "set-cookie") {
                    headers[key] = headers[key] + "; " + value
                }
            }
        }

        if (setCookieLines.isNotEmpty() && !headers.containsKey("set-cookie")) {
            headers["set-cookie"] = setCookieLines.joinToString("; ")
        }

        val bodyStart = actualHeaderEnd + actualDelimLen
        val cl = headers["content-length"]?.toIntOrNull()
        val bodyBytes = if (bodyStart < allBytes.size) {
            if (cl != null && cl >= 0 && (bodyStart + cl) <= allBytes.size) {
                allBytes.copyOfRange(bodyStart, bodyStart + cl)
            } else {
                allBytes.copyOfRange(bodyStart, allBytes.size)
            }
        } else {
            ByteArray(0)
        }

        val body = String(bodyBytes, Charsets.UTF_8)
        return HttpResponse(status, headers, rawHeaderLines, body)
    }

    private fun findHeaderDelimiter(bytes: ByteArray): Pair<Int, Int>? {
        val cr = '\r'.code.toByte()
        val lf = '\n'.code.toByte()
        for (i in 0 until bytes.size - 1) {
            // \r\r\n\r\r\n (6 bytes)
            if (i + 5 < bytes.size && bytes[i] == cr && bytes[i+1] == cr && bytes[i+2] == lf && bytes[i+3] == cr && bytes[i+4] == cr && bytes[i+5] == lf) {
                return Pair(i, 6)
            }
            // \r\n\r\n (4 bytes)
            if (i + 3 < bytes.size && bytes[i] == cr && bytes[i+1] == lf && bytes[i+2] == cr && bytes[i+3] == lf) {
                return Pair(i, 4)
            }
            // \n\n (2 bytes)
            if (bytes[i] == lf && bytes[i+1] == lf) {
                return Pair(i, 2)
            }
        }
        return null
    }

    private fun extractContentLength(headerText: String): Int? {
        val match = Regex("""(?:Content-Length):\s*(\d+)""", RegexOption.IGNORE_CASE).find(headerText)
        return match?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun insecureLocalSslFactory(): SSLSocketFactory {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        return ctx.socketFactory
    }
}
