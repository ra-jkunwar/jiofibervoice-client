package com.example.jiofibervoice

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.Locale

class MainActivity : Activity(), SipEngine.SipEventListener {

    // Top Navigation & Badges
    private lateinit var topStatusBadge: TextView
    private lateinit var tabDialerBtn: Button
    private lateinit var tabSettingsBtn: Button
    private lateinit var tabLogsBtn: Button

    // Main Screen Views
    private lateinit var viewDialer: View
    private lateinit var viewInCall: View
    private lateinit var viewSettings: View
    private lateinit var viewLogs: View

    // Dialer views
    private lateinit var dialNumberEdit: EditText
    private lateinit var btnBackspace: Button
    private lateinit var btnCall: Button
    private lateinit var dialerStatusHint: TextView

    // Active In-Call views
    private lateinit var inCallStatusText: TextView
    private lateinit var inCallRemoteText: TextView
    private lateinit var inCallTimerText: TextView
    private lateinit var inCallCodecBadge: TextView
    private lateinit var inCallDtmfContainer: View
    private lateinit var inCallDtmfDigitsText: TextView
    private lateinit var btnInCallMute: Button
    private lateinit var btnInCallSpeaker: Button
    private lateinit var btnInCallKeypad: Button
    private lateinit var btnInCallHold: Button
    private lateinit var btnInCallEnd: Button

    // Incoming Call Modal
    private lateinit var incomingCallCard: View
    private lateinit var incomingCallerText: TextView
    private lateinit var btnAnswerCall: Button
    private lateinit var btnDeclineCall: Button

    // Setup / Pairing views
    private lateinit var gatewayIpEdit: EditText
    private lateinit var btnDiscoverGw: Button
    private lateinit var macInfoText: TextView
    private lateinit var btnCheckDirect: Button
    private lateinit var btnRequestOtp: Button
    private lateinit var otpResultText: TextView
    private lateinit var otpInputEdit: EditText
    private lateinit var btnVerifyOtp: Button
    private lateinit var accountSummaryText: TextView
    private lateinit var btnRegisterSip: Button
    private lateinit var btnUnregisterSip: Button
    private lateinit var btnClearAccount: Button

    // Diagnostics views
    private lateinit var diagRtpMetricsText: TextView
    private lateinit var diagSipStatusText: TextView
    private lateinit var sipLogsText: TextView
    private lateinit var btnCopyLogs: Button
    private lateinit var btnClearLogs: Button
    private lateinit var logsScrollView: ScrollView

    // Logic & Services
    private var gatewayClient: JioGatewayClient? = null
    private var sipService: SipService? = null
    private var isServiceBound = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var callStartTimeMs = 0L
    private var currentActiveTab = 0

    // Strict No-Blue UI Colors
    companion object {
        const val COLOR_GREEN = "#16A34A"
        const val COLOR_GREEN_DARK = "#15803D"
        const val COLOR_RED = "#DC2626"
        const val COLOR_AMBER = "#D97706"
        const val COLOR_CHARCOAL_DARK = "#1C1917"
        const val COLOR_CHARCOAL_NAV = "#292524"
        const val COLOR_SURFACE_BTN = "#F5F5F4"
        const val COLOR_TEXT_PRIMARY = "#1C1917"
        const val COLOR_TEXT_SECONDARY = "#78716C"
        const val COLOR_WHITE = "#FFFFFF"
    }

