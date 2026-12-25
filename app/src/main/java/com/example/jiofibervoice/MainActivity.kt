package com.example.jiofibervoice

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.ContactsContract
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.example.jiofibervoice.ui.AmbientMeshView
import com.example.jiofibervoice.ui.OpticalOrbDrawable
import com.example.jiofibervoice.ui.WaveformOrbView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    // Root & System Inset Views
    private lateinit var rootLayout: FrameLayout
    private lateinit var topAppBar: LinearLayout
    private lateinit var ambientMeshMain: AmbientMeshView
    private lateinit var ambientMeshInCall: AmbientMeshView

    // Top Navigation & Status Indicator
    private lateinit var topAppTitle: TextView
    private lateinit var layoutStatusContainer: View
    private lateinit var viewStatusDot: View
    private lateinit var topStatusBadge: TextView
    private lateinit var bottomNavBar: View
    private lateinit var navDialerBtn: View
    private lateinit var navRecentsBtn: View
    private lateinit var navContactsBtn: View
    private lateinit var navSettingsBtn: View
    private lateinit var pillNavDialer: View
    private lateinit var pillNavRecents: View
    private lateinit var pillNavContacts: View
    private lateinit var pillNavSettings: View
    private lateinit var navDialerIcon: ImageView
    private lateinit var navRecentsIcon: ImageView
    private lateinit var navContactsIcon: ImageView
    private lateinit var navSettingsIcon: ImageView
    private lateinit var navDialerText: TextView
    private lateinit var navRecentsText: TextView
    private lateinit var navContactsText: TextView
    private lateinit var navSettingsText: TextView

    // View Containers (Main Tabs & Sub-screens)
    private lateinit var viewDialer: View
    private lateinit var viewRecents: View
    private lateinit var viewContacts: View
    private lateinit var viewSettings: View
    private lateinit var viewVoiceServiceSetup: ScrollView
    private lateinit var viewVoiceServiceSetupInner: View
    private lateinit var viewDiagnostics: ScrollView
    private lateinit var viewDiagnosticsInner: View
    private lateinit var viewSettingsInner: View
    private lateinit var btnQuickReconnect: Button
    private lateinit var viewInCallFrame: View
    private lateinit var viewInCall: View

    // 1. Dialer Views
    private lateinit var dialNumberEdit: EditText
    private lateinit var dialerNameHint: TextView
    private lateinit var dialerAddToContacts: TextView
    private lateinit var dialerMatchesCard: View
    private lateinit var dialerMatchesListView: ListView
    private lateinit var btnBackspace: ImageView
    private lateinit var btnCall: ImageButton

    // 2. Recents Views
    private lateinit var layoutRecentsEmpty: View
    private lateinit var btnOpenDialerFromRecents: TextView
    private lateinit var recentsListView: ListView
    private lateinit var btnClearRecents: TextView

    // 3. Contacts Views
    private lateinit var contactSearchEdit: EditText
    private lateinit var btnSearchClear: ImageView
    private lateinit var layoutContactsEmpty: View
    private lateinit var contactsListView: ListView
    private lateinit var contactsEmptyText: TextView

    // 4. Settings & Sub-screen Navigation Views
    private lateinit var layoutThemeRow: View
    private lateinit var textCurrentTheme: TextView
    private lateinit var layoutAudioRoutingRow: View
    private lateinit var layoutBgCallingRow: View
    private lateinit var layoutProviderRow: View
    private lateinit var layoutVoiceSetupRow: View
    private lateinit var layoutDiagnosticsRow: View
    private lateinit var btnBackFromVoiceSetup: ImageView
    private lateinit var btnBackFromDiagnostics: ImageView

    // Settings / Voice Setup Content
    private lateinit var btnProviderJio: Button
    private lateinit var btnProviderGeneric: Button
    private lateinit var textActiveProviderDesc: TextView
    private lateinit var layoutJioSettings: View
    private lateinit var layoutGenericSettings: View
    private lateinit var editGenericServer: EditText
    private lateinit var editGenericPort: EditText
    private lateinit var editGenericTransport: EditText
    private lateinit var editGenericUser: EditText
    private lateinit var editGenericPassword: EditText
    private lateinit var btnSaveGenericSip: Button

    private lateinit var settingsAccountSummary: TextView
    private lateinit var btnReconnectService: Button
    private lateinit var btnClearStoredProfile: Button
    private lateinit var gatewayIpEdit: EditText
    private lateinit var btnDiscoverGw: Button
    private lateinit var macInfoText: TextView
    private lateinit var btnCheckDirect: Button
    private lateinit var btnRequestOtp: Button
    private lateinit var otpInputEdit: EditText
    private lateinit var btnVerifyOtp: Button
    private lateinit var otpResultText: TextView

    // Diagnostics Content
    private lateinit var diagMicDetailsText: TextView
    private lateinit var diagRtpMetricsText: TextView
    private lateinit var diagSipStatusText: TextView
    private lateinit var headerDiagnosticsToggle: View
    private lateinit var diagnosticsContentLayout: View
    private lateinit var diagnosticsToggleIcon: ImageView
    private lateinit var sipLogsText: TextView
    private lateinit var btnCopyLogs: TextView
    private lateinit var btnClearLogs: TextView
    private lateinit var logsScrollView: ScrollView

    // 5. In-Call Overlay Views
    private lateinit var inCallStageContainer: View
    private lateinit var inCallConferenceBar: View
    private lateinit var inCallConferenceSummary: TextView
    private lateinit var btnConfSwap: Button
    private lateinit var btnConfMerge: Button
    private lateinit var btnConfEndSecondary: Button
    private lateinit var btnHideDtmf: View
    private lateinit var btnInCallAdd: View
    private lateinit var inCallWaveformOrb: WaveformOrbView
    private lateinit var inCallAvatarText: TextView
    private lateinit var inCallContactName: TextView
    private lateinit var inCallRemoteText: TextView
    private lateinit var inCallStatusText: TextView
    private lateinit var inCallTimerText: TextView
    private lateinit var inCallCodecBadge: TextView
    private lateinit var inCallDtmfContainer: View
    private lateinit var inCallDtmfDigitsText: TextView
    private lateinit var btnInCallMute: View
    private lateinit var textInCallMute: TextView
    private lateinit var iconInCallMute: ImageView
    private lateinit var btnInCallSpeaker: View
    private lateinit var textInCallSpeaker: TextView
    private lateinit var iconInCallSpeaker: ImageView
    private lateinit var btnInCallBluetooth: View
    private lateinit var textInCallBluetooth: TextView
    private lateinit var iconInCallBluetooth: ImageView
    private lateinit var btnInCallKeypad: View
    private lateinit var btnInCallHold: View
    private lateinit var textInCallHold: TextView
    private lateinit var btnInCallMore: View
    private lateinit var btnInCallEnd: ImageButton

    // 6. Incoming Call Modal
    private lateinit var incomingCallCard: View
    private lateinit var incomingCallerName: TextView
    private lateinit var incomingCallerText: TextView
    private lateinit var btnAnswerCall: ImageButton
    private lateinit var btnDeclineCall: ImageButton

    // Core Managers & Services
    private lateinit var callController: CallController
    private var gatewayClient: JioGatewayClient? = null
    private var isServiceBound = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentActiveTab = 0
    private var diagnosticsExpanded = true
    private var wasCallActive = false
    private var statusDotAnimator: ObjectAnimator? = null

    private var pendingMicAction: (() -> Unit)? = null
    private val REQ_CODE_MIC = 201

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isServiceBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isServiceBound = false
        }
    }

    private val uiRefreshRunnable = object : Runnable {
        override fun run() {
            refreshReactiveUi()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        callController = CallController.getInstance(this)
        VoiceConnectionService.registerPhoneAccount(this)

        initViews()
        applyOpticalOrbs()
        setupWindowInsets()
        setupBackNavigation()
        setupNavigation()
        setupDialer()
        setupRecents()
        setupContacts()
        setupSettings()
        setupInCallControls()
        setupIncomingCallHandler()

        requestAppPermissions()

        val gwIp = gatewayIpEdit.text.toString().trim()
        gatewayClient = JioGatewayClient(this, gwIp)
        macInfoText.text = "Device App ID (MAC): ${gatewayClient!!.clientMac} (tap to reset)"

        refreshStoredAccountSummary()
        ensureServiceStarted()

        // Background auto-discovery for gateway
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

    override fun onResume() {
        super.onResume()
        ambientMeshMain.startAmbient()
        if (viewInCallFrame.visibility == View.VISIBLE) {
            ambientMeshInCall.startAmbient()
            inCallWaveformOrb.start()
        }
        mainHandler.post(uiRefreshRunnable)
        refreshRecentsList()
        refreshContactsList()
        refreshStoredAccountSummary()

        // Always ensure SIP session is healthy when reopening app (zero cache-clear needed)
        val cfg = SipConfig.loadFromPrefs(this)
        if (cfg != null) {
            callController.ensureConnected()
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(uiRefreshRunnable)
        ambientMeshMain.stopAmbient()
        ambientMeshInCall.stopAmbient()
        inCallWaveformOrb.stop()
        stopStatusDotPulse()
    }

    private fun applyOpticalOrbs() {
        val callOrb = {
            OpticalOrbDrawable(
                topColor = Color.parseColor("#35E08E"),
                coreColor = Color.parseColor("#13AD66"),
                bottomColor = Color.parseColor("#0B7846"),
                glowColor = Color.parseColor("#18C778")
            )
        }
        val hangupOrb = {
            OpticalOrbDrawable(
                topColor = Color.parseColor("#FF6A5C"),
                coreColor = Color.parseColor("#EB352B"),
                bottomColor = Color.parseColor("#AD1F18"),
                glowColor = Color.parseColor("#FF453A")
            )
        }
        btnCall.background = callOrb()
        btnAnswerCall.background = callOrb()
        btnInCallEnd.background = hangupOrb()
        btnDeclineCall.background = hangupOrb()
    }

    private fun isNightMode(): Boolean {
        val mask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mask == Configuration.UI_MODE_NIGHT_YES
    }

    private fun updateSystemBarIconAppearance(forceDarkSurface: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val lightIconsOnDark = forceDarkSurface || isNightMode()
        controller.isAppearanceLightStatusBars = !lightIconsOnDark
        controller.isAppearanceLightNavigationBars = !lightIconsOnDark
    }

    private fun initViews() {
        rootLayout = findViewById(R.id.rootLayout)
        topAppBar = findViewById(R.id.topAppBar)
        topAppTitle = findViewById(R.id.topAppTitle)
        val brand = SpannableString("vani.").apply {
            setSpan(
                ForegroundColorSpan(getColor(R.color.signal_dot)),
                4, 5,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        topAppTitle.text = brand
        ambientMeshMain = findViewById(R.id.ambientMeshMain)
        ambientMeshInCall = findViewById(R.id.ambientMeshInCall)
        ambientMeshMain.mode = AmbientMeshView.Mode.DIALER
        ambientMeshInCall.mode = AmbientMeshView.Mode.INCALL
        layoutStatusContainer = findViewById(R.id.layoutStatusContainer)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        topStatusBadge = findViewById(R.id.topStatusBadge)
        bottomNavBar = findViewById(R.id.bottomNavBar)

        navDialerBtn = findViewById(R.id.navDialerBtn)
        navRecentsBtn = findViewById(R.id.navRecentsBtn)
        navContactsBtn = findViewById(R.id.navContactsBtn)
        navSettingsBtn = findViewById(R.id.navSettingsBtn)

        pillNavDialer = findViewById(R.id.pillNavDialer)
        pillNavRecents = findViewById(R.id.pillNavRecents)
        pillNavContacts = findViewById(R.id.pillNavContacts)
        pillNavSettings = findViewById(R.id.pillNavSettings)

        navDialerIcon = findViewById(R.id.navDialerIcon)
        navRecentsIcon = findViewById(R.id.navRecentsIcon)
        navContactsIcon = findViewById(R.id.navContactsIcon)
        navSettingsIcon = findViewById(R.id.navSettingsIcon)

        navDialerText = findViewById(R.id.navDialerText)
        navRecentsText = findViewById(R.id.navRecentsText)
        navContactsText = findViewById(R.id.navContactsText)
        navSettingsText = findViewById(R.id.navSettingsText)

        viewDialer = findViewById(R.id.viewDialer)
        viewRecents = findViewById(R.id.viewRecents)
        viewContacts = findViewById(R.id.viewContacts)
        viewSettings = findViewById(R.id.viewSettings)
        viewVoiceServiceSetup = findViewById(R.id.viewVoiceServiceSetup)
        viewVoiceServiceSetupInner = findViewById(R.id.viewVoiceServiceSetupInner)
        viewDiagnostics = findViewById(R.id.viewDiagnostics)
        viewDiagnosticsInner = findViewById(R.id.viewDiagnosticsInner)
        viewSettingsInner = findViewById(R.id.viewSettingsInner)
        btnQuickReconnect = findViewById(R.id.btnQuickReconnect)
        viewInCallFrame = findViewById(R.id.viewInCallFrame)
        viewInCall = findViewById(R.id.viewInCall)

        dialNumberEdit = findViewById(R.id.dialNumberEdit)
        dialerNameHint = findViewById(R.id.dialerNameHint)
        dialerAddToContacts = findViewById(R.id.dialerAddToContacts)
        dialerMatchesCard = findViewById(R.id.dialerMatchesCard)
        dialerMatchesListView = findViewById(R.id.dialerMatchesListView)
        btnBackspace = findViewById(R.id.btnBackspace)
        btnCall = findViewById(R.id.btnCall)

        layoutRecentsEmpty = findViewById(R.id.layoutRecentsEmpty)
        btnOpenDialerFromRecents = findViewById(R.id.btnOpenDialerFromRecents)
        recentsListView = findViewById(R.id.recentsListView)
        btnClearRecents = findViewById(R.id.btnClearRecents)

        contactSearchEdit = findViewById(R.id.contactSearchEdit)
        btnSearchClear = findViewById(R.id.btnSearchClear)
        layoutContactsEmpty = findViewById(R.id.layoutContactsEmpty)
        contactsListView = findViewById(R.id.contactsListView)
        contactsEmptyText = findViewById(R.id.contactsEmptyText)

        layoutThemeRow = findViewById(R.id.layoutThemeRow)
        textCurrentTheme = findViewById(R.id.textCurrentTheme)
        layoutAudioRoutingRow = findViewById(R.id.layoutAudioRoutingRow)
        layoutBgCallingRow = findViewById(R.id.layoutBgCallingRow)
        layoutProviderRow = findViewById(R.id.layoutProviderRow)
        layoutVoiceSetupRow = findViewById(R.id.layoutVoiceSetupRow)
        layoutDiagnosticsRow = findViewById(R.id.layoutDiagnosticsRow)
        btnBackFromVoiceSetup = findViewById(R.id.btnBackFromVoiceSetup)
        btnBackFromDiagnostics = findViewById(R.id.btnBackFromDiagnostics)

        btnProviderJio = findViewById(R.id.btnProviderJio)
        btnProviderGeneric = findViewById(R.id.btnProviderGeneric)
        textActiveProviderDesc = findViewById(R.id.textActiveProviderDesc)
        layoutJioSettings = findViewById(R.id.layoutJioSettings)
        layoutGenericSettings = findViewById(R.id.layoutGenericSettings)
        editGenericServer = findViewById(R.id.editGenericServer)
        editGenericPort = findViewById(R.id.editGenericPort)
        editGenericTransport = findViewById(R.id.editGenericTransport)
        editGenericUser = findViewById(R.id.editGenericUser)
        editGenericPassword = findViewById(R.id.editGenericPassword)
        btnSaveGenericSip = findViewById(R.id.btnSaveGenericSip)

        settingsAccountSummary = findViewById(R.id.settingsAccountSummary)
        btnReconnectService = findViewById(R.id.btnReconnectService)
        btnClearStoredProfile = findViewById(R.id.btnClearStoredProfile)
        gatewayIpEdit = findViewById(R.id.gatewayIpEdit)
        btnDiscoverGw = findViewById(R.id.btnDiscoverGw)
        macInfoText = findViewById(R.id.macInfoText)
        btnCheckDirect = findViewById(R.id.btnCheckDirect)
        btnRequestOtp = findViewById(R.id.btnRequestOtp)
        otpInputEdit = findViewById(R.id.otpInputEdit)
        btnVerifyOtp = findViewById(R.id.btnVerifyOtp)
        otpResultText = findViewById(R.id.otpResultText)

        diagMicDetailsText = findViewById(R.id.diagMicDetailsText)
        diagRtpMetricsText = findViewById(R.id.diagRtpMetricsText)
        diagSipStatusText = findViewById(R.id.diagSipStatusText)
        headerDiagnosticsToggle = findViewById(R.id.headerDiagnosticsToggle)
        diagnosticsContentLayout = findViewById(R.id.diagnosticsContentLayout)
        diagnosticsToggleIcon = findViewById(R.id.diagnosticsToggleIcon)
        sipLogsText = findViewById(R.id.sipLogsText)
        btnCopyLogs = findViewById(R.id.btnCopyLogs)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        logsScrollView = findViewById(R.id.logsScrollView)

        inCallStageContainer = findViewById(R.id.inCallStageContainer)
        inCallConferenceBar = findViewById(R.id.inCallConferenceBar)
        inCallConferenceSummary = findViewById(R.id.inCallConferenceSummary)
        btnConfSwap = findViewById(R.id.btnConfSwap)
        btnConfMerge = findViewById(R.id.btnConfMerge)
        btnConfEndSecondary = findViewById(R.id.btnConfEndSecondary)
        btnHideDtmf = findViewById(R.id.btnHideDtmf)
        btnInCallAdd = findViewById(R.id.btnInCallAdd)
        inCallWaveformOrb = findViewById(R.id.inCallWaveformOrb)
        inCallAvatarText = findViewById(R.id.inCallAvatarText)
        inCallContactName = findViewById(R.id.inCallContactName)
        inCallRemoteText = findViewById(R.id.inCallRemoteText)
        inCallStatusText = findViewById(R.id.inCallStatusText)
        inCallTimerText = findViewById(R.id.inCallTimerText)
        inCallCodecBadge = findViewById(R.id.inCallCodecBadge)
        inCallDtmfContainer = findViewById(R.id.inCallDtmfContainer)
        inCallDtmfDigitsText = findViewById(R.id.inCallDtmfDigitsText)
        btnInCallMute = findViewById(R.id.btnInCallMute)
        textInCallMute = findViewById(R.id.textInCallMute)
        iconInCallMute = findViewById(R.id.iconInCallMute)
        btnInCallSpeaker = findViewById(R.id.btnInCallSpeaker)
        textInCallSpeaker = findViewById(R.id.textInCallSpeaker)
        iconInCallSpeaker = findViewById(R.id.iconInCallSpeaker)
        btnInCallBluetooth = findViewById(R.id.btnInCallBluetooth)
        textInCallBluetooth = findViewById(R.id.textInCallBluetooth)
        iconInCallBluetooth = findViewById(R.id.iconInCallBluetooth)
        btnInCallKeypad = findViewById(R.id.btnInCallKeypad)
        btnInCallHold = findViewById(R.id.btnInCallHold)
        textInCallHold = findViewById(R.id.textInCallHold)
        btnInCallMore = findViewById(R.id.btnInCallMore)
        btnInCallEnd = findViewById(R.id.btnInCallEnd)

        incomingCallCard = findViewById(R.id.incomingCallCard)
        incomingCallerName = findViewById(R.id.incomingCallerName)
        incomingCallerText = findViewById(R.id.incomingCallerText)
        btnAnswerCall = findViewById(R.id.btnAnswerCall)
        btnDeclineCall = findViewById(R.id.btnDeclineCall)
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val density = resources.displayMetrics.density

            // Dynamic padding for Top App Bar to clear status bar
            topAppBar.setPadding(
                topAppBar.paddingLeft,
                systemBars.top + (10 * density).toInt(),
                topAppBar.paddingRight,
                (10 * density).toInt()
            )

            // Dynamic top margin for floating Incoming Call banner so it clears status bar
            (incomingCallCard.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val side = (16 * density).toInt()
                lp.setMargins(side, systemBars.top + (12 * density).toInt(), side, side)
                incomingCallCard.layoutParams = lp
            }

            // Dynamic padding for Bottom Nav Bar to clear navigation bar / gesture pill
            bottomNavBar.setPadding(
                bottomNavBar.paddingLeft,
                (6 * density).toInt(),
                bottomNavBar.paddingRight,
                systemBars.bottom + (6 * density).toInt()
            )

            // In-Call Full Overlay accounts for both top and bottom insets
            viewInCall.setPadding(
                viewInCall.paddingLeft,
                systemBars.top + (16 * density).toInt(),
                viewInCall.paddingRight,
                systemBars.bottom + (24 * density).toInt()
            )

            // Preserve horizontal and top padding on ScrollView inner containers so nothing clips
            val bottomPadding = systemBars.bottom
            val hPad = (24 * density).toInt()
            val topPad = (12 * density).toInt()
            val baseBottom = (28 * density).toInt()
            viewVoiceServiceSetupInner.setPadding(hPad, topPad, hPad, baseBottom + bottomPadding)
            viewDiagnosticsInner.setPadding(hPad, topPad, hPad, baseBottom + bottomPadding)
            viewSettingsInner.setPadding(0, topPad, 0, baseBottom + bottomPadding)
            recentsListView.setPadding(0, 0, 0, bottomPadding)
            contactsListView.setPadding(0, 0, 0, bottomPadding)

            insets
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    viewVoiceServiceSetup.visibility == View.VISIBLE || viewDiagnostics.visibility == View.VISIBLE -> {
                        hideSubScreen()
                    }
                    callController.callState.value in listOf(
                        SipEngine.CallState.CALLING,
                        SipEngine.CallState.RINGING,
                        SipEngine.CallState.CONNECTED
                    ) -> {
                        // Move task to back: Call audio & RTP continue running seamlessly in background
                        moveTaskToBack(true)
                    }
                    currentActiveTab != 0 -> {
                        switchTab(0)
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun setupIncomingCallHandler() {
        callController.onIncomingCallListener = { caller ->
            runOnUiThread {
                val name = callController.contacts.resolveContactName(caller) ?: caller
                incomingCallerName.text = name
                incomingCallerText.text = caller
                if (incomingCallCard.visibility != View.VISIBLE) {
                    incomingCallCard.visibility = View.VISIBLE
                    incomingCallCard.alpha = 0f
                    incomingCallCard.translationY = -48f
                    incomingCallCard.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(260L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
            }
        }
    }

    private fun setupNavigation() {
        navDialerBtn.setOnClickListener { switchTab(0) }
        navRecentsBtn.setOnClickListener { switchTab(1) }
        navContactsBtn.setOnClickListener { switchTab(2) }
        navSettingsBtn.setOnClickListener { switchTab(3) }

        findViewById<View>(R.id.layoutStatusContainer)?.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val cfg = SipConfig.loadFromPrefs(this)
            if (cfg != null) {
                Toast.makeText(this, "Reconnecting Vani...", Toast.LENGTH_SHORT).show()
                ensureServiceStarted()
                callController.forceReconnect("Status tap")
            } else {
                Toast.makeText(this, "Pair your Jio gateway in Settings", Toast.LENGTH_SHORT).show()
                switchTab(3)
            }
        }

        switchTab(0)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTactilePress(view: View, pressedScale: Float = 0.93f, withHaptic: Boolean = true) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (withHaptic) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(95L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(170L)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                }
            }
            false
        }
    }

    private fun animateViewEntrance(target: View) {
        target.alpha = 0f
        target.translationY = 18f
        target.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun startPulseAnimations() {
        ambientMeshInCall.startAmbient()
        inCallWaveformOrb.start()
    }

    private fun stopPulseAnimations() {
        ambientMeshInCall.stopAmbient()
        inCallWaveformOrb.stop()
    }

    private fun startStatusDotPulse() {
        if (statusDotAnimator?.isRunning == true) return
        statusDotAnimator = ObjectAnimator.ofFloat(viewStatusDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 700L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopStatusDotPulse() {
        statusDotAnimator?.cancel()
        statusDotAnimator = null
        viewStatusDot.alpha = 1f
    }

    private fun switchTab(tabIndex: Int) {
        val prevTab = currentActiveTab
        currentActiveTab = tabIndex
        viewVoiceServiceSetup.visibility = View.GONE
        viewDiagnostics.visibility = View.GONE

        val isCallActive = callController.callState.value in listOf(
            SipEngine.CallState.CALLING,
            SipEngine.CallState.RINGING,
            SipEngine.CallState.CONNECTED
        )

        if (isCallActive) {
            viewInCallFrame.visibility = View.VISIBLE
            viewDialer.visibility = View.GONE
            viewRecents.visibility = View.GONE
            viewContacts.visibility = View.GONE
            viewSettings.visibility = View.GONE
            bottomNavBar.visibility = View.GONE
            updateSystemBarIconAppearance(forceDarkSurface = true)
        } else {
            viewInCallFrame.visibility = View.GONE
            bottomNavBar.visibility = View.VISIBLE
            viewDialer.visibility = if (tabIndex == 0) View.VISIBLE else View.GONE
            viewRecents.visibility = if (tabIndex == 1) View.VISIBLE else View.GONE
            viewContacts.visibility = if (tabIndex == 2) View.VISIBLE else View.GONE
            viewSettings.visibility = if (tabIndex == 3) View.VISIBLE else View.GONE
            updateSystemBarIconAppearance(forceDarkSurface = false)

            if (prevTab != tabIndex) {
                val activeView = when (tabIndex) {
                    0 -> viewDialer
                    1 -> viewRecents
                    2 -> viewContacts
                    else -> viewSettings
                }
                animateViewEntrance(activeView)
            }
        }

        // Minimal monochrome active tab + surgical Leica vermilion dot
        val activeDotRes = R.drawable.bg_tab_dot
        val activeColor = getColor(R.color.text_primary)
        val mutedColor = getColor(R.color.text_muted)

        pillNavDialer.setBackgroundResource(if (tabIndex == 0) activeDotRes else 0)
        pillNavRecents.setBackgroundResource(if (tabIndex == 1) activeDotRes else 0)
        pillNavContacts.setBackgroundResource(if (tabIndex == 2) activeDotRes else 0)
        pillNavSettings.setBackgroundResource(if (tabIndex == 3) activeDotRes else 0)

        navDialerIcon.setColorFilter(if (tabIndex == 0) activeColor else mutedColor)
        navDialerText.setTextColor(if (tabIndex == 0) activeColor else mutedColor)

        navRecentsIcon.setColorFilter(if (tabIndex == 1) activeColor else mutedColor)
        navRecentsText.setTextColor(if (tabIndex == 1) activeColor else mutedColor)

        navContactsIcon.setColorFilter(if (tabIndex == 2) activeColor else mutedColor)
        navContactsText.setTextColor(if (tabIndex == 2) activeColor else mutedColor)

        navSettingsIcon.setColorFilter(if (tabIndex == 3) activeColor else mutedColor)
        navSettingsText.setTextColor(if (tabIndex == 3) activeColor else mutedColor)

        if (tabIndex == 1) refreshRecentsList()
        if (tabIndex == 2) refreshContactsList()
    }

    private fun showSubScreen(subView: View) {
        viewVoiceServiceSetup.visibility = if (subView == viewVoiceServiceSetup) View.VISIBLE else View.GONE
        viewDiagnostics.visibility = if (subView == viewDiagnostics) View.VISIBLE else View.GONE
        viewSettings.visibility = View.GONE
        viewDialer.visibility = View.GONE
        viewRecents.visibility = View.GONE
        viewContacts.visibility = View.GONE
        animateViewEntrance(subView)
    }

    private fun hideSubScreen() {
        viewVoiceServiceSetup.visibility = View.GONE
        viewDiagnostics.visibility = View.GONE
        switchTab(3)
    }

    private fun setupDialer() {
        val keyMap = mapOf(
            R.id.key1 to '1', R.id.key2 to '2', R.id.key3 to '3',
            R.id.key4 to '4', R.id.key5 to '5', R.id.key6 to '6',
            R.id.key7 to '7', R.id.key8 to '8', R.id.key9 to '9',
            R.id.keyStar to '*', R.id.key0 to '0', R.id.keyHash to '#'
        )

        for ((id, char) in keyMap) {
            val keyView = findViewById<View>(id)
            attachTactilePress(keyView, pressedScale = 0.92f)
            keyView.setOnClickListener {
                appendDialDigit(char.toString())
            }
        }

        attachTactilePress(btnCall, pressedScale = 0.94f)
        attachTactilePress(btnBackspace, pressedScale = 0.90f)

        findViewById<View>(R.id.key0).setOnLongClickListener {
            appendDialDigit("+")
            true
        }

        btnBackspace.setOnClickListener {
            val current = dialNumberEdit.text.toString()
            if (current.isNotEmpty()) {
                val pos = dialNumberEdit.selectionStart
                if (pos > 0) {
                    val updated = current.substring(0, pos - 1) + current.substring(pos)
                    dialNumberEdit.setText(updated)
                    dialNumberEdit.setSelection(pos - 1)
                } else {
                    dialNumberEdit.setText(current.dropLast(1))
                    dialNumberEdit.setSelection(dialNumberEdit.text.length)
                }
            }
        }

        btnBackspace.setOnLongClickListener {
            dialNumberEdit.setText("")
            true
        }

        dialNumberEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                val num = s?.toString()?.trim() ?: ""
                val showBack = num.isNotEmpty()
                if (showBack && btnBackspace.visibility != View.VISIBLE) {
                    btnBackspace.visibility = View.VISIBLE
                    btnBackspace.alpha = 0f
                    btnBackspace.animate().alpha(1f).setDuration(150L).start()
                } else if (!showBack && btnBackspace.visibility == View.VISIBLE) {
                    btnBackspace.animate().alpha(0f).setDuration(120L).withEndAction {
                        if (dialNumberEdit.text.isNullOrBlank()) btnBackspace.visibility = View.INVISIBLE
                    }.start()
                }
                val sizeSp = when {
                    num.length <= 9 -> 44f
                    num.length <= 12 -> 38f
                    num.length <= 16 -> 31f
                    else -> 25f
                }
                dialNumberEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                dialerAddToContacts.visibility = if (showBack) View.VISIBLE else View.GONE
                updateDialerMatches(num)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        dialerNameHint.setOnClickListener {
            val num = dialNumberEdit.text.toString().trim()
            if (num.isNotEmpty() && currentDialerMatches.isNotEmpty()) {
                val selected = currentDialerMatches.first()
                dialNumberEdit.setText(selected.number)
                dialNumberEdit.setSelection(dialNumberEdit.text.length)
                dialerNameHint.text = selected.name
                dialerMatchesCard.visibility = View.GONE
                dialerMatchesListView.visibility = View.GONE
            }
        }

        dialerAddToContacts.setOnClickListener {
            val num = dialNumberEdit.text.toString().trim()
            if (num.isNotEmpty()) {
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    type = ContactsContract.Contacts.CONTENT_TYPE
                    putExtra(ContactsContract.Intents.Insert.PHONE, num)
                }
                startActivity(intent)
            }
        }

        btnCall.setOnClickListener {
            val number = dialNumberEdit.text.toString().trim()
            if (number.isNotEmpty()) {
                performWithMicPermission {
                    callController.startCall(number)
                    switchTab(0)
                }
            } else {
                // If input is empty, load most recent dialed number
                val lastOut = callController.callHistory.getRecords().firstOrNull { it.type == CallType.OUTGOING }
                if (lastOut != null) {
                    dialNumberEdit.setText(lastOut.number)
                    dialNumberEdit.setSelection(dialNumberEdit.text.length)
                }
            }
        }
    }

    private var currentDialerMatches = listOf<ContactItem>()
    private var cachedContactsList = listOf<ContactItem>()

    private fun updateDialerMatches(num: String) {
        val digits = num.replace(Regex("""[^\d]"""), "")
        if (digits.isEmpty()) {
            dialerMatchesCard.visibility = View.GONE
            dialerMatchesListView.visibility = View.GONE
            dialerNameHint.text = ""
            currentDialerMatches = emptyList()
            return
        }

        if (cachedContactsList.isEmpty() && callController.contacts.hasContactsPermission()) {
            cachedContactsList = callController.contacts.getContacts("")
        }

        val matches = cachedContactsList.filter { contact ->
            val contactDigits = contact.number.replace(Regex("""[^\d]"""), "")
            contactDigits.contains(digits) || matchesT9(contact.name, digits)
        }.take(8)

        currentDialerMatches = matches

        if (matches.isNotEmpty()) {
            dialerMatchesCard.visibility = View.VISIBLE
            dialerMatchesListView.visibility = View.VISIBLE
            val first = matches.first()
            dialerNameHint.text = if (matches.size == 1) {
                "${first.name} (tap to select)"
            } else {
                "${first.name} (+${matches.size - 1} more - tap to pick)"
            }

            val adapter = object : ArrayAdapter<ContactItem>(this, R.layout.item_contact, matches) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_contact, parent, false)
                    val item = getItem(position) ?: return view

                    val avatarText = view.findViewById<TextView>(R.id.contactAvatarText)
                    val avatarImage = view.findViewById<ImageView>(R.id.contactAvatarImage)
                    val name = view.findViewById<TextView>(R.id.contactNameText)
                    val number = view.findViewById<TextView>(R.id.contactNumberText)
                    val callBtn = view.findViewById<ImageView>(R.id.contactCallBtn)

                    if (!item.photoUri.isNullOrBlank()) {
                        try {
                            avatarImage.setImageURI(Uri.parse(item.photoUri))
                            avatarImage.visibility = View.VISIBLE
                            avatarText.visibility = View.GONE
                        } catch (_: Exception) {
                            avatarText.text = AvatarHelper.getInitials(item.name)
                            avatarText.background = AvatarHelper.createAvatarDrawable(item.name)
                            avatarImage.visibility = View.GONE
                            avatarText.visibility = View.VISIBLE
                        }
                    } else {
                        avatarText.text = AvatarHelper.getInitials(item.name)
                        avatarText.background = AvatarHelper.createAvatarDrawable(item.name)
                        avatarImage.visibility = View.GONE
                        avatarText.visibility = View.VISIBLE
                    }

                    name.text = item.name
                    number.text = item.number

                    view.setOnClickListener {
                        dialNumberEdit.setText(item.number)
                        dialNumberEdit.setSelection(dialNumberEdit.text.length)
                        dialerNameHint.text = item.name
                        dialerMatchesCard.visibility = View.GONE
                        dialerMatchesListView.visibility = View.GONE
                    }

                    callBtn.setOnClickListener {
                        dialNumberEdit.setText(item.number)
                        performWithMicPermission {
                            callController.startCall(item.number)
                            switchTab(0)
                        }
                    }

                    return view
                }
            }
            dialerMatchesListView.adapter = adapter
        } else {
            dialerMatchesCard.visibility = View.GONE
            dialerMatchesListView.visibility = View.GONE
            val resolved = callController.contacts.resolveContactName(num)
            dialerNameHint.text = resolved ?: "Prefix with 0 or +91 for mobile"
        }
    }

    private fun matchesT9(name: String, digits: String): Boolean {
        if (name.isBlank() || digits.isBlank()) return false
        val t9Map = mapOf(
            '2' to "abc",
            '3' to "def",
            '4' to "ghi",
            '5' to "jkl",
            '6' to "mno",
            '7' to "pqrs",
            '8' to "tuv",
            '9' to "wxyz",
            '0' to "0+",
            '1' to "1"
        )
        val nameDigits = buildString {
            for (ch in name.lowercase(Locale.ROOT)) {
                val digit = t9Map.entries.firstOrNull { it.value.contains(ch) }?.key
                if (digit != null) {
                    append(digit)
                } else if (ch.isWhitespace()) {
                    append(' ')
                }
            }
        }
        return nameDigits.contains(digits) || nameDigits.split(' ').any { it.startsWith(digits) }
    }

    private fun appendDialDigit(digit: String) {
        val current = dialNumberEdit.text.toString()
        val pos = dialNumberEdit.selectionStart
        val updated = current.substring(0, pos) + digit + current.substring(pos)
        dialNumberEdit.setText(updated)
        dialNumberEdit.setSelection(pos + digit.length)
    }

    private fun setupRecents() {
        btnOpenDialerFromRecents.setOnClickListener {
            switchTab(0)
        }

        btnClearRecents.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear History")
                .setMessage("Delete all call records?")
                .setPositiveButton("Clear") { _, _ ->
                    callController.callHistory.clearHistory()
                    refreshRecentsList()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun refreshRecentsList() {
        val records = callController.callHistory.getRecords()
        if (records.isEmpty()) {
            layoutRecentsEmpty.visibility = View.VISIBLE
            recentsListView.visibility = View.GONE
        } else {
            layoutRecentsEmpty.visibility = View.GONE
            recentsListView.visibility = View.VISIBLE

            val sdf = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
            val adapter = object : ArrayAdapter<CallRecord>(this, R.layout.item_recent_call, records) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_recent_call, parent, false)
                    val item = getItem(position) ?: return view

                    val avatarText = view.findViewById<TextView>(R.id.recentAvatarText)
                    val avatarImage = view.findViewById<ImageView>(R.id.recentAvatarImage)
                    val iconView = view.findViewById<ImageView>(R.id.recentTypeIcon)
                    val titleView = view.findViewById<TextView>(R.id.recentTitleText)
                    val subtitleView = view.findViewById<TextView>(R.id.recentSubtitleText)
                    val callBtn = view.findViewById<ImageView>(R.id.recentCallBtn)

                    val target = item.name ?: item.number
                    avatarText.text = AvatarHelper.getInitials(target)
                    avatarText.background = AvatarHelper.createAvatarDrawable(target)
                    avatarImage.visibility = View.GONE
                    avatarText.visibility = View.VISIBLE

                    when (item.type) {
                        CallType.OUTGOING -> {
                            iconView.setImageResource(R.drawable.ic_call_outgoing)
                            iconView.setColorFilter(getColor(R.color.text_secondary))
                        }
                        CallType.INCOMING -> {
                            iconView.setImageResource(R.drawable.ic_call_incoming)
                            iconView.setColorFilter(getColor(R.color.call_green))
                        }
                        CallType.MISSED -> {
                            iconView.setImageResource(R.drawable.ic_call_missed)
                            iconView.setColorFilter(getColor(R.color.hangup_red))
                        }
                        CallType.REJECTED -> {
                            iconView.setImageResource(R.drawable.ic_phone_hangup)
                            iconView.setColorFilter(getColor(R.color.hangup_red))
                        }
                    }

                    titleView.text = item.name ?: item.number
                    titleView.setTextColor(
                        getColor(
                            if (item.type == CallType.MISSED || item.type == CallType.REJECTED) R.color.hangup_red
                            else R.color.text_primary
                        )
                    )
                    val typeName = item.type.name.lowercase().replaceFirstChar { it.uppercase() }
                    val durStr = if (item.durationSec > 0) " · %02d:%02d".format(item.durationSec / 60, item.durationSec % 60) else ""
                    subtitleView.text = "$typeName · ${sdf.format(Date(item.timestamp))}$durStr"

                    view.setOnClickListener {
                        dialNumberEdit.setText(item.number)
                        performWithMicPermission {
                            callController.startCall(item.number)
                            switchTab(0)
                        }
                    }

                    callBtn.setOnClickListener {
                        dialNumberEdit.setText(item.number)
                        performWithMicPermission {
                            callController.startCall(item.number)
                            switchTab(0)
                        }
                    }

                    return view
                }
            }
            recentsListView.adapter = adapter
        }
    }

    private fun setupContacts() {
        btnSearchClear.setOnClickListener {
            contactSearchEdit.setText("")
        }

        contactSearchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                val q = s?.toString() ?: ""
                btnSearchClear.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                refreshContactsList(q)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun refreshContactsList(query: String = "") {
        val contacts = callController.contacts.getContacts(query)
        if (query.isEmpty()) {
            cachedContactsList = contacts
        }
        if (contacts.isEmpty()) {
            layoutContactsEmpty.visibility = View.VISIBLE
            contactsEmptyText.text = if (callController.contacts.hasContactsPermission()) {
                if (query.isNotBlank()) "No contacts matching \"$query\"" else "No contacts found"
            } else {
                "Grant Contacts permission to browse your contacts list"
            }
            contactsListView.visibility = View.GONE
        } else {
            layoutContactsEmpty.visibility = View.GONE
            contactsListView.visibility = View.VISIBLE

            val adapter = object : ArrayAdapter<ContactItem>(this, R.layout.item_contact, contacts) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_contact, parent, false)
                    val item = getItem(position) ?: return view

                    val avatarText = view.findViewById<TextView>(R.id.contactAvatarText)
                    val avatarImage = view.findViewById<ImageView>(R.id.contactAvatarImage)
                    val name = view.findViewById<TextView>(R.id.contactNameText)
                    val number = view.findViewById<TextView>(R.id.contactNumberText)
                    val callBtn = view.findViewById<ImageView>(R.id.contactCallBtn)

                    if (!item.photoUri.isNullOrBlank()) {
                        try {
                            avatarImage.setImageURI(Uri.parse(item.photoUri))
                            avatarImage.visibility = View.VISIBLE
                            avatarText.visibility = View.GONE
                        } catch (_: Exception) {
                            avatarText.text = AvatarHelper.getInitials(item.name)
                            avatarText.background = AvatarHelper.createAvatarDrawable(item.name)
                            avatarImage.visibility = View.GONE
                            avatarText.visibility = View.VISIBLE
                        }
                    } else {
                        avatarText.text = AvatarHelper.getInitials(item.name)
                        avatarText.background = AvatarHelper.createAvatarDrawable(item.name)
                        avatarImage.visibility = View.GONE
                        avatarText.visibility = View.VISIBLE
                    }

                    name.text = item.name
                    number.text = item.number

                    view.setOnClickListener {
                        dialNumberEdit.setText(item.number)
                        performWithMicPermission {
                            callController.startCall(item.number)
                            switchTab(0)
                        }
                    }

                    callBtn.setOnClickListener {
                        dialNumberEdit.setText(item.number)
                        performWithMicPermission {
                            callController.startCall(item.number)
                            switchTab(0)
                        }
                    }

                    return view
                }
            }
            contactsListView.adapter = adapter
        }
    }

    private fun setupSettings() {
        layoutThemeRow.setOnClickListener {
            val modes = AppThemeMode.values()
            val titles = modes.map { it.title }.toTypedArray()
            val currentMode = ThemeManager.getTheme(this)
            val checkedItem = modes.indexOf(currentMode)

            AlertDialog.Builder(this)
                .setTitle("Choose Theme")
                .setSingleChoiceItems(titles, checkedItem) { dialog, which ->
                    val selected = modes[which]
                    ThemeManager.setTheme(this, selected)
                    textCurrentTheme.text = selected.title
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        textCurrentTheme.text = ThemeManager.getTheme(this).title

        layoutAudioRoutingRow.setOnClickListener {
            val routes = arrayOf("Earpiece", "Speaker", "Bluetooth")
            val currentRoute = callController.audioManagerHelper.currentRoute
            val checked = when (currentRoute) {
                AudioRoute.EARPIECE -> 0
                AudioRoute.SPEAKER -> 1
                AudioRoute.BLUETOOTH -> 2
                else -> 0
            }
            AlertDialog.Builder(this)
                .setTitle("Audio Routing")
                .setSingleChoiceItems(routes, checked) { dialog, which ->
                    when (which) {
                        0 -> callController.audioManagerHelper.setSpeakerphone(false)
                        1 -> callController.audioManagerHelper.setSpeakerphone(true)
                        2 -> callController.audioManagerHelper.setBluetooth(true)
                    }
                    dialog.dismiss()
                }
                .setNegativeButton("Close", null)
                .show()
        }

        layoutBgCallingRow.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Background Calling")
                .setMessage("Vani runs an active Foreground Service during calls so your audio and microphone continue uninterrupted when you switch apps or lock your screen. When Wi-Fi returns or the app reopens, Vani automatically re-registers without clearing data.")
                .setPositiveButton("OK", null)
                .show()
        }

        layoutProviderRow.setOnClickListener {
            showSubScreen(viewVoiceServiceSetup)
        }

        layoutVoiceSetupRow.setOnClickListener {
            showSubScreen(viewVoiceServiceSetup)
        }

        layoutDiagnosticsRow.setOnClickListener {
            showSubScreen(viewDiagnostics)
        }

        btnBackFromVoiceSetup.setOnClickListener {
            hideSubScreen()
        }

        btnBackFromDiagnostics.setOnClickListener {
            hideSubScreen()
        }

        btnProviderJio.setOnClickListener {
            callController.providerManager.setActiveProvider(ProviderType.JIO_FIBER)
            updateProviderUi()
        }

        btnProviderGeneric.setOnClickListener {
            callController.providerManager.setActiveProvider(ProviderType.GENERIC_SIP)
            updateProviderUi()
        }

        btnSaveGenericSip.setOnClickListener {
            val srv = editGenericServer.text.toString().trim()
            val port = editGenericPort.text.toString().trim().toIntOrNull() ?: 5060
            val transport = editGenericTransport.text.toString().trim()
            val user = editGenericUser.text.toString().trim()
            val pass = editGenericPassword.text.toString().trim()

            if (srv.isBlank() || user.isBlank()) {
                Toast.makeText(this, "Please enter server and username", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val cfg = GenericSipConfig(
                server = srv,
                port = port,
                transport = transport,
                username = user,
                password = pass
            )
            GenericSipConfig.saveToPrefs(this, cfg)
            callController.activeProvider.start()
            Toast.makeText(this, "Generic SIP account saved & connecting...", Toast.LENGTH_SHORT).show()
        }

        updateProviderUi()

        btnQuickReconnect.setOnClickListener {
            val cfg = SipConfig.loadFromPrefs(this)
            if (cfg != null) {
                ensureServiceStarted()
                callController.forceReconnect("Settings quick reconnect")
                Toast.makeText(this, "Refreshing SIP session...", Toast.LENGTH_SHORT).show()
            } else {
                showSubScreen(viewVoiceServiceSetup)
            }
        }

        btnReconnectService.setOnClickListener {
            val cfg = SipConfig.loadFromPrefs(this)
            if (cfg != null) {
                ensureServiceStarted()
                callController.forceReconnect("Setup reconnect button")
                Toast.makeText(this, "Refreshing SIP session...", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "No saved profile. Please pair below.", Toast.LENGTH_SHORT).show()
            }
        }

        btnClearStoredProfile.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear Account")
                .setMessage("Remove stored voice credentials?")
                .setPositiveButton("Clear") { _, _ ->
                    SipConfig.clearPrefs(this)
                    gatewayClient?.cookie = null
                    callController.sipEngine.stop()
                    refreshStoredAccountSummary()
                    Toast.makeText(this, "Stored profile cleared", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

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
                    otpResultText.text = "Gateway detected: $ip"
                }
            }.start()
        }

        macInfoText.setOnClickListener {
            val newMac = gatewayClient?.resetAppIdentifier()
            macInfoText.text = "Device App ID (MAC): $newMac (tap to reset)"
            otpResultText.text = "Reset App ID to: $newMac"
        }

        btnCheckDirect.setOnClickListener {
            val ip = gatewayIpEdit.text.toString().trim()
            if (ip.isNotEmpty()) gatewayClient?.gatewayIp = ip

            otpResultText.text = "Checking direct authorization..."
            btnCheckDirect.isEnabled = false
            Thread {
                try {
                    val client = gatewayClient ?: return@Thread
                    val r = client.checkDirectProvisioning(useEthBypass = true)
                    if (r.body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                        val cfg = SipConfigParser.parse(r.body, client.gatewayIp)
                        cfg.saveToPrefs(this@MainActivity)
                        runOnUiThread {
                            btnCheckDirect.isEnabled = true
                            otpResultText.setTextColor(getColor(R.color.call_green))
                            otpResultText.text = "Direct authorization successful! Linked: +${cfg.cleanUsername}"
                            refreshStoredAccountSummary()
                            callController.sipEngine.start(cfg)
                            switchTab(0)
                        }
                    } else {
                        runOnUiThread {
                            btnCheckDirect.isEnabled = true
                            otpResultText.setTextColor(getColor(R.color.text_secondary))
                            otpResultText.text = "Not pre-whitelisted (HTTP ${r.status}). Tap 'Send SMS OTP' below."
                        }
                    }
                } catch (e: Exception) {
                    val err = e.message ?: e.javaClass.simpleName
                    runOnUiThread {
                        btnCheckDirect.isEnabled = true
                        otpResultText.setTextColor(getColor(R.color.hangup_red))
                        otpResultText.text = "Direct check error: $err"
                    }
                }
            }.start()
        }

        btnRequestOtp.setOnClickListener {
            val ip = gatewayIpEdit.text.toString().trim()
            if (ip.isNotEmpty()) gatewayClient?.gatewayIp = ip

            otpResultText.text = "Requesting SMS verification code..."
            btnRequestOtp.isEnabled = false
            gatewayClient?.cookie = null

            Thread {
                try {
                    val client = gatewayClient ?: return@Thread
                    val r = client.requestOtp()
                    val status = r.status
                    val hasCookie = !client.cookie.isNullOrBlank()
                    val cookieStr = if (hasCookie) "PRESENT" else "ABSENT"
                    val linked = r.headers["x-amn"] ?: "ABSENT"

                    val msg = if (status == 200) {
                        "OTP requested! Cookie: $cookieStr | Linked: $linked\nEnter received OTP and tap 'Verify & Save'."
                    } else {
                        "Router returned HTTP $status (Linked: $linked)"
                    }

                    runOnUiThread {
                        otpResultText.setTextColor(getColor(if (status == 200) R.color.call_green else R.color.hangup_red))
                        otpResultText.text = msg
                        btnRequestOtp.isEnabled = true
                    }
                } catch (e: Exception) {
                    val err = e.message ?: e.javaClass.simpleName
                    runOnUiThread {
                        otpResultText.setTextColor(getColor(R.color.hangup_red))
                        otpResultText.text = "Request error: $err"
                        btnRequestOtp.isEnabled = true
                    }
                }
            }.start()
        }

        btnVerifyOtp.setOnClickListener {
            val ip = gatewayIpEdit.text.toString().trim()
            val otp = otpInputEdit.text.toString().trim()
            if (ip.isNotEmpty()) gatewayClient?.gatewayIp = ip

            if (otp.isEmpty()) {
                Toast.makeText(this, "Please enter OTP first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            otpResultText.text = "Verifying code with router..."
            btnVerifyOtp.isEnabled = false

            Thread {
                try {
                    val client = gatewayClient ?: JioGatewayClient(this@MainActivity, ip).also { gatewayClient = it }
                    val res = client.verifyOtp(otp)
                    val body = res.body

                    if (body.contains("<wap-provisioningdoc", ignoreCase = true)) {
                        val cfg = SipConfigParser.parse(body, client.gatewayIp)
                        cfg.saveToPrefs(this@MainActivity)

                        runOnUiThread {
                            btnVerifyOtp.isEnabled = true
                            otpResultText.setTextColor(getColor(R.color.call_green))
                            otpResultText.text = "Paired successfully! Registered: +${cfg.cleanUsername}"
                            refreshStoredAccountSummary()
                            callController.sipEngine.start(cfg)
                            switchTab(0)
                        }
                    } else {
                        runOnUiThread {
                            btnVerifyOtp.isEnabled = true
                            otpResultText.setTextColor(getColor(R.color.hangup_red))
                            otpResultText.text = "Verification failed (HTTP ${res.status}). Check OTP code."
                        }
                    }
                } catch (e: Exception) {
                    val err = e.message ?: e.javaClass.simpleName
                    runOnUiThread {
                        btnVerifyOtp.isEnabled = true
                        otpResultText.setTextColor(getColor(R.color.hangup_red))
                        otpResultText.text = "Verification error: $err"
                    }
                }
            }.start()
        }

        headerDiagnosticsToggle.setOnClickListener {
            diagnosticsExpanded = !diagnosticsExpanded
            diagnosticsContentLayout.visibility = if (diagnosticsExpanded) View.VISIBLE else View.GONE
            diagnosticsToggleIcon.rotation = if (diagnosticsExpanded) 180f else 0f
        }

        btnCopyLogs.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("SIP Logs", sipLogsText.text.toString())
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Logs copied", Toast.LENGTH_SHORT).show()
        }

        btnClearLogs.setOnClickListener {
            callController.clearLogs()
            sipLogsText.text = "-- Cleared --\n"
        }
    }

    private fun setupInCallControls() {
        attachTactilePress(btnInCallMute, pressedScale = 0.92f)
        attachTactilePress(btnInCallSpeaker, pressedScale = 0.92f)
        attachTactilePress(btnInCallBluetooth, pressedScale = 0.92f)
        attachTactilePress(btnInCallHold, pressedScale = 0.92f)
        attachTactilePress(btnInCallKeypad, pressedScale = 0.92f)
        attachTactilePress(btnInCallAdd, pressedScale = 0.92f)
        attachTactilePress(btnInCallMore, pressedScale = 0.92f)
        attachTactilePress(btnInCallEnd, pressedScale = 0.92f)
        attachTactilePress(btnAnswerCall, pressedScale = 0.93f)
        attachTactilePress(btnDeclineCall, pressedScale = 0.93f)

        btnInCallMute.setOnClickListener {
            val muted = callController.toggleMute()
            textInCallMute.text = if (muted) "Unmute" else "Mute"
            (btnInCallMute as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (muted) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallMute.setTextColor(getColor(if (muted) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            iconInCallMute.setColorFilter(getColor(if (muted) R.color.in_call_active_icon else R.color.in_call_text_primary))
        }

        btnInCallSpeaker.setOnClickListener {
            val speaker = callController.toggleSpeaker()
            textInCallSpeaker.text = if (speaker) "Earpiece" else "Speaker"
            (btnInCallSpeaker as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (speaker) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallSpeaker.setTextColor(getColor(if (speaker) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            iconInCallSpeaker.setColorFilter(getColor(if (speaker) R.color.in_call_active_icon else R.color.in_call_text_primary))
        }

        btnInCallBluetooth.setOnClickListener {
            val route = callController.audioManagerHelper.currentRoute
            val turnOnBt = route != AudioRoute.BLUETOOTH
            callController.audioManagerHelper.setBluetooth(turnOnBt)
            val isBt = callController.audioManagerHelper.currentRoute == AudioRoute.BLUETOOTH
            textInCallBluetooth.text = if (isBt) "BT On" else "Bluetooth"
            (btnInCallBluetooth as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (isBt) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallBluetooth.setTextColor(getColor(if (isBt) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            iconInCallBluetooth.setColorFilter(getColor(if (isBt) R.color.in_call_active_icon else R.color.in_call_text_primary))
        }

        btnInCallHold.setOnClickListener {
            val held = callController.toggleHold()
            textInCallHold.text = if (held) "Unhold" else "Hold"
            (btnInCallHold as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (held) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallHold.setTextColor(getColor(if (held) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            findViewById<ImageView>(R.id.iconInCallHold)?.setColorFilter(getColor(if (held) R.color.in_call_active_icon else R.color.in_call_text_primary))
        }

        btnInCallKeypad.setOnClickListener {
            val showDtmf = inCallDtmfContainer.visibility != View.VISIBLE
            inCallDtmfContainer.visibility = if (showDtmf) View.VISIBLE else View.GONE
            inCallStageContainer.visibility = if (showDtmf) View.GONE else View.VISIBLE
        }

        btnHideDtmf.setOnClickListener {
            inCallDtmfContainer.visibility = View.GONE
            inCallStageContainer.visibility = View.VISIBLE
        }

        btnInCallAdd.setOnClickListener {
            showAddParticipantDialog()
        }

        btnConfSwap.setOnClickListener {
            callController.swapCalls()
        }

        btnConfMerge.setOnClickListener {
            callController.mergeConference()
            Toast.makeText(this, "Merging calls into conference...", Toast.LENGTH_SHORT).show()
        }

        btnConfEndSecondary.setOnClickListener {
            callController.endSecondaryCall()
        }

        btnInCallMore.setOnClickListener {
            val diag = callController.rtpDiagnostics.value
            val providerName = callController.activeProvider.displayName
            val dur = callController.callDurationSec.value
            val align = if (diag.isOctetAligned) "Octet-Aligned" else "Bandwidth-Efficient"
            AlertDialog.Builder(this)
                .setTitle("Call Information")
                .setMessage("Provider: $providerName\n" +
                        "Remote: ${callController.activeRemoteNumber.value}\n" +
                        "Duration: ${dur / 60}m ${dur % 60}s\n" +
                        "Codec: ${diag.currentCodec} (${diag.currentAmrMode}, $align)\n" +
                        "Local Endpoint: ${diag.currentLocalRtpEndpoint}\n" +
                        "Remote Endpoint: ${diag.currentRemoteRtpEndpoint}\n" +
                        "TX Packets: ${diag.txPackets} | RX Packets: ${diag.rxPackets}\n" +
                        "Packet Loss: ${diag.packetLoss} | Sequence Gaps: ${diag.sequenceGaps}\n" +
                        "Jitter: ${String.format(Locale.ROOT, "%.2f", diag.jitterMs)} ms")
                .setPositiveButton("OK", null)
                .show()
        }

        btnInCallEnd.setOnClickListener {
            callController.endCall()
            switchTab(currentActiveTab)
        }

        // In-call DTMF key mappings
        val dtmfMap = mapOf(
            R.id.dtmf1 to '1', R.id.dtmf2 to '2', R.id.dtmf3 to '3',
            R.id.dtmf4 to '4', R.id.dtmf5 to '5', R.id.dtmf6 to '6',
            R.id.dtmf7 to '7', R.id.dtmf8 to '8', R.id.dtmf9 to '9',
            R.id.dtmfStar to '*', R.id.dtmf0 to '0', R.id.dtmfHash to '#'
        )

        for ((id, char) in dtmfMap) {
            val dtmfBtn = findViewById<Button>(id)
            attachTactilePress(dtmfBtn, pressedScale = 0.90f)
            dtmfBtn.setOnClickListener {
                callController.sendDtmf(char)
                inCallDtmfDigitsText.append(char.toString())
            }
        }

        btnAnswerCall.setOnClickListener {
            performWithMicPermission {
                incomingCallCard.visibility = View.GONE
                callController.answerCall()
                switchTab(currentActiveTab)
            }
        }

        btnDeclineCall.setOnClickListener {
            incomingCallCard.visibility = View.GONE
            callController.declineCall()
            switchTab(currentActiveTab)
        }
    }

    private fun showAddParticipantDialog() {
        val input = EditText(this).apply {
            hint = "Enter phone number"
            inputType = InputType.TYPE_CLASS_PHONE
            setPadding(48, 36, 48, 36)
        }
        AlertDialog.Builder(this)
            .setTitle("Add call")
            .setMessage("Line 1 will be placed on hold while dialing the 2nd participant.")
            .setView(input)
            .setPositiveButton("Call") { _, _ ->
                val target = input.text.toString().trim()
                if (target.isNotEmpty()) {
                    callController.addCall(target)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun performWithMicPermission(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            AlertDialog.Builder(this)
                .setTitle("Microphone Permission Required")
                .setMessage("Vani requires microphone access to transmit your voice during phone calls.")
                .setPositiveButton("Grant Permission") { _, _ ->
                    pendingMicAction = action
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_CODE_MIC)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun refreshReactiveUi() {
        val regState = callController.registrationState.value
        val callState = callController.callState.value
        val remoteNum = callController.activeRemoteNumber.value
        val callerName = callController.activeCallerName.value
        val durationSec = callController.callDurationSec.value

        // Bare minimal status dot + quiet label
        when (regState) {
            SipEngine.RegistrationState.REGISTERED -> {
                stopStatusDotPulse()
                viewStatusDot.setBackgroundResource(R.drawable.bg_status_dot_green)
                topStatusBadge.text = "Ready"
                topStatusBadge.setTextColor(getColor(R.color.text_secondary))
            }
            SipEngine.RegistrationState.REGISTERING -> {
                viewStatusDot.setBackgroundResource(R.drawable.bg_status_dot_amber)
                topStatusBadge.text = "Connecting"
                topStatusBadge.setTextColor(getColor(R.color.text_secondary))
                startStatusDotPulse()
            }
            else -> {
                stopStatusDotPulse()
                viewStatusDot.setBackgroundResource(R.drawable.bg_status_dot_red)
                topStatusBadge.text = "Offline"
                topStatusBadge.setTextColor(getColor(R.color.text_muted))
            }
        }

        // Call State Transition
        val isCallActive = callState in listOf(
            SipEngine.CallState.CALLING,
            SipEngine.CallState.RINGING,
            SipEngine.CallState.CONNECTED
        )

        if (isCallActive) {
            stopStatusDotPulse()
            viewStatusDot.setBackgroundResource(R.drawable.bg_status_dot_green)
            topStatusBadge.text = "In call"
            topStatusBadge.setTextColor(getColor(R.color.text_primary))

            if (!wasCallActive) {
                viewInCallFrame.visibility = View.VISIBLE
                animateViewEntrance(viewInCallFrame)
                startPulseAnimations()
                updateSystemBarIconAppearance(forceDarkSurface = true)
            }
            wasCallActive = true

            viewDialer.visibility = View.GONE
            viewRecents.visibility = View.GONE
            viewContacts.visibility = View.GONE
            viewSettings.visibility = View.GONE
            viewVoiceServiceSetup.visibility = View.GONE
            viewDiagnostics.visibility = View.GONE
            bottomNavBar.visibility = View.GONE

            val displayName = if (!callerName.isNullOrBlank()) callerName else remoteNum
            inCallContactName.text = displayName
            inCallRemoteText.text = remoteNum
            inCallAvatarText.text = AvatarHelper.getInitials(displayName)
            inCallAvatarText.background = AvatarHelper.createAvatarDrawable(displayName)

            val hasSec = callController.hasSecondaryCall.value
            val isConf = callController.isConferenceActive.value
            val activeLine = callController.activeLineIndex.value
            val secNum = callController.secondaryRemoteNumber.value
            val secName = callController.secondaryCallerName.value ?: secNum
            val secState = callController.secondaryCallState.value

            if (hasSec) {
                inCallConferenceBar.visibility = View.VISIBLE
                val secLabel = if (secState == SipEngine.CallState.CONNECTED) {
                    if (isConf) "Conference · $displayName + $secName"
                    else if (activeLine == 1) "Line 2 active · $secName (Line 1 held)"
                    else "Line 1 active · Line 2 held ($secName)"
                } else {
                    "Line 2 ${secState.name.lowercase()} · $secName"
                }
                inCallConferenceSummary.text = secLabel
                btnConfSwap.isEnabled = (secState == SipEngine.CallState.CONNECTED)
                btnConfSwap.alpha = if (btnConfSwap.isEnabled) 1f else 0.45f
                btnConfMerge.isEnabled = (secState == SipEngine.CallState.CONNECTED && !isConf)
                btnConfMerge.alpha = if (btnConfMerge.isEnabled) 1f else 0.45f
                btnConfMerge.text = if (isConf) "Merged" else "Merge"
            } else {
                inCallConferenceBar.visibility = View.GONE
            }

            inCallStatusText.text = when {
                isConf -> "Conference"
                callState == SipEngine.CallState.CALLING -> "Calling"
                callState == SipEngine.CallState.RINGING -> "Ringing"
                callState == SipEngine.CallState.CONNECTED -> "Connected"
                else -> ""
            }

            val mins = durationSec / 60
            val secs = durationSec % 60
            inCallTimerText.text = String.format(Locale.ROOT, "%02d:%02d", mins, secs)

            val diag = callController.rtpDiagnostics.value
            val align = if (diag.isOctetAligned) "OA" else "BE"
            inCallCodecBadge.text = "${diag.currentCodec} · ${diag.sampleRate / 1000} kHz · $align"

            val isMuted = callController.isMuted.value
            val isHeld = callController.isHeld.value
            inCallWaveformOrb.state = when {
                isHeld -> WaveformOrbView.VisualizerState.HELD
                isMuted -> WaveformOrbView.VisualizerState.MUTED
                callState == SipEngine.CallState.RINGING -> WaveformOrbView.VisualizerState.RINGING
                callState == SipEngine.CallState.CALLING -> WaveformOrbView.VisualizerState.CALLING
                else -> WaveformOrbView.VisualizerState.CONNECTED
            }

            (btnInCallMute as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (isMuted) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallMute.text = if (isMuted) "Unmute" else "Mute"
            textInCallMute.setTextColor(getColor(if (isMuted) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            iconInCallMute.setColorFilter(getColor(if (isMuted) R.color.in_call_active_icon else R.color.in_call_text_primary))

            val isSpeaker = callController.isSpeakerOn.value
            (btnInCallSpeaker as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (isSpeaker) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallSpeaker.text = if (isSpeaker) "Earpiece" else "Speaker"
            textInCallSpeaker.setTextColor(getColor(if (isSpeaker) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            iconInCallSpeaker.setColorFilter(getColor(if (isSpeaker) R.color.in_call_active_icon else R.color.in_call_text_primary))

            val isBt = callController.audioManagerHelper.currentRoute == AudioRoute.BLUETOOTH
            (btnInCallBluetooth as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (isBt) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallBluetooth.text = if (isBt) "BT On" else "Bluetooth"
            textInCallBluetooth.setTextColor(getColor(if (isBt) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            iconInCallBluetooth.setColorFilter(getColor(if (isBt) R.color.in_call_active_icon else R.color.in_call_text_primary))

            (btnInCallHold as? ViewGroup)?.getChildAt(0)?.setBackgroundResource(if (isHeld) R.drawable.bg_in_call_control_active else R.drawable.bg_in_call_control)
            textInCallHold.text = if (isHeld) "Unhold" else "Hold"
            textInCallHold.setTextColor(getColor(if (isHeld) R.color.in_call_text_primary else R.color.in_call_text_secondary))
            findViewById<ImageView>(R.id.iconInCallHold)?.setColorFilter(getColor(if (isHeld) R.color.in_call_active_icon else R.color.in_call_text_primary))
        } else {
            if (wasCallActive) {
                wasCallActive = false
                stopPulseAnimations()
                viewInCallFrame.visibility = View.GONE
                inCallDtmfDigitsText.text = ""
                inCallDtmfContainer.visibility = View.GONE
                inCallStageContainer.visibility = View.VISIBLE
                inCallConferenceBar.visibility = View.GONE
                bottomNavBar.visibility = View.VISIBLE
                updateSystemBarIconAppearance(forceDarkSurface = false)
                switchTab(currentActiveTab)
            }
            if (incomingCallCard.visibility == View.VISIBLE && callState != SipEngine.CallState.RINGING) {
                incomingCallCard.visibility = View.GONE
            }
        }

        // Live Microphone & FGS Lifecycle Diagnostics
        val micDiag = callController.getMicrophoneDiagnostics()
        val micSummary = buildString {
            append("Permission:  ").append(if (micDiag.permissionGranted) "GRANTED" else "DENIED").append("\n")
            append("Service:     ").append(micDiag.serviceState).append("\n")
            append("AudioRecord: ").append(micDiag.audioRecordState).append("\n")
            append("Audio Focus: ").append(micDiag.audioFocusState).append("\n")
            append("Audio Route: ").append(micDiag.audioRoute).append("\n")
            append("Encoder:     ").append(micDiag.encoderState).append(" (").append(micDiag.encoderFrames).append(" frames)\n")
            append("RTP Packets: TX ").append(micDiag.rtpTxPackets).append(" | RX ").append(micDiag.rtpRxPackets)
        }
        diagMicDetailsText.text = micSummary

        // Diagnostics Card Updates
        val diag = callController.rtpDiagnostics.value
        val rtpSummary = buildString {
            append("Remote: ").append(diag.currentRemoteRtpEndpoint).append("\n")
            append("Local:  ").append(diag.currentLocalRtpEndpoint).append("\n")
            append("Codec:  ").append(diag.currentCodec)
            append(if (diag.isOctetAligned) " (Octet-Aligned)" else " (Bandwidth-Efficient)").append("\n")
            append("Rate:   ").append(diag.sampleRate).append(" Hz\n")
            append("Mode:   ").append(diag.currentAmrMode).append("\n")
            append("Packets:TX ").append(diag.txPackets).append(" | RX ").append(diag.rxPackets).append("\n")
            append(String.format(Locale.ROOT, "Bytes:  TX %.1f KB | RX %.1f KB\n", diag.txBytes / 1024.0, diag.rxBytes / 1024.0))
            append("Loss:   ").append(diag.packetLoss).append(" lost | ").append(diag.sequenceGaps).append(" gaps\n")
            append(String.format(Locale.ROOT, "Jitter: %.2f ms\n", diag.jitterMs))
            append("Errors: Dec: ").append(diag.decoderErrors).append(" | Enc: ").append(diag.encoderErrors)
        }
        diagRtpMetricsText.text = rtpSummary

        val cfg = SipConfig.loadFromPrefs(this)
        val sipSummary = buildString {
            append("State:     ").append(regState.name).append("\n")
            append("Call:      ").append(callState.name).append("\n")
            append("Registrar: ").append(cfg?.proxyHost ?: "None").append(":").append(cfg?.proxyPort ?: 5068).append(" (TLS)\n")
            append("Account:   +").append(cfg?.cleanUsername ?: "None").append("@").append(cfg?.realm ?: "None")
        }
        diagSipStatusText.text = sipSummary

        // Update logs if changed (with sensitive secret redaction)
        val logs = callController.sipLogs.value
        if (logs.isNotEmpty()) {
            val tail = logs.takeLast(50).joinToString("\n\n") { sanitizeLog(it) }
            if (sipLogsText.text.toString() != tail) {
                sipLogsText.text = tail
            }
        }
    }

    private fun sanitizeLog(raw: String): String {
        return raw
            .replace(Regex("""response="[^"]+"""", RegexOption.IGNORE_CASE), "response=\"***REDACTED***\"")
            .replace(Regex("""nonce="[^"]+"""", RegexOption.IGNORE_CASE), "nonce=\"***REDACTED***\"")
            .replace(Regex("""password="[^"]+"""", RegexOption.IGNORE_CASE), "password=\"***REDACTED***\"")
            .replace(Regex("""(Cookie|Set-Cookie):\s*[^\r\n]+""", RegexOption.IGNORE_CASE), "$1: ***REDACTED***")
            .replace(Regex("""otp=\d+""", RegexOption.IGNORE_CASE), "otp=******")
    }

    private fun updateProviderUi() {
        val isJio = callController.activeProvider.type == ProviderType.JIO_FIBER
        val activeColor = getColor(R.color.text_primary)
        val inactiveColor = getColor(R.color.text_muted)

        if (isJio) {
            btnProviderJio.setBackgroundResource(R.drawable.bg_seg_selected)
            btnProviderJio.setTextColor(activeColor)
            btnProviderGeneric.background = null
            btnProviderGeneric.setTextColor(inactiveColor)
            layoutJioSettings.visibility = View.VISIBLE
            layoutGenericSettings.visibility = View.GONE
            textActiveProviderDesc.text = "Jio Fiber Voice · IMS SIP/TLS"
        } else {
            btnProviderGeneric.setBackgroundResource(R.drawable.bg_seg_selected)
            btnProviderGeneric.setTextColor(activeColor)
            btnProviderJio.background = null
            btnProviderJio.setTextColor(inactiveColor)
            layoutJioSettings.visibility = View.GONE
            layoutGenericSettings.visibility = View.VISIBLE
            textActiveProviderDesc.text = "Generic SIP Provider"

            val gCfg = GenericSipConfig.loadFromPrefs(this)
            if (gCfg != null) {
                editGenericServer.setText(gCfg.server)
                editGenericPort.setText(gCfg.port.toString())
                editGenericTransport.setText(gCfg.transport)
                editGenericUser.setText(gCfg.username)
                editGenericPassword.setText(gCfg.password)
            }
        }
    }

    private fun refreshStoredAccountSummary() {
        val cfg = SipConfig.loadFromPrefs(this)
        if (cfg != null) {
            settingsAccountSummary.text = "Registered: +${cfg.cleanUsername}\nRealm: ${cfg.realm}\nGateway: ${cfg.proxyHost}:${cfg.proxyPort}"
            if (cfg.gatewayIp.isNotBlank()) {
                gatewayIpEdit.setText(cfg.gatewayIp)
            }
        } else {
            settingsAccountSummary.text = "No voice account stored.\nPair your device with the gateway below."
        }
        updateProviderUi()
    }

    private var lastServiceStartTimeMs = 0L

    private fun ensureServiceStarted() {
        lastServiceStartTimeMs = System.currentTimeMillis()
        try {
            val serviceIntent = Intent(this, SipService::class.java).apply {
                action = SipService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    startForegroundService(serviceIntent)
                } catch (_: Exception) {
                    startService(serviceIntent)
                }
            } else {
                startService(serviceIntent)
            }
            bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (_: Exception) {}
    }

    private fun requestAppPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        }

        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 101)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CODE_MIC) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                pendingMicAction?.invoke()
            } else {
                Toast.makeText(this, "Microphone permission is required to place calls.", Toast.LENGTH_SHORT).show()
            }
            pendingMicAction = null
        }
        refreshContactsList()
        refreshRecentsList()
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
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
    }
}
