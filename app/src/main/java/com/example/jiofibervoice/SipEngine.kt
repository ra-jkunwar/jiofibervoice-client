package com.example.jiofibervoice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class SipEngine(private val context: Context) {

    companion object {
        private const val TAG = "SipEngine"
        // User agent string exactly matching JioJoin / Discussion #70 SIP captures
        private const val USER_AGENT = "itsyourap/android RCSAndrd/1.2.4 JUICEJSE/1.4.2.11"

        /**
         * Normalizes dialed numbers for Jio IMS.
         * Fixed voice on Jio IMS expects Indian mobile numbers to start with 0 (e.g. 09876543210).
         */
        fun normalizeDialNumber(raw: String): String {
            val digits = raw.trim().replace(Regex("""[^\d+]"""), "")
            val withoutPlus = digits.removePrefix("+")
            return when {
                // Indian number with country code 91: e.g. 919876543210 (12 digits) -> 09876543210
                withoutPlus.startsWith("91") && withoutPlus.length == 12 -> "0" + withoutPlus.drop(2)
                // 10-digit mobile or local number: e.g. 9876543210 -> 09876543210
                withoutPlus.length == 10 -> "0$withoutPlus"
                // Already starts with 0: e.g. 09876543210 or 022... -> keep as is
                withoutPlus.startsWith("0") -> withoutPlus
                // Short codes e.g. 100, 198 -> keep as is
                withoutPlus.length in 3..5 -> withoutPlus
                else -> "0$withoutPlus"
            }
        }

        fun formatUuid(uuid: String): String {
            val trimmed = uuid.trim().removeSurrounding("<", ">").removePrefix("urn:uuid:").removePrefix("urn:UUID:")
            return if (trimmed.matches(Regex("""[0-9a-fA-F\-]{36}"""))) {
                trimmed
            } else {
                "00000000-0000-1000-8000-AABBCCDDEEFF"
            }
        }
    }


    enum class RegistrationState {
        UNREGISTERED,
        REGISTERING,
        REGISTERED,
        FAILED
    }

    enum class CallState {
        IDLE,
        CALLING,
        RINGING,
        CONNECTED,
        ENDED
    }

    interface SipEventListener {
        fun onRegistrationStateChanged(state: RegistrationState, message: String)
        fun onCallStateChanged(state: CallState, remoteNumber: String, message: String)
        fun onIncomingCall(callerNumber: String)
        fun onSipLog(log: String)
        fun onConferenceStateChanged(
            hasSecondary: Boolean,
            secondaryNumber: String,
            secondaryState: CallState,
            isConference: Boolean,
            activeLine: Int
        ) {}
    }

    private data class SecondaryCallLeg(
        var callId: String = "",
        var target: String = "",
        var fromTag: String = "",
        var toTag: String = "",
        var toHeader: String = "",
        var routeSet: List<String> = emptyList(),
        var cseq: Long = 1L,
        var inviteBranch: String = "",
        var remoteContact: String = "",
        var localRtpPort: Int = 0,
        var remoteRtpPort: Int = 0,
        var remoteRtpHost: String = "",
        var remotePayload: Int = RtpAudioEngine.PAYLOAD_AMR_WB_BE,
        var isOctetAligned: Boolean = false,
        var state: CallState = CallState.IDLE,
        var authAttempted: Boolean = false
    )

    var listener: SipEventListener? = null
    val rtpEngine = RtpAudioEngine(context)
    private val secondaryRtpEngine = RtpAudioEngine(context).apply { manageAudioMode = false }
    private val secondaryLeg = SecondaryCallLeg()
    @Volatile var isConferenceActive: Boolean = false
        private set
    @Volatile var activeLineIndex: Int = 0 // 0 = primary, 1 = secondary
        private set
    @Volatile var isCallHeld: Boolean = false
        private set
    private var primaryHeldBeforeMerge: Boolean = false
    private var secondaryHeldBeforeMerge: Boolean = false

    private var regAuthAttempted = false
    private var regTimeoutRunnable: Runnable? = null
    private var pendingCallTarget: String? = null
    private var pendingCallExpireMs: Long = 0L
    private var last403RetryMs: Long = 0L
    private var lastBoundLocalIp: String = ""
    private var lastRegisterSuccessMs: Long = 0L

    var registrationState = RegistrationState.UNREGISTERED
        private set
    var callState = CallState.IDLE
        private set

    private var sslSocket: SSLSocket? = null
    private var socketIn: InputStream? = null
    private var socketOut: OutputStream? = null
    private var readerThread: Thread? = null
    private val isRunning = AtomicBoolean(false)

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentConfig: SipConfig? = null

    // Registration state
    private var regCallId = randomHex(32)
    private var regFromTag = randomHex(16)
    private var regCSeq = 1L
    private var reRegRunnable: Runnable? = null
    private var keepAliveRunnable: Runnable? = null

    // Active call state
    var activeCallId = ""
        private set
    var activeCallTarget = ""
        private set
    private var activeCallFromTag = ""
    private var activeCallToTag = ""
    private var activeCallToHeader = ""
    private var activeCallRouteSet = listOf<String>()
    private var activeCallCSeq = 1L
    private var activeInviteBranch = ""
    private var activeRemoteContact = ""
    private var activeLocalRtpPort = 52000
    private var activeRemoteRtpPort = 0
    private var activeRemoteRtpHost = ""
    private var activeRemotePayload = RtpAudioEngine.PAYLOAD_AMR_WB_BE
    private var activeIsOctetAligned = false
    private var incomingInviteMsg: SipMessage? = null
    private var lastInviteCleanUri = false
    private var isInviteRetry = false

    private var reconnectAttempt = 0
    private var reconnectRunnable: Runnable? = null
    private var lastSocketActivityMs = System.currentTimeMillis()
    private val isReconnecting = AtomicBoolean(false)

    private var toneGenerator: ToneGenerator? = null

    fun start(config: SipConfig) {
        currentConfig = config
        stopConnection()
        isRunning.set(true)
        reconnectAttempt = 0
        last403RetryMs = 0L

        Thread({
            try {
                connectTls(config)
                sendRegister(config)
            } catch (e: Exception) {
                Log.e(TAG, "Connection failed: ${e.message}", e)
                postRegState(RegistrationState.FAILED, "Connection error: ${e.message}")
                if (isRunning.get()) {
                    scheduleReconnect()
                }
            }
        }, "SipConnectThread").start()
    }

    /**
     * Forces a fresh TLS socket and SIP registration without clearing stored credentials or cache.
     * Safe to call on app resume, Wi-Fi reconnect, IP changes, or manual retry.
     */
    fun forceReconnect(reason: String = "Manual/network reconnect") {
        val config = currentConfig ?: SipConfig.loadFromPrefs(context) ?: return
        currentConfig = config
        if (callState in listOf(CallState.CALLING, CallState.RINGING, CallState.CONNECTED)) {
            log("Skipping forceReconnect while call is active ($callState)")
            return
        }
        if (!isReconnecting.compareAndSet(false, true)) {
            log("Reconnect already in progress, ignoring duplicate trigger ($reason)")
            return
        }

        log("Forcing fresh SIP session ($reason)...")
        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        regTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        reRegRunnable?.let { mainHandler.removeCallbacks(it) }
        keepAliveRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectAttempt = 0
        isRunning.set(true)

        Thread({
            try {
                closeSocketOnly()
                try { readerThread?.interrupt() } catch (_: Exception) {}
                readerThread = null
                connectTls(config)
                sendRegister(config)
            } catch (e: Exception) {
                Log.e(TAG, "forceReconnect failed: ${e.message}", e)
                postRegState(RegistrationState.FAILED, "Reconnect failed: ${e.message}")
                if (isRunning.get()) {
                    scheduleReconnect()
                }
            } finally {
                isReconnecting.set(false)
            }
        }, "SipForceReconnectThread").start()
    }

    /**
     * Checks if the active SIP registration is alive and connected. If stale/offline/IP-changed,
     * initiates an immediate non-destructive reconnect.
     */
    fun ensureConnected(config: SipConfig, currentLocalIp: String? = null) {
        currentConfig = config
        val socketDead = sslSocket == null || sslSocket!!.isClosed || !sslSocket!!.isConnected
        val ipChanged = !currentLocalIp.isNullOrBlank() && lastBoundLocalIp.isNotBlank() && currentLocalIp != lastBoundLocalIp
        val silentTooLong = (System.currentTimeMillis() - lastSocketActivityMs) > 65000L
        val stuckRegistering = registrationState == RegistrationState.REGISTERING &&
            (System.currentTimeMillis() - lastSocketActivityMs) > 15000L

        if (socketDead || ipChanged || silentTooLong || stuckRegistering ||
            registrationState == RegistrationState.UNREGISTERED ||
            registrationState == RegistrationState.FAILED
        ) {
            val why = when {
                ipChanged -> "Local IP changed ($lastBoundLocalIp -> $currentLocalIp)"
                socketDead -> "TLS socket closed"
                silentTooLong -> "Socket idle >65s"
                stuckRegistering -> "REGISTER timed out"
                else -> "State was $registrationState"
            }
            forceReconnect(why)
        }
    }

    /**
     * Queues an outgoing call if not yet registered and immediately initiates reconnect,
     * dispatching the INVITE automatically once 200 OK REGISTER arrives.
     */
    fun ensureConnectedAndCall(config: SipConfig, targetNumber: String) {
        currentConfig = config
        val socketAlive = sslSocket != null && !sslSocket!!.isClosed && sslSocket!!.isConnected
        if (registrationState == RegistrationState.REGISTERED && socketAlive) {
            makeCall(targetNumber)
            return
        }

        val normalized = normalizeDialNumber(targetNumber)
        pendingCallTarget = normalized
        pendingCallExpireMs = System.currentTimeMillis() + 12000L
        postCallState(CallState.CALLING, normalized, "Reconnecting before dialing...")
        forceReconnect("Pending outgoing call to $normalized")
    }

    private fun connectTls(config: SipConfig) {
        log("Connecting TLS to ${config.proxyHost}:${config.proxyPort}...")
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val sslCtx = SSLContext.getInstance("TLS")
        sslCtx.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())

        val s = sslCtx.socketFactory.createSocket() as SSLSocket
        s.connect(InetSocketAddress(config.proxyHost, config.proxyPort), 7000)
        val params = s.sslParameters
        params.serverNames = listOf(javax.net.ssl.SNIHostName("jiofiber.local.html"))
        s.sslParameters = params
        s.soTimeout = 0 // Blocking read on background thread
        s.startHandshake()

        sslSocket = s
        socketIn = s.inputStream
        socketOut = s.outputStream
        lastSocketActivityMs = System.currentTimeMillis()
        lastBoundLocalIp = s.localAddress?.hostAddress ?: ""
        reconnectAttempt = 0

        // Fresh SIP registration dialog on every new TLS socket so Jio IMS cleanly replaces stale bindings
        regCallId = randomHex(32)
        regFromTag = randomHex(16)
        regCSeq = 1L
        regAuthAttempted = false

        log("TLS Handshake completed successfully. Local endpoint: $lastBoundLocalIp:${s.localPort}")
        startReaderLoop()
        startKeepAlive()
    }

    private fun startReaderLoop() {
        readerThread = Thread({
            val buffer = ByteArray(8192)
            var accumulated = ""

            while (isRunning.get()) {
                val input = socketIn ?: break
                try {
                    val read = input.read(buffer)
                    if (read <= 0) {
                        log("TLS connection closed by peer")
                        break
                    }
                    lastSocketActivityMs = System.currentTimeMillis()
                    accumulated += String(buffer, 0, read, Charsets.UTF_8)

                    while (true) {
                        // RFC 3261 Section 7.5 / RFC 5626: Discard leading CRLF keep-alives
                        while (accumulated.startsWith("\r\n")) {
                            accumulated = accumulated.substring(2)
                        }
                        while (accumulated.startsWith("\n")) {
                            accumulated = accumulated.substring(1)
                        }

                        val headerEnd = accumulated.indexOf("\r\n\r\n")
                        if (headerEnd == -1) break

                        val headerPart = accumulated.substring(0, headerEnd)
                        val contentLengthMatch = Regex("""(?:Content-Length|l):\s*(\d+)""", RegexOption.IGNORE_CASE).find(headerPart)
                        val contentLength = contentLengthMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0

                        val totalMsgLen = headerEnd + 4 + contentLength
                        if (accumulated.length < totalMsgLen) {
                            break
                        }

                        val rawMsg = accumulated.substring(0, totalMsgLen)
                        accumulated = accumulated.substring(totalMsgLen)

                        val msg = SipMessage.parse(rawMsg)
                        if (msg.startLine.isNotEmpty()) {
                            handleIncomingMessage(msg)
                        }
                    }
                } catch (e: Exception) {
                    if (isRunning.get()) {
                        log("Reader error: ${e.message}")
                    }
                    break
                }
            }

            if (isRunning.get()) {
                postRegState(RegistrationState.UNREGISTERED, "Connection disconnected, reconnecting...")
                scheduleReconnect()
            }
        }, "SipReaderThread").apply { start() }
    }

    private fun scheduleReconnect() {
        if (!isRunning.get()) return
        val config = currentConfig ?: return

        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectAttempt++
        val delayMs = minOf(2000L * (1 shl minOf(reconnectAttempt - 1, 4)), 30000L)
        log("Scheduling auto-reconnect attempt #$reconnectAttempt in ${delayMs / 1000}s...")

        reconnectRunnable = Runnable {
            if (!isRunning.get()) return@Runnable
            Thread({
                try {
                    closeSocketOnly()
                    connectTls(config)
                    sendRegister(config)
                } catch (e: Exception) {
                    log("Auto-reconnect attempt #$reconnectAttempt failed: ${e.message}")
                    if (isRunning.get()) {
                        scheduleReconnect()
                    }
                }
            }, "SipReconnectThread").start()
        }
        mainHandler.postDelayed(reconnectRunnable!!, delayMs)
    }

    private fun closeSocketOnly() {
        try {
            socketIn?.close()
        } catch (_: Exception) {}
        try {
            socketOut?.close()
        } catch (_: Exception) {}
        try {
            sslSocket?.close()
        } catch (_: Exception) {}
        sslSocket = null
        socketIn = null
        socketOut = null
    }

    private fun handleIncomingMessage(msg: SipMessage) {
        val reason = msg.header("Reason") ?: msg.header("Warning") ?: ""
        val extra = if (reason.isNotEmpty()) " [$reason]" else ""
        log("<<< RX:\n${msg.startLine}\nCall-ID: ${msg.callId} CSeq: ${msg.cseq}$extra")

        if (msg.isResponse) {
            handleResponse(msg)
        } else {
            handleRequest(msg)
        }
    }

    private fun handleResponse(msg: SipMessage) {
        val cseqMethod = msg.cseqMethod
        val code = msg.statusCode

        // Route secondary conference leg responses separately
        if (secondaryLeg.callId.isNotEmpty() && msg.callId == secondaryLeg.callId) {
            handleSecondaryResponse(msg)
            return
        }

        when (cseqMethod) {
            "REGISTER" -> handleRegisterResponse(msg)
            "INVITE" -> handleInviteResponse(msg)
            "PRACK" -> {
                log("PRACK response received ($code)")
            }
            "BYE", "CANCEL" -> {
                log("Received $code for $cseqMethod")
            }
            "OPTIONS" -> {
                log("OPTIONS keepalive acknowledged ($code)")
            }
        }
    }

    private fun handleSecondaryResponse(msg: SipMessage) {
        val config = currentConfig ?: return
        if (msg.cseqMethod != "INVITE") return
        when (msg.statusCode) {
            100 -> {
                secondaryLeg.state = CallState.CALLING
                notifyConferenceState()
            }
            180, 183 -> {
                secondaryLeg.state = CallState.RINGING
                if (!msg.toTag.isNullOrBlank()) secondaryLeg.toTag = msg.toTag!!
                if (msg.to.isNotBlank()) secondaryLeg.toHeader = msg.to
                if (msg.recordRouteList.isNotEmpty()) secondaryLeg.routeSet = msg.recordRouteList.reversed()
                msg.contact?.let { secondaryLeg.remoteContact = it.substringAfter('<').substringBefore('>') }
                notifyConferenceState()
            }
            200 -> {
                if (!msg.toTag.isNullOrBlank()) secondaryLeg.toTag = msg.toTag!!
                if (msg.to.isNotBlank()) secondaryLeg.toHeader = msg.to
                if (msg.recordRouteList.isNotEmpty()) secondaryLeg.routeSet = msg.recordRouteList.reversed()
                secondaryLeg.remoteContact = msg.contact?.substringAfter('<')?.substringBefore('>')
                    ?: "sip:${secondaryLeg.target}@${config.realm}"

                val remotePort = msg.sdpAudioPort ?: secondaryLeg.remoteRtpPort
                val remoteIp = msg.sdpAudioIp ?: (if (secondaryLeg.remoteRtpHost.isNotEmpty()) secondaryLeg.remoteRtpHost else config.proxyHost)
                val payload = msg.sdpAudioPayload ?: secondaryLeg.remotePayload
                val isOctet = msg.isPayloadOctetAligned(payload)
                secondaryLeg.remoteRtpPort = remotePort
                secondaryLeg.remoteRtpHost = remoteIp
                secondaryLeg.remotePayload = payload
                secondaryLeg.isOctetAligned = isOctet

                sendSecondaryAck(config, msg)
                if (remotePort > 0) {
                    secondaryRtpEngine.updateRemoteEndpoint(secondaryLeg.localRtpPort, remoteIp, remotePort, payload, isOctet)
                }
                secondaryLeg.state = CallState.CONNECTED
                activeLineIndex = 1
                notifyConferenceState()
                log("Secondary call leg connected: ${secondaryLeg.target}")
            }
            401, 407 -> {
                val authHeader = msg.header("Proxy-Authenticate") ?: msg.header("WWW-Authenticate")
                if (authHeader != null && !secondaryLeg.authAttempted) {
                    secondaryLeg.authAttempted = true
                    sendSecondaryAck(config, msg)
                    secondaryLeg.cseq++
                    val uri = "sip:${secondaryLeg.target}@${config.realm}"
                    val authVal = authHeaderValue(config, "INVITE", uri, authHeader)
                    sendSecondaryInvite(config, secondaryLeg.target, authVal, msg.statusCode == 407)
                } else {
                    log("Secondary call auth failed (${msg.statusCode})")
                    clearSecondaryLeg()
                }
            }
            else -> {
                sendSecondaryAck(config, msg)
                log("Secondary call ended: ${msg.statusCode} ${msg.reasonPhrase}")
                clearSecondaryLeg()
            }
        }
    }

    private fun handleRegisterResponse(msg: SipMessage) {
        val config = currentConfig ?: return
        regTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }

        when (msg.statusCode) {
            200 -> {
                reconnectAttempt = 0
                regAuthAttempted = false
                lastRegisterSuccessMs = System.currentTimeMillis()
                last403RetryMs = 0L
                postRegState(RegistrationState.REGISTERED, "Registered successfully as +${config.cleanUsername}")

                val expiresSec = extractExpiresSeconds(msg) ?: 300
                scheduleReRegistration(expiresSec)

                // Dispatch queued outgoing call if user tapped Call while reconnecting
                val queued = pendingCallTarget
                if (!queued.isNullOrBlank()) {
                    pendingCallTarget = null
                    if (System.currentTimeMillis() <= pendingCallExpireMs) {
                        log("Registration ready — dispatching queued call to $queued")
                        mainHandler.post { makeCall(queued) }
                    }
                }
            }
            401 -> {
                val wwwAuth = msg.header("WWW-Authenticate")
                val isStale = wwwAuth?.contains("stale=true", ignoreCase = true) == true
                if (wwwAuth != null && (!regAuthAttempted || isStale)) {
                    regAuthAttempted = true
                    log(if (isStale) "Nonce stale — refreshing REGISTER auth..." else "Authenticating REGISTER with gateway...")
                    regCSeq++
                    sendRegister(config, authHeaderValue(config, "REGISTER", "sip:${config.realm}", wwwAuth))
                } else {
                    regAuthAttempted = false
                    postRegState(RegistrationState.FAILED, "Authentication rejected (401). Retrying...")
                    scheduleReconnect()
                }
            }
            403 -> {
                val now = System.currentTimeMillis()
                if (now - last403RetryMs > 60000L) {
                    last403RetryMs = now
                    postRegState(RegistrationState.FAILED, "Gateway rejected session (403) — retrying with fresh session...")
                    mainHandler.postDelayed({
                        if (isRunning.get()) forceReconnect("Retry after 403")
                    }, 15000L)
                } else {
                    postRegState(RegistrationState.FAILED, "Forbidden (403): Device not whitelisted. Re-pair with OTP in Settings.")
                }
            }
            else -> {
                postRegState(RegistrationState.FAILED, "Registration error: ${msg.statusCode} ${msg.reasonPhrase}")
                scheduleReconnect()
            }
        }
    }

    private fun extractExpiresSeconds(msg: SipMessage): Int? {
        msg.header("Expires")?.trim()?.toIntOrNull()?.let { return it }
        val contact = msg.header("Contact") ?: return null
        val match = Regex("""expires\s*=\s*(\d+)""", RegexOption.IGNORE_CASE).find(contact)
        return match?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun handleInviteResponse(msg: SipMessage) {
        val config = currentConfig ?: return
        when (msg.statusCode) {
            100 -> {
                postCallState(CallState.CALLING, activeCallTarget, "Calling...")
            }
            180, 183 -> {
                postCallState(CallState.RINGING, activeCallTarget, "Ringing...")
                startRingbackTone()

                val toTag = msg.toTag
                if (!toTag.isNullOrBlank()) activeCallToTag = toTag
                if (msg.to.isNotBlank()) activeCallToHeader = msg.to

                if (msg.recordRouteList.isNotEmpty()) {
                    activeCallRouteSet = msg.recordRouteList.reversed()
                }

                val contact = msg.contact
                if (!contact.isNullOrBlank()) {
                    activeRemoteContact = contact.substringAfter('<').substringBefore('>')
                }

                if (msg.statusCode == 183 && msg.body.isNotEmpty() && msg.body.contains("m=audio")) {
                    val rtpPort = msg.sdpAudioPort ?: 0
                    val rtpIp = msg.sdpAudioIp ?: config.proxyHost
                    val payload = msg.sdpAudioPayload ?: RtpAudioEngine.PAYLOAD_AMR_WB_BE
                    val isOctet = msg.isPayloadOctetAligned(payload)

                    if (rtpPort > 0) {
                        activeRemoteRtpPort = rtpPort
                        activeRemoteRtpHost = rtpIp
                        activeRemotePayload = payload
                        activeIsOctetAligned = isOctet
                        stopRingbackTone()
                        log("Starting early media RTP stream: $rtpIp:$rtpPort (payload=$payload, octetAligned=$isOctet)")
                        rtpEngine.start(activeLocalRtpPort, rtpIp, rtpPort, payload, isOctet)
                    }
                }

                // RFC 3262: If provisional response requests 100rel or contains RSeq, acknowledge with PRACK
                val rseq = msg.rseq
                if (rseq != null || msg.is100relRequired) {
                    sendPrack(config, msg, rseq ?: 1L)
                }
            }
            200 -> {
                stopRingbackTone()
                val toTag = msg.toTag
                if (!toTag.isNullOrBlank()) activeCallToTag = toTag
                if (msg.to.isNotBlank()) activeCallToHeader = msg.to

                if (msg.recordRouteList.isNotEmpty()) {
                    activeCallRouteSet = msg.recordRouteList.reversed()
                }

                val contact = msg.contact ?: "sip:${activeCallTarget}@${config.realm}"
                activeRemoteContact = contact.substringAfter('<').substringBefore('>')

                val remotePort = msg.sdpAudioPort ?: activeRemoteRtpPort
                val remoteIp = msg.sdpAudioIp ?: (if (activeRemoteRtpHost.isNotEmpty()) activeRemoteRtpHost else config.proxyHost)
                val payload = msg.sdpAudioPayload ?: activeRemotePayload
                val isOctet = msg.isPayloadOctetAligned(payload)

                activeRemoteRtpPort = remotePort
                activeRemoteRtpHost = remoteIp
                activeRemotePayload = payload
                activeIsOctetAligned = isOctet

                // Send ACK for 200 OK
                sendAck(config, msg)

                // Start or update RTP audio stream without interrupting if already streaming from 183
                if (remotePort > 0) {
                    log("Connected RTP stream: $remoteIp:$remotePort (payload=$payload, octetAligned=$isOctet)")
                    rtpEngine.updateRemoteEndpoint(activeLocalRtpPort, remoteIp, remotePort, payload, isOctet)
                }

                postCallState(CallState.CONNECTED, activeCallTarget, "Connected")
            }
            401, 407 -> {
                stopRingbackTone()
                val authHeader = msg.header("Proxy-Authenticate") ?: msg.header("WWW-Authenticate")
                if (authHeader != null && activeCallCSeq <= 3) {
                    log("Authenticating INVITE (CSeq $activeCallCSeq with ${if (msg.statusCode == 407) "Proxy-Authenticate" else "WWW-Authenticate"})...")
                    sendAck(config, msg)

                    activeCallCSeq++
                    val uri = if (lastInviteCleanUri) "sip:${activeCallTarget}@${config.realm}" else "sip:${activeCallTarget}@${config.realm};user=phone"
                    val authVal = authHeaderValue(config, "INVITE", uri, authHeader)
                    val isProxy = msg.statusCode == 407
                    sendInvite(config, activeCallTarget, authVal, isProxy, cleanUri = lastInviteCleanUri)
                } else {
                    postCallState(CallState.ENDED, activeCallTarget, "Call failed: ${msg.statusCode} Auth error")
                }
            }
            403 -> {
                stopRingbackTone()
                sendAck(config, msg)
                val reason = msg.header("Reason") ?: msg.header("Warning") ?: ""
                log("INVITE received 403 Forbidden: $reason")
                if (!isInviteRetry) {
                    isInviteRetry = true
                    activeCallCSeq++
                    val altTarget = if (activeCallTarget.startsWith("0") && activeCallTarget.length == 11) {
                        "+91" + activeCallTarget.drop(1)
                    } else if (activeCallTarget.startsWith("+91") && activeCallTarget.length == 13) {
                        "0" + activeCallTarget.drop(3)
                    } else {
                        activeCallTarget
                    }
                    log("Retrying INVITE with target $altTarget;user=phone...")
                    sendInvite(config, altTarget, null, false, cleanUri = false)
                    return
                }
                postCallState(CallState.ENDED, activeCallTarget, "Call ended: 403 Forbidden" + (if (reason.isNotEmpty()) " [$reason]" else ""))
            }
            486 -> {
                stopRingbackTone()
                sendAck(config, msg)
                postCallState(CallState.ENDED, activeCallTarget, "Busy")
            }
            else -> {
                stopRingbackTone()
                sendAck(config, msg)
                postCallState(CallState.ENDED, activeCallTarget, "Call ended: ${msg.statusCode} ${msg.reasonPhrase}")
            }
        }
    }

    private fun handleRequest(msg: SipMessage) {
        val config = currentConfig ?: return
        when (msg.method) {
            "UPDATE" -> {
                handleUpdate(msg)
            }
            "INVITE" -> {
                if (msg.callId == activeCallId && (callState == CallState.RINGING || callState == CallState.CONNECTED)) {
                    // Mid-call re-INVITE
                    handleReInvite(msg)
                } else {
                    // New incoming call
                    handleIncomingInvite(msg)
                }
            }
            "ACK" -> {
                log("ACK received for call")
            }
            "BYE" -> {
                val resp = buildString {
                    append("SIP/2.0 200 OK\r\n")
                    append("Via: ${msg.via}\r\n")
                    append("From: ${msg.from}\r\n")
                    append("To: ${msg.to}\r\n")
                    append("Call-ID: ${msg.callId}\r\n")
                    append("CSeq: ${msg.cseq}\r\n")
                    append("User-Agent: $USER_AGENT\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                sendRaw(resp)
                if (secondaryLeg.callId.isNotEmpty() && msg.callId == secondaryLeg.callId) {
                    log("Secondary conference participant hung up")
                    clearSecondaryLeg()
                } else {
                    rtpEngine.stop()
                    stopRingbackTone()
                    if (secondaryLeg.callId.isNotEmpty()) {
                        // Promote remaining secondary leg to primary smoothly
                        isConferenceActive = false
                        activeLineIndex = 1
                        notifyConferenceState()
                    }
                    postCallState(CallState.ENDED, activeCallTarget, "Call ended by remote")
                }
            }
            "CANCEL" -> {
                val resp = buildString {
                    append("SIP/2.0 200 OK\r\n")
                    append("Via: ${msg.via}\r\n")
                    append("From: ${msg.from}\r\n")
                    append("To: ${msg.to}\r\n")
                    append("Call-ID: ${msg.callId}\r\n")
                    append("CSeq: ${msg.cseq}\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                sendRaw(resp)
                stopRingbackTone()
                postCallState(CallState.ENDED, activeCallTarget, "Call canceled")
            }
            "OPTIONS" -> {
                val resp = buildString {
                    append("SIP/2.0 200 OK\r\n")
                    append("Via: ${msg.via}\r\n")
                    append("From: ${msg.from}\r\n")
                    append("To: ${msg.to}\r\n")
                    append("Call-ID: ${msg.callId}\r\n")
                    append("CSeq: ${msg.cseq}\r\n")
                    append("Allow: INVITE, ACK, CANCEL, OPTIONS, BYE, UPDATE, PRACK\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                sendRaw(resp)
            }
        }
    }

    /**
     * Handles incoming SIP UPDATE request (RFC 3311) sent by Jio during early dialog or active call.
     * Accurately parses SDP offer, updates RTP endpoint, replies 200 OK with SDP answer echoing mode-set.
     */
    private fun handleUpdate(msg: SipMessage) {
        val config = currentConfig ?: return
        log("Handling incoming UPDATE request (CSeq: ${msg.cseq})...")

        var sdpAnswer: String? = null
        if (msg.body.isNotEmpty() && msg.body.contains("m=audio")) {
            val remotePort = msg.sdpAudioPort ?: activeRemoteRtpPort
            val remoteIp = msg.sdpAudioIp ?: (if (activeRemoteRtpHost.isNotEmpty()) activeRemoteRtpHost else config.proxyHost)
            val payload = msg.sdpAudioPayload ?: activeRemotePayload
            val isOctet = msg.isPayloadOctetAligned(payload)

            activeRemoteRtpPort = remotePort
            activeRemoteRtpHost = remoteIp
            activeRemotePayload = payload
            activeIsOctetAligned = isOctet

            if (remotePort > 0) {
                log("UPDATE SDP offer: $remoteIp:$remotePort (payload=$payload, octetAligned=$isOctet)")
                rtpEngine.updateRemoteEndpoint(activeLocalRtpPort, remoteIp, remotePort, payload, isOctet)
            }
            sdpAnswer = buildSdpAnswer(localIp, activeLocalRtpPort, msg)
        }

        val toHeader = if (msg.toTag.isNullOrBlank()) {
            val tag = if (activeCallFromTag.isNotEmpty()) activeCallFromTag else (if (activeCallToTag.isNotEmpty()) activeCallToTag else randomHex(16))
            "${msg.to};tag=$tag"
        } else {
            msg.to
        }

        val resp = buildString {
            append("SIP/2.0 200 OK\r\n")
            append("Via: ${msg.via}\r\n")
            append("From: ${msg.from}\r\n")
            append("To: $toHeader\r\n")
            append("Call-ID: ${msg.callId}\r\n")
            append("CSeq: ${msg.cseq}\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            if (sdpAnswer != null) {
                append("Content-Type: application/sdp\r\n")
                val sdpBytes = sdpAnswer.toByteArray(Charsets.UTF_8)
                append("Content-Length: ${sdpBytes.size}\r\n\r\n")
                append(sdpAnswer)
            } else {
                append("Content-Length: 0\r\n\r\n")
            }
        }
        sendRaw(resp)
        log("Responded 200 OK to UPDATE (active dialog preserved)")
    }

    /**
     * Handles in-dialog re-INVITE (e.g. session refresh or codec renegotiation).
     */
    private fun handleReInvite(msg: SipMessage) {
        val config = currentConfig ?: return
        log("Handling in-dialog re-INVITE (CSeq: ${msg.cseq})...")

        var sdpAnswer: String? = null
        if (msg.body.isNotEmpty() && msg.body.contains("m=audio")) {
            val remotePort = msg.sdpAudioPort ?: activeRemoteRtpPort
            val remoteIp = msg.sdpAudioIp ?: (if (activeRemoteRtpHost.isNotEmpty()) activeRemoteRtpHost else config.proxyHost)
            val payload = msg.sdpAudioPayload ?: activeRemotePayload
            val isOctet = msg.isPayloadOctetAligned(payload)

            activeRemoteRtpPort = remotePort
            activeRemoteRtpHost = remoteIp
            activeRemotePayload = payload
            activeIsOctetAligned = isOctet

            if (remotePort > 0) {
                log("re-INVITE SDP offer: $remoteIp:$remotePort (payload=$payload, octetAligned=$isOctet)")
                rtpEngine.updateRemoteEndpoint(activeLocalRtpPort, remoteIp, remotePort, payload, isOctet)
            }
            sdpAnswer = buildSdpAnswer(localIp, activeLocalRtpPort, msg)
        }

        val toHeader = if (msg.toTag.isNullOrBlank()) {
            val tag = if (activeCallFromTag.isNotEmpty()) activeCallFromTag else (if (activeCallToTag.isNotEmpty()) activeCallToTag else randomHex(16))
            "${msg.to};tag=$tag"
        } else {
            msg.to
        }

        val resp = buildString {
            append("SIP/2.0 200 OK\r\n")
            append("Via: ${msg.via}\r\n")
            append("From: ${msg.from}\r\n")
            append("To: $toHeader\r\n")
            append("Call-ID: ${msg.callId}\r\n")
            append("CSeq: ${msg.cseq}\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            if (sdpAnswer != null) {
                append("Content-Type: application/sdp\r\n")
                val sdpBytes = sdpAnswer.toByteArray(Charsets.UTF_8)
                append("Content-Length: ${sdpBytes.size}\r\n\r\n")
                append(sdpAnswer)
            } else {
                append("Content-Length: 0\r\n\r\n")
            }
        }
        sendRaw(resp)
        log("Responded 200 OK to re-INVITE")
    }

    private fun handleIncomingInvite(msg: SipMessage) {
        val config = currentConfig ?: return
        incomingInviteMsg = msg
        val caller = extractCallerNumber(msg)
        activeCallId = msg.callId
        activeCallTarget = caller
        activeRemoteContact = msg.contact?.substringAfter('<')?.substringBefore('>') ?: ""

        val toTag = randomHex(16)
        activeCallToTag = toTag

        val resp = buildString {
            append("SIP/2.0 180 Ringing\r\n")
            append("Via: ${msg.via}\r\n")
            append("From: ${msg.from}\r\n")
            append("To: ${msg.to};tag=$toTag\r\n")
            append("Call-ID: ${msg.callId}\r\n")
            append("CSeq: ${msg.cseq}\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        sendRaw(resp)

        postCallState(CallState.RINGING, caller, "Incoming call from $caller")
        mainHandler.post { listener?.onIncomingCall(caller) }
    }

    private fun sendRegister(config: SipConfig, authHeader: String? = null) {
        postRegState(RegistrationState.REGISTERING, "Registering SIP account...")
        val branch = "z9hG4bK" + randomHex(16)
        val formattedUuid = formatUuid(config.uuid)

        val sipReq = buildString {
            append("REGISTER sip:${config.realm} SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};branch=$branch;rkeep=180\r\n")
            append("Max-Forwards: 70\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>;+sip.instance=\"<$formattedUuid>\";reg-id=1;+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.mmtel\";video;+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcs.jio.eucr\";+g.gsma.rcs.telephony=\"none\";q=0.5\r\n")
            append("To: <sip:+${config.cleanUsername}@${config.realm}>\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$regFromTag\r\n")
            append("Call-ID: $regCallId\r\n")
            append("CSeq: $regCSeq REGISTER\r\n")
            append("Expires: 86400\r\n")
            append("Allow: INVITE, ACK, CANCEL, OPTIONS, BYE, REFER, NOTIFY, SUBSCRIBE, UPDATE, PRACK, INFO\r\n")
            append("Supported: outbound, path, gruu, replaces, timer, norefersub\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("P-Access-Network-Info: GPON;PSAPId=+${config.cleanUsername}\r\n")
            if (authHeader != null) {
                append("Authorization: $authHeader\r\n")
            } else {
                append("Authorization: Digest username=\"${config.sipAuthId}\",realm=\"${config.realm}\",uri=\"sip:${config.realm}\",nonce=\"\",response=\"\"\r\n")
            }
            append("Content-Length: 0\r\n\r\n")
        }

        if (authHeader == null) {
            regAuthAttempted = false
        }
        sendRaw(sipReq)

        // Watchdog: if gateway silently drops REGISTER without replying in 12s, reset socket & retry
        regTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        regTimeoutRunnable = Runnable {
            if (isRunning.get() && registrationState == RegistrationState.REGISTERING) {
                log("REGISTER response timed out after 12s — reconnecting...")
                closeSocketOnly()
                scheduleReconnect()
            }
        }
        mainHandler.postDelayed(regTimeoutRunnable!!, 12000L)
    }

    fun makeCall(targetNumber: String) {
        val config = currentConfig ?: error("Not registered: configure account first")
        if (registrationState != RegistrationState.REGISTERED) {
            log("Warning: attempting to call while registration state is $registrationState")
        }

        val normalized = normalizeDialNumber(targetNumber)
        activeCallTarget = normalized
        activeCallId = randomHex(32) + "@$localIp"
        activeCallFromTag = randomHex(16)
        activeCallToTag = ""
        activeCallToHeader = ""
        activeCallRouteSet = emptyList()
        activeCallCSeq = 1L
        isInviteRetry = false
        lastInviteCleanUri = true
        activeLocalRtpPort = rtpEngine.allocateLocalPort()

        postCallState(CallState.CALLING, normalized, "Initiating call to $normalized...")
        sendInvite(config, normalized, null, false, cleanUri = true)
    }

    private fun sendInvite(config: SipConfig, targetNumber: String, authHeader: String?, isProxy: Boolean, cleanUri: Boolean = true) {
        lastInviteCleanUri = cleanUri
        activeInviteBranch = "z9hG4bK" + randomHex(16)
        val sdp = buildSdp(localIp, activeLocalRtpPort)
        val formattedUuid = formatUuid(config.uuid)

        val reqUri = if (cleanUri) "sip:${targetNumber}@${config.realm}" else "sip:${targetNumber}@${config.realm};user=phone"
        val toUri = if (cleanUri) "<sip:${targetNumber}@${config.realm}>" else "<sip:${targetNumber}@${config.realm};user=phone>"

        val inviteReq = buildString {
            append("INVITE $reqUri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$activeInviteBranch\r\n")
            append("Max-Forwards: 70\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>;+sip.instance=\"<$formattedUuid>\";reg-id=1;+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.mmtel\";video;+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcs.jio.eucr\";+g.gsma.rcs.telephony=\"none\";q=0.5\r\n")
            append("To: $toUri" + (if (activeCallToTag.isNotEmpty()) ";tag=$activeCallToTag" else "") + "\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$activeCallFromTag\r\n")
            append("Call-ID: $activeCallId\r\n")
            append("CSeq: $activeCallCSeq INVITE\r\n")
            append("Session-Expires: 1800\r\n")
            append("Min-SE: 90\r\n")
            append("Allow: INVITE, ACK, CANCEL, OPTIONS, BYE, REFER, NOTIFY, SUBSCRIBE, UPDATE, PRACK, INFO\r\n")
            append("Supported: outbound, path, gruu, replaces, timer, norefersub, 100rel\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("P-Preferred-Identity: <sip:+${config.cleanUsername}@${config.realm}>\r\n")
            append("P-Access-Network-Info: GPON;PSAPId=+${config.cleanUsername}\r\n")
            if (authHeader != null) {
                if (isProxy) {
                    append("Proxy-Authorization: $authHeader\r\n")
                } else {
                    append("Authorization: $authHeader\r\n")
                }
            }
            append("Content-Type: application/sdp\r\n")
            val sdpBytes = sdp.toByteArray(Charsets.UTF_8)
            append("Content-Length: ${sdpBytes.size}\r\n\r\n")
            append(sdp)
        }

        sendRaw(inviteReq)
    }

    private fun sendAck(config: SipConfig, msg: SipMessage) {
        val branch = if (msg.statusCode == 200) "z9hG4bK" + randomHex(16) else activeInviteBranch
        val targetUri = msg.contact?.substringAfter('<')?.substringBefore('>')
            ?: (if (lastInviteCleanUri) "sip:${activeCallTarget}@${config.realm}" else "sip:${activeCallTarget}@${config.realm};user=phone")
        val ack = buildString {
            append("ACK $targetUri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$branch\r\n")
            activeCallRouteSet.forEach { route ->
                append("Route: $route\r\n")
            }
            append("Max-Forwards: 70\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$activeCallFromTag\r\n")
            append("To: ${msg.to}\r\n")
            append("Call-ID: $activeCallId\r\n")
            append("CSeq: $activeCallCSeq ACK\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        sendRaw(ack)
    }

    private fun sendPrack(config: SipConfig, msg: SipMessage, rseq: Long) {
        val branch = "z9hG4bK" + randomHex(16)
        activeCallCSeq++
        val targetUri = msg.contact?.substringAfter('<')?.substringBefore('>')
            ?: (if (lastInviteCleanUri) "sip:${activeCallTarget}@${config.realm}" else "sip:${activeCallTarget}@${config.realm};user=phone")
        val prack = buildString {
            append("PRACK $targetUri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$branch\r\n")
            activeCallRouteSet.forEach { route ->
                append("Route: $route\r\n")
            }
            append("Max-Forwards: 70\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$activeCallFromTag\r\n")
            append("To: ${msg.to}\r\n")
            append("Call-ID: $activeCallId\r\n")
            append("CSeq: $activeCallCSeq PRACK\r\n")
            append("RAck: $rseq ${msg.cseqNumber} INVITE\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        sendRaw(prack)
    }

    fun answerCall() {
        val msg = incomingInviteMsg ?: return
        val config = currentConfig ?: return
        activeLocalRtpPort = rtpEngine.allocateLocalPort()

        val remoteRtpPort = msg.sdpAudioPort ?: 0
        val remoteRtpIp = msg.sdpAudioIp ?: config.proxyHost
        val payload = msg.sdpAudioPayload ?: RtpAudioEngine.PAYLOAD_AMR_WB_BE
        val isOctet = msg.isPayloadOctetAligned(payload)

        val sdp = buildSdpAnswer(localIp, activeLocalRtpPort, msg)

        val resp = buildString {
            append("SIP/2.0 200 OK\r\n")
            append("Via: ${msg.via}\r\n")
            append("From: ${msg.from}\r\n")
            append("To: ${msg.to};tag=$activeCallToTag\r\n")
            append("Call-ID: ${msg.callId}\r\n")
            append("CSeq: ${msg.cseq}\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Type: application/sdp\r\n")
            val sdpBytes = sdp.toByteArray(Charsets.UTF_8)
            append("Content-Length: ${sdpBytes.size}\r\n\r\n")
            append(sdp)
        }
        sendRaw(resp)

        if (remoteRtpPort > 0) {
            rtpEngine.start(activeLocalRtpPort, remoteRtpIp, remoteRtpPort, payload, isOctet)
        }

        postCallState(CallState.CONNECTED, activeCallTarget, "In Call")
    }

    fun declineCall() {
        val msg = incomingInviteMsg ?: return
        val resp = buildString {
            append("SIP/2.0 486 Busy Here\r\n")
            append("Via: ${msg.via}\r\n")
            append("From: ${msg.from}\r\n")
            append("To: ${msg.to};tag=$activeCallToTag\r\n")
            append("Call-ID: ${msg.callId}\r\n")
            append("CSeq: ${msg.cseq}\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        sendRaw(resp)
        incomingInviteMsg = null
        stopRingbackTone()
        postCallState(CallState.ENDED, activeCallTarget, "Declined")
    }

    fun endCall() {
        stopRingbackTone()
        rtpEngine.stop()
        val config = currentConfig

        if (callState == CallState.CONNECTED && config != null && activeCallId.isNotEmpty()) {
            val branch = "z9hG4bK" + randomHex(16)
            activeCallCSeq++
            val byeTarget = if (activeRemoteContact.isNotEmpty()) activeRemoteContact else (if (lastInviteCleanUri) "sip:${activeCallTarget}@${config.realm}" else "sip:${activeCallTarget}@${config.realm};user=phone")
            val toHdr = if (activeCallToHeader.isNotEmpty()) activeCallToHeader else "<sip:${activeCallTarget}@${config.realm}>;tag=$activeCallToTag"
            val bye = buildString {
                append("BYE $byeTarget SIP/2.0\r\n")
                append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$branch\r\n")
                activeCallRouteSet.forEach { route ->
                    append("Route: $route\r\n")
                }
                append("Max-Forwards: 70\r\n")
                append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$activeCallFromTag\r\n")
                append("To: $toHdr\r\n")
                append("Call-ID: $activeCallId\r\n")
                append("CSeq: $activeCallCSeq BYE\r\n")
                append("User-Agent: $USER_AGENT\r\n")
                append("Content-Length: 0\r\n\r\n")
            }
            sendRaw(bye)
        } else if (callState == CallState.CALLING || callState == CallState.RINGING) {
            if (config != null && activeCallId.isNotEmpty()) {
                val cancelTarget = if (lastInviteCleanUri) "sip:${activeCallTarget}@${config.realm}" else "sip:${activeCallTarget}@${config.realm};user=phone"
                val cancel = buildString {
                    append("CANCEL $cancelTarget SIP/2.0\r\n")
                    append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$activeInviteBranch\r\n")
                    append("Max-Forwards: 70\r\n")
                    append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$activeCallFromTag\r\n")
                    append("To: <sip:${activeCallTarget}@${config.realm}>\r\n")
                    append("Call-ID: $activeCallId\r\n")
                    append("CSeq: $activeCallCSeq CANCEL\r\n")
                    append("User-Agent: $USER_AGENT\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                sendRaw(cancel)
            }
        }

        postCallState(CallState.ENDED, activeCallTarget, "Call ended")
    }

    fun sendDtmf(digit: Char) {
        if (isConferenceActive) {
            rtpEngine.sendDtmf(digit)
            secondaryRtpEngine.sendDtmf(digit)
        } else if (activeLineIndex == 1 && secondaryLeg.state == CallState.CONNECTED) {
            secondaryRtpEngine.sendDtmf(digit)
        } else {
            rtpEngine.sendDtmf(digit)
        }
    }

    /**
     * Proper RFC 3264 SIP Hold / Unhold using in-dialog re-INVITE (a=sendonly / a=sendrecv).
     */
    fun setHold(hold: Boolean) {
        isCallHeld = hold
        rtpEngine.isHeld = hold
        val config = currentConfig ?: return
        if (callState != CallState.CONNECTED || activeCallId.isEmpty()) return
        sendHoldReInvite(config, activeCallId, activeCallTarget, activeCallFromTag, activeCallToHeader, activeRemoteContact, activeCallRouteSet, activeLocalRtpPort, hold, isSecondary = false)
    }

    /**
     * Initiates a 2nd outgoing SIP leg for MicroSIP-style Swap & Conference calling.
     * Places the primary call on hold first via RFC 3264 re-INVITE (sendonly).
     */
    fun addCall(targetNumber: String) {
        val config = currentConfig ?: return
        if (callState != CallState.CONNECTED) {
            log("Cannot add call: primary call is not connected")
            return
        }
        if (secondaryLeg.callId.isNotEmpty() && secondaryLeg.state in listOf(CallState.CALLING, CallState.RINGING, CallState.CONNECTED)) {
            log("Secondary call already active")
            return
        }

        // Hold primary leg cleanly before dialing participant #2
        isCallHeld = true
        rtpEngine.isHeld = true
        sendHoldReInvite(config, activeCallId, activeCallTarget, activeCallFromTag, activeCallToHeader, activeRemoteContact, activeCallRouteSet, activeLocalRtpPort, true, isSecondary = false)

        val normalized = normalizeDialNumber(targetNumber)
        secondaryLeg.callId = randomHex(32) + "@$localIp"
        secondaryLeg.target = normalized
        secondaryLeg.fromTag = randomHex(16)
        secondaryLeg.toTag = ""
        secondaryLeg.toHeader = ""
        secondaryLeg.routeSet = emptyList()
        secondaryLeg.cseq = 1L
        secondaryLeg.remoteContact = ""
        secondaryLeg.authAttempted = false
        secondaryLeg.localRtpPort = secondaryRtpEngine.allocateLocalPort()
        secondaryLeg.state = CallState.CALLING
        isConferenceActive = false
        activeLineIndex = 1
        notifyConferenceState()

        sendSecondaryInvite(config, normalized, null, false)
    }

    /**
     * Swaps active audio leg between Primary (Line 1) and Secondary (Line 2).
     */
    fun swapCalls() {
        val config = currentConfig ?: return
        if (secondaryLeg.state != CallState.CONNECTED) return
        if (isConferenceActive) {
            isConferenceActive = false
        }
        if (activeLineIndex == 0) {
            activeLineIndex = 1
            rtpEngine.isHeld = true
            secondaryRtpEngine.isHeld = false
            sendHoldReInvite(config, activeCallId, activeCallTarget, activeCallFromTag, activeCallToHeader, activeRemoteContact, activeCallRouteSet, activeLocalRtpPort, true, isSecondary = false)
            sendHoldReInvite(config, secondaryLeg.callId, secondaryLeg.target, secondaryLeg.fromTag, secondaryLeg.toHeader, secondaryLeg.remoteContact, secondaryLeg.routeSet, secondaryLeg.localRtpPort, false, isSecondary = true)
        } else {
            activeLineIndex = 0
            rtpEngine.isHeld = false
            secondaryRtpEngine.isHeld = true
            sendHoldReInvite(config, activeCallId, activeCallTarget, activeCallFromTag, activeCallToHeader, activeRemoteContact, activeCallRouteSet, activeLocalRtpPort, false, isSecondary = false)
            sendHoldReInvite(config, secondaryLeg.callId, secondaryLeg.target, secondaryLeg.fromTag, secondaryLeg.toHeader, secondaryLeg.remoteContact, secondaryLeg.routeSet, secondaryLeg.localRtpPort, true, isSecondary = true)
        }
        isCallHeld = false
        notifyConferenceState()
        log("Swapped active line to Line ${activeLineIndex + 1}")
    }

    /**
     * Merges Primary & Secondary legs into a local 3-way conference (MicroSIP Call Manager parity).
     * Unholds both legs via SIP re-INVITE (a=sendrecv) so both RTP streams flow simultaneously.
     */
    fun mergeConference() {
        val config = currentConfig ?: return
        if (callState != CallState.CONNECTED || secondaryLeg.state != CallState.CONNECTED) {
            log("Both calls must be connected before merging into conference")
            return
        }
        isConferenceActive = true
        isCallHeld = false
        rtpEngine.isHeld = false
        secondaryRtpEngine.isHeld = false
        primaryHeldBeforeMerge = false
        secondaryHeldBeforeMerge = false
        sendHoldReInvite(config, activeCallId, activeCallTarget, activeCallFromTag, activeCallToHeader, activeRemoteContact, activeCallRouteSet, activeLocalRtpPort, false, isSecondary = false)
        sendHoldReInvite(config, secondaryLeg.callId, secondaryLeg.target, secondaryLeg.fromTag, secondaryLeg.toHeader, secondaryLeg.remoteContact, secondaryLeg.routeSet, secondaryLeg.localRtpPort, false, isSecondary = true)
        notifyConferenceState()
        log("Conference merged: ${activeCallTarget} + ${secondaryLeg.target}")
    }

    fun endSecondaryCall() {
        val config = currentConfig
        if (config != null && secondaryLeg.callId.isNotEmpty()) {
            val branch = "z9hG4bK" + randomHex(16)
            secondaryLeg.cseq++
            if (secondaryLeg.state == CallState.CONNECTED) {
                val targetUri = if (secondaryLeg.remoteContact.isNotEmpty()) secondaryLeg.remoteContact else "sip:${secondaryLeg.target}@${config.realm}"
                val toHdr = if (secondaryLeg.toHeader.isNotEmpty()) secondaryLeg.toHeader else "<sip:${secondaryLeg.target}@${config.realm}>;tag=${secondaryLeg.toTag}"
                val bye = buildString {
                    append("BYE $targetUri SIP/2.0\r\n")
                    append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$branch\r\n")
                    secondaryLeg.routeSet.forEach { append("Route: $it\r\n") }
                    append("Max-Forwards: 70\r\n")
                    append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=${secondaryLeg.fromTag}\r\n")
                    append("To: $toHdr\r\n")
                    append("Call-ID: ${secondaryLeg.callId}\r\n")
                    append("CSeq: ${secondaryLeg.cseq} BYE\r\n")
                    append("User-Agent: $USER_AGENT\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                sendRaw(bye)
            } else {
                val cancel = buildString {
                    append("CANCEL sip:${secondaryLeg.target}@${config.realm} SIP/2.0\r\n")
                    append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=${secondaryLeg.inviteBranch}\r\n")
                    append("Max-Forwards: 70\r\n")
                    append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=${secondaryLeg.fromTag}\r\n")
                    append("To: <sip:${secondaryLeg.target}@${config.realm}>\r\n")
                    append("Call-ID: ${secondaryLeg.callId}\r\n")
                    append("CSeq: ${secondaryLeg.cseq} CANCEL\r\n")
                    append("User-Agent: $USER_AGENT\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                sendRaw(cancel)
            }
        }
        clearSecondaryLeg()
        // Resume primary leg cleanly
        if (callState == CallState.CONNECTED) {
            isCallHeld = false
            rtpEngine.isHeld = false
            config?.let {
                sendHoldReInvite(it, activeCallId, activeCallTarget, activeCallFromTag, activeCallToHeader, activeRemoteContact, activeCallRouteSet, activeLocalRtpPort, false, isSecondary = false)
            }
        }
    }

    private fun clearSecondaryLeg() {
        secondaryRtpEngine.stop()
        secondaryLeg.callId = ""
        secondaryLeg.target = ""
        secondaryLeg.state = CallState.IDLE
        secondaryLeg.toTag = ""
        secondaryLeg.toHeader = ""
        secondaryLeg.routeSet = emptyList()
        secondaryLeg.remoteContact = ""
        secondaryLeg.authAttempted = false
        isConferenceActive = false
        activeLineIndex = 0
        notifyConferenceState()
    }

    private fun sendSecondaryInvite(config: SipConfig, targetNumber: String, authHeader: String?, isProxy: Boolean) {
        secondaryLeg.inviteBranch = "z9hG4bK" + randomHex(16)
        val sdp = buildSdp(localIp, secondaryLeg.localRtpPort)
        val formattedUuid = formatUuid(config.uuid)
        val reqUri = "sip:${targetNumber}@${config.realm}"
        val inviteReq = buildString {
            append("INVITE $reqUri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=${secondaryLeg.inviteBranch}\r\n")
            append("Max-Forwards: 70\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>;+sip.instance=\"<$formattedUuid>\";reg-id=1;+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.mmtel\";+g.gsma.rcs.telephony=\"none\";q=0.5\r\n")
            append("To: <$reqUri>" + (if (secondaryLeg.toTag.isNotEmpty()) ";tag=${secondaryLeg.toTag}" else "") + "\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=${secondaryLeg.fromTag}\r\n")
            append("Call-ID: ${secondaryLeg.callId}\r\n")
            append("CSeq: ${secondaryLeg.cseq} INVITE\r\n")
            append("Session-Expires: 1800\r\n")
            append("Min-SE: 90\r\n")
            append("Allow: INVITE, ACK, CANCEL, OPTIONS, BYE, REFER, NOTIFY, SUBSCRIBE, UPDATE, PRACK, INFO\r\n")
            append("Supported: outbound, path, gruu, replaces, timer, norefersub, 100rel\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("P-Preferred-Identity: <sip:+${config.cleanUsername}@${config.realm}>\r\n")
            append("P-Access-Network-Info: GPON;PSAPId=+${config.cleanUsername}\r\n")
            if (authHeader != null) {
                append(if (isProxy) "Proxy-Authorization: $authHeader\r\n" else "Authorization: $authHeader\r\n")
            }
            append("Content-Type: application/sdp\r\n")
            val sdpBytes = sdp.toByteArray(Charsets.UTF_8)
            append("Content-Length: ${sdpBytes.size}\r\n\r\n")
            append(sdp)
        }
        sendRaw(inviteReq)
    }

    private fun sendSecondaryAck(config: SipConfig, msg: SipMessage) {
        val branch = if (msg.statusCode == 200) "z9hG4bK" + randomHex(16) else secondaryLeg.inviteBranch
        val targetUri = msg.contact?.substringAfter('<')?.substringBefore('>') ?: "sip:${secondaryLeg.target}@${config.realm}"
        val ack = buildString {
            append("ACK $targetUri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$branch\r\n")
            secondaryLeg.routeSet.forEach { append("Route: $it\r\n") }
            append("Max-Forwards: 70\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=${secondaryLeg.fromTag}\r\n")
            append("To: ${msg.to}\r\n")
            append("Call-ID: ${secondaryLeg.callId}\r\n")
            append("CSeq: ${secondaryLeg.cseq} ACK\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        sendRaw(ack)
    }

    private fun sendHoldReInvite(
        config: SipConfig,
        callId: String,
        target: String,
        fromTag: String,
        toHeader: String,
        remoteContact: String,
        routeSet: List<String>,
        rtpPort: Int,
        hold: Boolean,
        isSecondary: Boolean
    ) {
        val cseq = if (isSecondary) {
            secondaryLeg.cseq++
            secondaryLeg.cseq
        } else {
            activeCallCSeq++
            activeCallCSeq
        }
        val branch = "z9hG4bK" + randomHex(16)
        val reqUri = if (remoteContact.isNotEmpty()) remoteContact else "sip:${target}@${config.realm}"
        val toHdr = if (toHeader.isNotEmpty()) toHeader else "<sip:${target}@${config.realm}>"
        val direction = if (hold) "a=sendonly\r\n" else "a=sendrecv\r\n"
        val sdp = buildSdp(localIp, rtpPort).replace("a=sendrecv\r\n", direction)
        val req = buildString {
            append("INVITE $reqUri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${localIp}:${localPort};rkeep=180;branch=$branch\r\n")
            routeSet.forEach { append("Route: $it\r\n") }
            append("Max-Forwards: 70\r\n")
            append("Contact: <sip:+${config.cleanUsername}@${localIp}:${localPort};transport=tls>\r\n")
            append("From: <sip:+${config.cleanUsername}@${config.realm}>;tag=$fromTag\r\n")
            append("To: $toHdr\r\n")
            append("Call-ID: $callId\r\n")
            append("CSeq: $cseq INVITE\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Type: application/sdp\r\n")
            val sdpBytes = sdp.toByteArray(Charsets.UTF_8)
            append("Content-Length: ${sdpBytes.size}\r\n\r\n")
            append(sdp)
        }
        sendRaw(req)
        log("Sent ${if (hold) "HOLD (sendonly)" else "RESUME (sendrecv)"} re-INVITE on ${if (isSecondary) "Line 2" else "Line 1"}")
    }

    private fun notifyConferenceState() {
        val hasSec = secondaryLeg.callId.isNotEmpty() && secondaryLeg.state != CallState.IDLE
        mainHandler.post {
            listener?.onConferenceStateChanged(
                hasSecondary = hasSec,
                secondaryNumber = secondaryLeg.target,
                secondaryState = secondaryLeg.state,
                isConference = isConferenceActive,
                activeLine = activeLineIndex
            )
        }
    }

    /**
     * Builds RFC 3264 SDP offer with proper mode-set echo to ensure Jio IMS does not drop calls mid-way.
     */
    private fun buildSdp(ip: String, port: Int): String {
        val sdpSession = System.currentTimeMillis() / 1000
        return buildString {
            append("v=0\r\n")
            append("o=Juice $sdpSession $sdpSession IN IP4 $ip\r\n")
            append("s=-\r\n")
            append("c=IN IP4 $ip\r\n")
            append("t=0 0\r\n")
            append("m=audio $port RTP/AVP 126 125 124 123 8 0 122 121 101\r\n")
            append("b=AS:37\r\n")
            append("b=RS:462\r\n")
            append("b=RR:1387\r\n")
            append("a=rtpmap:126 AMR-WB/16000\r\n")
            append("a=fmtp:126 mode-set=0,1,2,3,4,5,6,7,8; mode-change-capability=2; max-red=0\r\n")
            append("a=rtpmap:125 AMR-WB/16000\r\n")
            append("a=fmtp:125 octet-align=1; mode-set=0,1,2,3,4,5,6,7,8; mode-change-capability=2; max-red=0\r\n")
            append("a=rtpmap:124 AMR/8000\r\n")
            append("a=fmtp:124 mode-set=0,1,2,3,4,5,6,7; mode-change-capability=2; max-red=0\r\n")
            append("a=rtpmap:123 AMR/8000\r\n")
            append("a=fmtp:123 octet-align=1; mode-set=0,1,2,3,4,5,6,7; mode-change-capability=2; max-red=0\r\n")
            append("a=rtpmap:8 PCMA/8000\r\n")
            append("a=rtpmap:0 PCMU/8000\r\n")
            append("a=rtpmap:122 telephone-event/16000\r\n")
            append("a=fmtp:122 0-15\r\n")
            append("a=rtpmap:121 telephone-event/8000\r\n")
            append("a=fmtp:121 0-15\r\n")
            append("a=rtpmap:101 telephone-event/8000\r\n")
            append("a=fmtp:101 0-16\r\n")
            append("a=ptime:20\r\n")
            append("a=maxptime:240\r\n")
            append("a=sendrecv\r\n")
        }
    }

    /**
     * Builds RFC 3264 SDP Answer matching the remote SDP offer (AMR-WB, AMR-NB, PCMA, PCMU and DTMF).
     */
    private fun buildSdpAnswer(ip: String, port: Int, offer: SipMessage?): String {
        val sdpSession = System.currentTimeMillis() / 1000
        val selectedPayload = offer?.sdpAudioPayload ?: 126
        val dtmfPayload = offer?.sdpDtmfPayload ?: (if (selectedPayload in listOf(126, 125)) 122 else 101)

        return buildString {
            append("v=0\r\n")
            append("o=Juice $sdpSession $sdpSession IN IP4 $ip\r\n")
            append("s=-\r\n")
            append("c=IN IP4 $ip\r\n")
            append("t=0 0\r\n")
            append("m=audio $port RTP/AVP $selectedPayload $dtmfPayload\r\n")
            append("b=AS:37\r\n")
            append("b=RS:462\r\n")
            append("b=RR:1387\r\n")
            when (selectedPayload) {
                126 -> {
                    append("a=rtpmap:126 AMR-WB/16000\r\n")
                    append("a=fmtp:126 mode-set=0,1,2,3,4,5,6,7,8; mode-change-capability=2; max-red=0\r\n")
                }
                125 -> {
                    append("a=rtpmap:125 AMR-WB/16000\r\n")
                    append("a=fmtp:125 octet-align=1; mode-set=0,1,2,3,4,5,6,7,8; mode-change-capability=2; max-red=0\r\n")
                }
                124 -> {
                    append("a=rtpmap:124 AMR/8000\r\n")
                    append("a=fmtp:124 mode-set=0,1,2,3,4,5,6,7; mode-change-capability=2; max-red=0\r\n")
                }
                123 -> {
                    append("a=rtpmap:123 AMR/8000\r\n")
                    append("a=fmtp:123 octet-align=1; mode-set=0,1,2,3,4,5,6,7; mode-change-capability=2; max-red=0\r\n")
                }
                8 -> {
                    append("a=rtpmap:8 PCMA/8000\r\n")
                }
                0 -> {
                    append("a=rtpmap:0 PCMU/8000\r\n")
                }
                else -> {
                    append("a=rtpmap:$selectedPayload AMR-WB/16000\r\n")
                }
            }
            if (dtmfPayload == 122) {
                append("a=rtpmap:122 telephone-event/16000\r\n")
                append("a=fmtp:122 0-15\r\n")
            } else if (dtmfPayload == 121) {
                append("a=rtpmap:121 telephone-event/8000\r\n")
                append("a=fmtp:121 0-15\r\n")
            } else {
                append("a=rtpmap:101 telephone-event/8000\r\n")
                append("a=fmtp:101 0-16\r\n")
            }
            append("a=ptime:20\r\n")
            append("a=maxptime:240\r\n")
            append("a=sendrecv\r\n")
        }
    }

    private fun authHeaderValue(config: SipConfig, method: String, uri: String, authChallenge: String): String {
        val realm = extractAuthParam(authChallenge, "realm") ?: config.realm
        val nonce = extractAuthParam(authChallenge, "nonce") ?: ""
        val qop = extractAuthParam(authChallenge, "qop")
        val algorithm = extractAuthParam(authChallenge, "algorithm") ?: "MD5"
        val authUser = config.sipAuthId

        val ha1 = md5("$authUser:$realm:${config.password}")
        val ha2 = md5("$method:$uri")

        return if (qop != null && qop.contains("auth")) {
            val nc = "00000001"
            val cnonce = randomHex(8)
            val response = md5("$ha1:$nonce:$nc:$cnonce:auth:$ha2")
            "Digest username=\"$authUser\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\", algorithm=$algorithm, cnonce=\"$cnonce\", nc=$nc, qop=auth"
        } else {
            val response = md5("$ha1:$nonce:$ha2")
            "Digest username=\"$authUser\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\", algorithm=$algorithm"
        }
    }

    private fun extractAuthParam(header: String, param: String): String? {
        val match = Regex("""$param="([^"]+)"""", RegexOption.IGNORE_CASE).find(header)
            ?: Regex("""$param=([a-zA-Z0-9_\-]+)""", RegexOption.IGNORE_CASE).find(header)
        return match?.groupValues?.get(1)
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun sendRaw(msg: String) {
        Thread {
            try {
                val out = socketOut ?: run {
                    if (isRunning.get()) {
                        log("TX failed: socket is null — triggering reconnect")
                        scheduleReconnect()
                    }
                    return@Thread
                }
                val data = msg.toByteArray(Charsets.UTF_8)
                synchronized(out) {
                    out.write(data)
                    out.flush()
                }
                val headers = msg.substringBefore("\r\n\r\n").substringBefore("\n\n")
                val sanitizedHeaders = sanitizeHeadersForLogging(headers)
                log(">>> TX:\n$sanitizedHeaders")
            } catch (e: Exception) {
                log("TX error: ${e.message}")
                if (isRunning.get()) {
                    closeSocketOnly()
                    scheduleReconnect()
                }
            }
        }.start()
    }

    private fun sanitizeHeadersForLogging(headers: String): String {
        return headers
            .replace(Regex("""(Authorization:\s*Digest\s+)[^\r\n]+""", RegexOption.IGNORE_CASE), "$1[CREDENTIALS_REDACTED]")
            .replace(Regex("""(Proxy-Authorization:\s*Digest\s+)[^\r\n]+""", RegexOption.IGNORE_CASE), "$1[CREDENTIALS_REDACTED]")
            .replace(Regex("""(Cookie:\s*)[^\r\n]+""", RegexOption.IGNORE_CASE), "$1[COOKIE_REDACTED]")
            .replace(Regex("""(Set-Cookie:\s*)[^\r\n]+""", RegexOption.IGNORE_CASE), "$1[COOKIE_REDACTED]")
    }

    private fun scheduleReRegistration(expiresSec: Int) {
        reRegRunnable?.let { mainHandler.removeCallbacks(it) }
        // Cap refresh at 240s so Jio router NAT/IMS session tables never go stale even when Expires=86400
        val refreshSec = minOf(maxOf(expiresSec - 30, 60), 240)
        val refreshMs = refreshSec * 1000L
        log("Next automatic re-REGISTER scheduled in ${refreshSec}s (server Expires=${expiresSec}s)")
        reRegRunnable = Runnable {
            if (!isRunning.get()) return@Runnable
            currentConfig?.let {
                regCSeq++
                regAuthAttempted = false
                sendRegister(it)
            }
        }
        mainHandler.postDelayed(reRegRunnable!!, refreshMs)
    }

    private fun startKeepAlive() {
        keepAliveRunnable?.let { mainHandler.removeCallbacks(it) }
        keepAliveRunnable = object : Runnable {
            override fun run() {
                if (isRunning.get() && sslSocket != null && !sslSocket!!.isClosed) {
                    // Dead connection detection (no traffic or keep-alive response for 60s)
                    if (System.currentTimeMillis() - lastSocketActivityMs > 60000L) {
                        log("No inbound socket traffic for 60s. Resetting dead connection and reconnecting...")
                        closeSocketOnly()
                        scheduleReconnect()
                        return
                    }

                    // Send CRLF keep-alive ping per RFC 5626
                    Thread({
                        try {
                            val out = socketOut ?: return@Thread
                            synchronized(out) {
                                out.write("\r\n\r\n".toByteArray(Charsets.US_ASCII))
                                out.flush()
                            }
                        } catch (e: Exception) {
                            log("Keep-alive send error: ${e.message}")
                            if (isRunning.get()) {
                                closeSocketOnly()
                                scheduleReconnect()
                            }
                        }
                    }, "SipKeepAliveThread").start()
                }
                mainHandler.postDelayed(this, 20000L)
            }
        }
        mainHandler.postDelayed(keepAliveRunnable!!, 20000L)
    }

    private fun startRingbackTone() {
        try {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70)
            }
            toneGenerator?.startTone(ToneGenerator.TONE_SUP_RINGTONE)
        } catch (e: Exception) {
            Log.w(TAG, "ToneGenerator error: ${e.message}")
        }
    }

    private fun stopRingbackTone() {
        try {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        } catch (_: Exception) {}
        toneGenerator = null
    }

    fun stop() {
        stopConnection()
        postRegState(RegistrationState.UNREGISTERED, "Disconnected")
        postCallState(CallState.IDLE, "", "")
    }

    private fun stopConnection() {
        isRunning.set(false)
        reRegRunnable?.let { mainHandler.removeCallbacks(it) }
        regTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        keepAliveRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        stopRingbackTone()
        rtpEngine.stop()
        clearSecondaryLeg()
        closeSocketOnly()
        try {
            readerThread?.interrupt()
        } catch (_: Exception) {}
        readerThread = null
    }

    private fun extractCallerNumber(msg: SipMessage): String {
        val from = msg.from
        val numMatch = Regex("""sip:(\+?\d+)@""", RegexOption.IGNORE_CASE).find(from)
        return numMatch?.groupValues?.get(1) ?: from.substringBefore('>')
    }

    private val localIp: String
        get() = sslSocket?.localAddress?.hostAddress ?: "127.0.0.1"

    private val localPort: Int
        get() = sslSocket?.localPort ?: 5060

    private fun log(s: String) {
        val sanitized = sanitizeHeadersForLogging(s)
        Log.i(TAG, sanitized)
        mainHandler.post { listener?.onSipLog(sanitized) }
    }

    private fun postRegState(state: RegistrationState, msg: String) {
        registrationState = state
        log("Registration state: $state - $msg")
        mainHandler.post { listener?.onRegistrationStateChanged(state, msg) }
    }

    private fun postCallState(state: CallState, num: String, msg: String) {
        callState = state
        log("Call state: $state ($num) - $msg")
        mainHandler.post { listener?.onCallStateChanged(state, num, msg) }
    }

    private fun randomHex(len: Int): String {
        val bytes = ByteArray(len / 2)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