    private val callTimerRunnable = object : Runnable {
        override fun run() {
            if (callStartTimeMs > 0L) {
                val elapsedSec = (System.currentTimeMillis() - callStartTimeMs) / 1000
                val mins = elapsedSec / 60
                val secs = elapsedSec % 60
                inCallTimerText.text = String.format(Locale.ROOT, "%02d:%02d", mins, secs)
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val telemetryRunnable = object : Runnable {
        override fun run() {
            updateTelemetryDisplay()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? SipService.LocalBinder
            sipService = binder?.service
            isServiceBound = true
            sipService?.sipEngine?.let { engine ->
                engine.listener = this@MainActivity
                updateUiForStates(engine.registrationState, engine.callState)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isServiceBound = false
            sipService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupListeners()
        requestAppPermissions()

        val gwIp = gatewayIpEdit.text.toString().trim()
        gatewayClient = JioGatewayClient(this, gwIp)
        macInfoText.text = "Client App ID (MAC): ${gatewayClient!!.clientMac} (tap to reset)"

        refreshStoredAccountSummary()
        bindSipService()
        updateVerifyButtonState()

        // Start live telemetry polling
        mainHandler.post(telemetryRunnable)

        // Auto-discover gateway in background
        Thread {
            val discovered = findGateway()
            if (discovered != null) {
                runOnUiThread {
                    gatewayIpEdit.setText(discovered)
                    gatewayClient?.gatewayIp = discovered
                }
            }
        }.start()
    }

    private fun initViews() {
        topStatusBadge = findViewById(R.id.topStatusBadge)
        tabDialerBtn = findViewById(R.id.tabDialerBtn)
        tabSettingsBtn = findViewById(R.id.tabSettingsBtn)
        tabLogsBtn = findViewById(R.id.tabLogsBtn)

        viewDialer = findViewById(R.id.viewDialer)
        viewInCall = findViewById(R.id.viewInCall)
        viewSettings = findViewById(R.id.viewSettings)
        viewLogs = findViewById(R.id.viewLogs)

        dialNumberEdit = findViewById(R.id.dialNumberEdit)
        btnBackspace = findViewById(R.id.btnBackspace)
        btnCall = findViewById(R.id.btnCall)
        dialerStatusHint = findViewById(R.id.dialerStatusHint)

        inCallStatusText = findViewById(R.id.inCallStatusText)
        inCallRemoteText = findViewById(R.id.inCallRemoteText)
        inCallTimerText = findViewById(R.id.inCallTimerText)
        inCallCodecBadge = findViewById(R.id.inCallCodecBadge)
        inCallDtmfContainer = findViewById(R.id.inCallDtmfContainer)
        inCallDtmfDigitsText = findViewById(R.id.inCallDtmfDigitsText)
        btnInCallMute = findViewById(R.id.btnInCallMute)
        btnInCallSpeaker = findViewById(R.id.btnInCallSpeaker)
        btnInCallKeypad = findViewById(R.id.btnInCallKeypad)
        btnInCallHold = findViewById(R.id.btnInCallHold)
        btnInCallEnd = findViewById(R.id.btnInCallEnd)

        incomingCallCard = findViewById(R.id.incomingCallCard)
        incomingCallerText = findViewById(R.id.incomingCallerText)
        btnAnswerCall = findViewById(R.id.btnAnswerCall)
        btnDeclineCall = findViewById(R.id.btnDeclineCall)

        gatewayIpEdit = findViewById(R.id.gatewayIpEdit)
        btnDiscoverGw = findViewById(R.id.btnDiscoverGw)
        macInfoText = findViewById(R.id.macInfoText)
        btnCheckDirect = findViewById(R.id.btnCheckDirect)
        btnRequestOtp = findViewById(R.id.btnRequestOtp)
        otpResultText = findViewById(R.id.otpResultText)
        otpInputEdit = findViewById(R.id.otpInputEdit)
        btnVerifyOtp = findViewById(R.id.btnVerifyOtp)
        accountSummaryText = findViewById(R.id.accountSummaryText)
        btnRegisterSip = findViewById(R.id.btnRegisterSip)
        btnUnregisterSip = findViewById(R.id.btnUnregisterSip)
        btnClearAccount = findViewById(R.id.btnClearAccount)

        diagRtpMetricsText = findViewById(R.id.diagRtpMetricsText)
        diagSipStatusText = findViewById(R.id.diagSipStatusText)
        sipLogsText = findViewById(R.id.sipLogsText)
        btnCopyLogs = findViewById(R.id.btnCopyLogs)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        logsScrollView = findViewById(R.id.logsScrollView)
    }

    private fun setupListeners() {
        tabDialerBtn.setOnClickListener { switchTab(0) }
        tabSettingsBtn.setOnClickListener { switchTab(1) }
        tabLogsBtn.setOnClickListener { switchTab(2) }

        // Dialpad digit buttons
        val keyMap = mapOf(
            R.id.key1 to '1', R.id.key2 to '2', R.id.key3 to '3',
            R.id.key4 to '4', R.id.key5 to '5', R.id.key6 to '6',
            R.id.key7 to '7', R.id.key8 to '8', R.id.key9 to '9',
            R.id.keyStar to '*', R.id.key0 to '0', R.id.keyHash to '#'
        )

        for ((id, char) in keyMap) {
            findViewById<Button>(id).setOnClickListener {
                appendDialDigit(char.toString())
            }
        }

        findViewById<Button>(R.id.key0).setOnLongClickListener {
            appendDialDigit("+")
            true
        }

        btnBackspace.setOnClickListener {
            val text = dialNumberEdit.text.toString()
            if (text.isNotEmpty()) {
                dialNumberEdit.setText(text.dropLast(1))
                dialNumberEdit.setSelection(dialNumberEdit.text.length)
            }
        }

        btnBackspace.setOnLongClickListener {
            dialNumberEdit.setText("")
            true
        }

        btnCall.setOnClickListener {
            val number = dialNumberEdit.text.toString().trim()
            if (number.isNotEmpty()) {
                val engine = sipService?.sipEngine
                if (engine == null || engine.registrationState != SipEngine.RegistrationState.REGISTERED) {
                    val cfg = SipConfig.loadFromPrefs(this)
                    if (cfg != null) {
                        engine?.start(cfg)
                    }
                }
                sipService?.sipEngine?.makeCall(number)
            }
        }

        // Active In-Call Buttons
        btnInCallMute.setOnClickListener {
            val rtp = sipService?.sipEngine?.rtpEngine ?: return@setOnClickListener
            rtp.isMuted = !rtp.isMuted
            btnInCallMute.text = if (rtp.isMuted) "Unmute" else "🔇  Mute"
            btnInCallMute.setBackgroundColor(Color.parseColor(if (rtp.isMuted) COLOR_AMBER else COLOR_WHITE))
            btnInCallMute.setTextColor(Color.parseColor(if (rtp.isMuted) COLOR_WHITE else COLOR_TEXT_PRIMARY))
        }

        btnInCallSpeaker.setOnClickListener {
            val rtp = sipService?.sipEngine?.rtpEngine ?: return@setOnClickListener
            rtp.isSpeakerOn = !rtp.isSpeakerOn
            btnInCallSpeaker.text = if (rtp.isSpeakerOn) "Earpiece" else "🔊  Speaker"
            btnInCallSpeaker.setBackgroundColor(Color.parseColor(if (rtp.isSpeakerOn) COLOR_CHARCOAL_DARK else COLOR_WHITE))
            btnInCallSpeaker.setTextColor(Color.parseColor(if (rtp.isSpeakerOn) COLOR_WHITE else COLOR_TEXT_PRIMARY))
        }

        btnInCallHold.setOnClickListener {
            val rtp = sipService?.sipEngine?.rtpEngine ?: return@setOnClickListener
            rtp.isHeld = !rtp.isHeld
            btnInCallHold.text = if (rtp.isHeld) "Unhold" else "⏸  Hold"
            btnInCallHold.setBackgroundColor(Color.parseColor(if (rtp.isHeld) COLOR_AMBER else COLOR_WHITE))
            btnInCallHold.setTextColor(Color.parseColor(if (rtp.isHeld) COLOR_WHITE else COLOR_TEXT_PRIMARY))
        }

        btnInCallKeypad.setOnClickListener {
            val isVis = inCallDtmfContainer.visibility == View.VISIBLE
            inCallDtmfContainer.visibility = if (isVis) View.GONE else View.VISIBLE
            btnInCallKeypad.setBackgroundColor(Color.parseColor(if (!isVis) COLOR_CHARCOAL_NAV else COLOR_WHITE))
            btnInCallKeypad.setTextColor(Color.parseColor(if (!isVis) COLOR_WHITE else COLOR_TEXT_PRIMARY))
        }

        btnInCallEnd.setOnClickListener {
            sipService?.sipEngine?.endCall()
        }

        // In-Call DTMF buttons
        val dtmfMap = mapOf(
            R.id.dtmf1 to '1', R.id.dtmf2 to '2', R.id.dtmf3 to '3',
            R.id.dtmf4 to '4', R.id.dtmf5 to '5', R.id.dtmf6 to '6',
            R.id.dtmf7 to '7', R.id.dtmf8 to '8', R.id.dtmf9 to '9',
            R.id.dtmfStar to '*', R.id.dtmf0 to '0', R.id.dtmfHash to '#'
        )

        for ((id, char) in dtmfMap) {
            findViewById<Button>(id).setOnClickListener {
                sipService?.sipEngine?.sendDtmf(char)
                inCallDtmfDigitsText.append(char.toString())
            }
        }

        // Incoming Call Buttons
        btnAnswerCall.setOnClickListener {
            sipService?.sipEngine?.answerCall()
        }

        btnDeclineCall.setOnClickListener {
            sipService?.sipEngine?.declineCall()
        }

        // Gateway Setup & Pairing
        btnDiscoverGw.setOnClickListener {
            btnDiscoverGw.isEnabled = false
            btnDiscoverGw.text = "Scanning..."
            Thread {
                val ip = findGateway() ?: "192.168.31.1"
                runOnUiThread {
                    gatewayIpEdit.setText(ip)
                    gatewayClient?.gatewayIp = ip
                    btnDiscoverGw.isEnabled = true
                    btnDiscoverGw.text = "Auto-Detect"
                    otpResultText.setTextColor(Color.parseColor(COLOR_TEXT_PRIMARY))
                    otpResultText.text = "Gateway detected: $ip"
                }
            }.start()
        }

        macInfoText.setOnClickListener {
            val newMac = gatewayClient?.resetAppIdentifier()
            updateVerifyButtonState()
            macInfoText.text = "Client App ID (MAC): $newMac (tap to reset)"
            otpResultText.setTextColor(Color.parseColor(COLOR_TEXT_SECONDARY))
            otpResultText.text = "Reset App ID to: $newMac"
        }

        btnCheckDirect.setOnClickListener {
            updateGatewayIpFromEdit()
            otpResultText.setTextColor(Color.parseColor(COLOR_CHARCOAL_DARK))
            otpResultText.text = "Checking direct authorization (STB Whitelist)..."
            btnCheckDirect.isEnabled = false
            Thread {
                try {
                    val client = gatewayClient ?: return@Thread
                    appendLog("[GATEWAY] Checking direct provisioning (STB mode / Whitelist)...")
                    val r = client.checkDirectProvisioning(useEthBypass = true)
                    appendLog("[GATEWAY] Direct check HTTP ${r.status}, body length=${r.body.length}")
                    if (r.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                        val cfg = SipConfigParser.parse(r.body, client.gatewayIp)
                        cfg.saveToPrefs(this@MainActivity)
                        appendLog("[GATEWAY] Direct provisioning successful! Found +${cfg.cleanUsername}")
                        runOnUiThread {
                            btnCheckDirect.isEnabled = true
                            otpResultText.setTextColor(Color.parseColor(COLOR_GREEN))
                            otpResultText.text = "Direct pairing successful! Linked: +${cfg.cleanUsername}"
                            refreshStoredAccountSummary()
                            startSipRegistration(cfg)
                            updateVerifyButtonState()
                            switchTab(0)
                        }
                    } else {
                        runOnUiThread {
                            btnCheckDirect.isEnabled = true
                            otpResultText.setTextColor(Color.parseColor(COLOR_TEXT_SECONDARY))
                            otpResultText.text = "Device not pre-whitelisted (HTTP ${r.status}). Please request SMS OTP below."
                            updateVerifyButtonState()
                        }
                    }
                } catch (e: Exception) {
                    val err = e.message ?: e.javaClass.simpleName
                    appendLog("[GATEWAY] Direct check error: $err")
                    runOnUiThread {
                        btnCheckDirect.isEnabled = true
                        otpResultText.setTextColor(Color.parseColor(COLOR_RED))
                        otpResultText.text = "Direct check error: $err"
                        updateVerifyButtonState()
                    }
                }
            }.start()
        }

        btnRequestOtp.setOnClickListener {
            updateGatewayIpFromEdit()
            otpResultText.setTextColor(Color.parseColor(COLOR_CHARCOAL_DARK))
            otpResultText.text = "Requesting OTP from gateway..."
            btnRequestOtp.isEnabled = false
            gatewayClient?.cookie = null
            updateVerifyButtonState()

            Thread {
                try {
                    val client = gatewayClient ?: return@Thread
                    val r = client.requestOtp()
                    val status = r.status
                    val hasCookie = !client.cookie.isNullOrBlank()
                    val cookieStr = if (hasCookie) "PRESENT" else "ABSENT"
                    val linkedNumber = r.headers["x-amn"] ?: "ABSENT"

                    appendLog("[GATEWAY] OTP Request -> HTTP $status | Cookie: $cookieStr | Linked: $linkedNumber")

                    val msg = buildString {
                        append("OTP HTTP: ").append(status).append("\n")
                        append("Cookie: ").append(cookieStr).append("\n")
                        append("Linked number: ").append(linkedNumber).append("\n")
                        if (status == 200) {
                            append("OTP dispatched! Enter received OTP and tap 'Verify & Pair'.")
                        } else {
                            append("Router returned HTTP ").append(status)
                        }
                    }

                    runOnUiThread {
                        otpResultText.setTextColor(Color.parseColor(if (status == 200) COLOR_GREEN else COLOR_RED))
                        otpResultText.text = msg
                        btnRequestOtp.isEnabled = true
                        updateVerifyButtonState()
                    }
                } catch (e: Exception) {
                    val errorMsg = e.message ?: e.javaClass.simpleName
                    appendLog("[GATEWAY] OTP Request Exception: $errorMsg")
                    runOnUiThread {
                        otpResultText.setTextColor(Color.parseColor(COLOR_RED))
                        otpResultText.text = "OTP error: $errorMsg"
                        btnRequestOtp.isEnabled = true
                        updateVerifyButtonState()
                    }
                }
            }.start()
        }

        otpInputEdit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                updateVerifyButtonState()
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        btnVerifyOtp.setOnClickListener {
            updateGatewayIpFromEdit()
            val otp = otpInputEdit.text.toString().trim()
            if (otp.length !in 4..8) {
                otpResultText.setTextColor(Color.parseColor(COLOR_RED))
                otpResultText.text = "Please enter the OTP received on your mobile"
                return@setOnClickListener
            }
            otpResultText.setTextColor(Color.parseColor(COLOR_CHARCOAL_DARK))
            otpResultText.text = "Verifying OTP..."
            btnVerifyOtp.isEnabled = false

            Thread {
                try {
                    val c = gatewayClient ?: JioGatewayClient(this@MainActivity, gatewayIpEdit.text.toString().trim()).also { gatewayClient = it }
                    appendLog("[GATEWAY] Sending OTP verification...")
                    val r = c.verifyOtp(otp)
                    appendLog("[GATEWAY] Verify response HTTP ${r.status}, body length=${r.body.length}")

                    if (r.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                        val cfg = SipConfigParser.parse(r.body, c.gatewayIp)
                        cfg.saveToPrefs(this@MainActivity)
                        appendLog("[GATEWAY] Successfully parsed and saved SIP config for +${cfg.cleanUsername}")
                        runOnUiThread {
                            otpResultText.setTextColor(Color.parseColor(COLOR_GREEN))
                            otpResultText.text = "OTP verified! Configured +${cfg.cleanUsername}."
                            updateVerifyButtonState()
                            refreshStoredAccountSummary()
                            startSipRegistration(cfg)
                            switchTab(0)
                        }
                    } else {
                        appendLog("[GATEWAY] OTP verification failed: HTTP ${r.status}")
                        runOnUiThread {
                            otpResultText.setTextColor(Color.parseColor(COLOR_RED))
                            otpResultText.text = "Verification failed: HTTP ${r.status}"
                            updateVerifyButtonState()
                        }
                    }
                } catch (e: Exception) {
                    val errorMsg = e.message ?: e.javaClass.simpleName
                    appendLog("[GATEWAY] OTP verification error: $errorMsg")
                    runOnUiThread {
                        otpResultText.setTextColor(Color.parseColor(COLOR_RED))
                        otpResultText.text = "Verification error: $errorMsg"
                        updateVerifyButtonState()
                    }
                }
            }.start()
        }

        btnRegisterSip.setOnClickListener {
            val cfg = SipConfig.loadFromPrefs(this)
            if (cfg != null) {
                startSipRegistration(cfg)
            } else {
                otpResultText.setTextColor(Color.parseColor(COLOR_RED))
                otpResultText.text = "No stored profile. Please pair above first."
            }
        }

        btnUnregisterSip.setOnClickListener {
            sipService?.sipEngine?.stop()
        }

        btnClearAccount.setOnClickListener {
            SipConfig.clearPrefs(this)
            gatewayClient?.cookie = null
            sipService?.sipEngine?.stop()
            refreshStoredAccountSummary()
            updateVerifyButtonState()
            otpResultText.setTextColor(Color.parseColor(COLOR_TEXT_SECONDARY))
            otpResultText.text = "Cleared stored SIP account."
        }

        btnCopyLogs.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("JioFiber SIP Logs", sipLogsText.text.toString())
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
        }

        btnClearLogs.setOnClickListener {
            sipLogsText.text = "-- Cleared --\n"
        }
    }

    private fun updateVerifyButtonState() {
        val otpLen = otpInputEdit.text.toString().trim().length
        val hasOtpEntered = otpLen in 4..8
        runOnUiThread {
            btnVerifyOtp.isEnabled = hasOtpEntered
            btnVerifyOtp.alpha = if (hasOtpEntered) 1.0f else 0.4f
        }
    }

    private fun updateGatewayIpFromEdit() {
        val ip = gatewayIpEdit.text.toString().trim()
        if (ip.isNotEmpty()) {
            gatewayClient?.gatewayIp = ip
        }
    }

    private fun switchTab(tabIndex: Int) {
        currentActiveTab = tabIndex
        val isCallActive = (sipService?.sipEngine?.callState in listOf(
            SipEngine.CallState.CALLING,
            SipEngine.CallState.RINGING,
            SipEngine.CallState.CONNECTED
        ))

        if (isCallActive) {
            viewInCall.visibility = View.VISIBLE
            viewDialer.visibility = View.GONE
            viewSettings.visibility = View.GONE
            viewLogs.visibility = View.GONE
        } else {
            viewInCall.visibility = View.GONE
            viewDialer.visibility = if (tabIndex == 0) View.VISIBLE else View.GONE
            viewSettings.visibility = if (tabIndex == 1) View.VISIBLE else View.GONE
            viewLogs.visibility = if (tabIndex == 2) View.VISIBLE else View.GONE
        }

        tabDialerBtn.setBackgroundColor(Color.parseColor(if (tabIndex == 0) COLOR_WHITE else COLOR_CHARCOAL_NAV))
        tabDialerBtn.setTextColor(Color.parseColor(if (tabIndex == 0) COLOR_CHARCOAL_DARK else COLOR_WHITE))

        tabSettingsBtn.setBackgroundColor(Color.parseColor(if (tabIndex == 1) COLOR_WHITE else COLOR_CHARCOAL_NAV))
        tabSettingsBtn.setTextColor(Color.parseColor(if (tabIndex == 1) COLOR_CHARCOAL_DARK else COLOR_WHITE))

        tabLogsBtn.setBackgroundColor(Color.parseColor(if (tabIndex == 2) COLOR_WHITE else COLOR_CHARCOAL_NAV))
        tabLogsBtn.setTextColor(Color.parseColor(if (tabIndex == 2) COLOR_CHARCOAL_DARK else COLOR_WHITE))
    }

    private fun appendDialDigit(digit: String) {
        val current = dialNumberEdit.text.toString()
        val pos = dialNumberEdit.selectionStart
        val updated = current.substring(0, pos) + digit + current.substring(pos)
        dialNumberEdit.setText(updated)
        dialNumberEdit.setSelection(pos + digit.length)
    }

    private fun refreshStoredAccountSummary() {
        val cfg = SipConfig.loadFromPrefs(this)
        if (cfg != null) {
            accountSummaryText.text = "Number: +${cfg.cleanUsername}\nRealm: ${cfg.realm}\nGateway: ${cfg.proxyHost}:${cfg.proxyPort}"
            if (cfg.gatewayIp.isNotBlank()) {
                gatewayIpEdit.setText(cfg.gatewayIp)
            }
        } else {
            accountSummaryText.text = "No SIP profile stored. Complete pairing above."
        }
    }

    private fun startSipRegistration(config: SipConfig) {
        val serviceIntent = Intent(this, SipService::class.java).apply {
            action = SipService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    private fun bindSipService() {
        val serviceIntent = Intent(this, SipService::class.java)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun updateUiForStates(regState: SipEngine.RegistrationState, callState: SipEngine.CallState) {
        runOnUiThread {
            when (regState) {
                SipEngine.RegistrationState.REGISTERED -> {
                    val cfg = SipConfig.loadFromPrefs(this)
                    topStatusBadge.text = "● Ready: +${cfg?.cleanUsername ?: ""}"
                    topStatusBadge.setBackgroundColor(Color.parseColor(COLOR_GREEN))
                    dialerStatusHint.text = "Line Ready: +${cfg?.cleanUsername ?: ""}"
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_GREEN))
                }
                SipEngine.RegistrationState.REGISTERING -> {
                    topStatusBadge.text = "● Connecting..."
                    topStatusBadge.setBackgroundColor(Color.parseColor(COLOR_AMBER))
                    dialerStatusHint.text = "Registering with gateway..."
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_AMBER))
                }
                SipEngine.RegistrationState.FAILED -> {
                    topStatusBadge.text = "● Offline (Error)"
                    topStatusBadge.setBackgroundColor(Color.parseColor(COLOR_RED))
                    dialerStatusHint.text = "Registration failed. Check network or pair again."
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_RED))
                }
                SipEngine.RegistrationState.UNREGISTERED -> {
                    topStatusBadge.text = "● Offline"
                    topStatusBadge.setBackgroundColor(Color.parseColor(COLOR_CHARCOAL_NAV))
                    dialerStatusHint.text = "Prefix numbers with 0 or ISD code (+91)"
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_TEXT_SECONDARY))
                }
            }

            when (callState) {
                SipEngine.CallState.CONNECTED -> {
                    viewInCall.visibility = View.VISIBLE
                    viewDialer.visibility = View.GONE
                    incomingCallCard.visibility = View.GONE
                    inCallStatusText.text = "Connected"
                    if (callStartTimeMs == 0L) {
                        callStartTimeMs = System.currentTimeMillis()
                        mainHandler.post(callTimerRunnable)
                    }
                }
                SipEngine.CallState.CALLING -> {
                    viewInCall.visibility = View.VISIBLE
                    viewDialer.visibility = View.GONE
                    incomingCallCard.visibility = View.GONE
                    inCallStatusText.text = "Calling..."
                    inCallTimerText.text = "Connecting..."
                    callStartTimeMs = 0L
                }
                SipEngine.CallState.RINGING -> {
                    viewInCall.visibility = View.VISIBLE
                    viewDialer.visibility = View.GONE
                    inCallStatusText.text = "Ringing..."
                    inCallTimerText.text = "Ringing..."
                    callStartTimeMs = 0L
                }
                SipEngine.CallState.ENDED, SipEngine.CallState.IDLE -> {
                    viewInCall.visibility = View.GONE
                    incomingCallCard.visibility = View.GONE
                    callStartTimeMs = 0L
                    mainHandler.removeCallbacks(callTimerRunnable)
                    switchTab(currentActiveTab)
                }
            }
        }
    }

    private fun updateTelemetryDisplay() {
        val engine = sipService?.sipEngine ?: return
        val rtp = engine.rtpEngine
        val diag = rtp.getDiagnostics()

        // Update In-Call badge if active
        if (engine.callState in listOf(SipEngine.CallState.CALLING, SipEngine.CallState.RINGING, SipEngine.CallState.CONNECTED)) {
            val align = if (diag.isOctetAligned) "Octet-Aligned" else "Bandwidth-Efficient"
            inCallCodecBadge.text = "${diag.currentCodec} ${diag.sampleRate / 1000}kHz • $align"
        }

        // Update Diagnostics screen
        val rtpSummary = buildString {
            append("RTP Remote: ").append(diag.currentRemoteRtpEndpoint).append("\n")
            append("RTP Local:  ").append(diag.currentLocalRtpEndpoint).append("\n")
            append("Codec:      ").append(diag.currentCodec)
            append(if (diag.isOctetAligned) " (Octet-Aligned)" else " (Bandwidth-Efficient)").append("\n")
            append("Sample Rate:").append(diag.sampleRate).append(" Hz\n")
            append("AMR Mode:   ").append(diag.currentAmrMode).append("\n")
            append("Packets:    TX ").append(diag.txPackets).append(" | RX ").append(diag.rxPackets).append("\n")
            val txKb = diag.txBytes / 1024.0
            val rxKb = diag.rxBytes / 1024.0
            append(String.format(Locale.ROOT, "Bytes:      TX %.1f KB | RX %.1f KB\n", txKb, rxKb))
            append("Loss / Gaps:").append(diag.packetLoss).append(" lost | ").append(diag.sequenceGaps).append(" gaps\n")
            append(String.format(Locale.ROOT, "Jitter:     %.2f ms\n", diag.jitterMs))
            append("Errors:     Dec: ").append(diag.decoderErrors).append(" | Enc: ").append(diag.encoderErrors)
        }
        diagRtpMetricsText.text = rtpSummary

        val cfg = SipConfig.loadFromPrefs(this)
        val sipSummary = buildString {
            append("SIP State: ").append(engine.registrationState).append("\n")
            append("Call State:").append(engine.callState).append("\n")
            append("Registrar: ").append(cfg?.proxyHost ?: "None").append(":").append(cfg?.proxyPort ?: 5068).append(" (TLS)\n")
            append("Account:   +").append(cfg?.cleanUsername ?: "None").append("@").append(cfg?.realm ?: "None")
        }
        diagSipStatusText.text = sipSummary
    }

    // SipEventListener overrides
    override fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String) {
        val callSt = sipService?.sipEngine?.callState ?: SipEngine.CallState.IDLE
        updateUiForStates(state, callSt)
    }

    override fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String) {
        runOnUiThread {
            inCallRemoteText.text = remoteNumber
            val regSt = sipService?.sipEngine?.registrationState ?: SipEngine.RegistrationState.UNREGISTERED
            updateUiForStates(regSt, state)
            when (state) {
                SipEngine.CallState.ENDED -> {
                    dialerStatusHint.text = message
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_RED))
                }
                SipEngine.CallState.CONNECTED -> {
                    dialerStatusHint.text = "In Call with $remoteNumber"
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_GREEN))
                }
                SipEngine.CallState.CALLING, SipEngine.CallState.RINGING -> {
                    dialerStatusHint.text = "$message ($remoteNumber)"
                    dialerStatusHint.setTextColor(Color.parseColor(COLOR_AMBER))
                }
                else -> {}
            }
        }
    }

    override fun onIncomingCall(callerNumber: String) {
        runOnUiThread {
            incomingCallerText.text = callerNumber
            incomingCallCard.visibility = View.VISIBLE
        }
    }

    private fun appendLog(log: String) {
        runOnUiThread {
            sipLogsText.append(log + "\n\n")
            logsScrollView.post { logsScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun onSipLog(log: String) {
        appendLog(log)
    }

    private fun requestAppPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_NETWORK_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 101)
        }
    }

    private fun findGateway(): String? {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (intf in interfaces) {
                val addresses = Collections.list(intf.inetAddresses)
                for (addr in addresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val bytes = addr.address
                        val candidate = "${bytes[0].toInt() and 0xff}.${bytes[1].toInt() and 0xff}.${bytes[2].toInt() and 0xff}.1"
                        try {
                            java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(candidate, 8080), 300) }
                            return candidate
                        } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(callTimerRunnable)
        mainHandler.removeCallbacks(telemetryRunnable)
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
    }
}
