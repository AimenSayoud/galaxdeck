package com.aymen.dexbridge.android.service

import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import com.aymen.dexbridge.android.GalaxDeckCompanionApp
import com.aymen.dexbridge.android.notification.AppNotificationCategory
import com.aymen.dexbridge.android.notification.AppNotificationSeverity
import com.aymen.dexbridge.android.notification.DexNotificationManager
import com.aymen.dexbridge.android.telemetry.DeviceTelemetryReader
import com.aymen.dexbridge.shared.domain.ConnectionState
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BridgeForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var telemetryJob: Job? = null
    private var incomingJob: Job? = null
    private var stateJob: Job? = null
    private var audioStateJob: Job? = null
    private var bonjourJob: Job? = null
    private var lastConnectionState: ConnectionState? = null
    private var lastNotifSignature: String? = null
    private var clipboardManager: ClipboardManager? = null
    private var lastSyncedClip: String? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallbackRegistered = false
    private var wifiCallbackRegistered = false

    private val localNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val app = application as? GalaxDeckCompanionApp ?: return
            app.bonjourDiscovery.restartDiscovery()
            app.bridgeClient.onNetworkChanged(app.isWifiOrEthernetActive())
        }

        override fun onLost(network: Network) {
            val app = application as? GalaxDeckCompanionApp ?: return
            app.bridgeClient.onNetworkChanged(app.isWifiOrEthernetActive())
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val app = application as? GalaxDeckCompanionApp ?: return
            app.bonjourDiscovery.restartDiscovery()
            app.bridgeClient.onNetworkChanged(app.isWifiOrEthernetActive())
        }

        override fun onLost(network: Network) {
            val app = application as? GalaxDeckCompanionApp ?: return
            app.bridgeClient.onNetworkChanged(app.isWifiOrEthernetActive())
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val app = application as? GalaxDeckCompanionApp ?: return
            val isLocal = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            app.bridgeClient.onNetworkChanged(isLocal)
        }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        val app = application as? GalaxDeckCompanionApp ?: return@OnPrimaryClipChangedListener
        pushLocalClipboardIfChanged(app)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as GalaxDeckCompanionApp
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        val host = intent?.getStringExtra(EXTRA_HOST) ?: prefs.getString("host", null)
        val port = intent?.getIntExtra(EXTRA_PORT, BridgeMessage.DEFAULT_PORT)
            ?: prefs.getInt("port", BridgeMessage.DEFAULT_PORT)
        val token = intent?.getStringExtra(EXTRA_TOKEN) ?: prefs.getString("token", null)
        val remoteUrl = intent?.getStringExtra(EXTRA_REMOTE_URL) ?: prefs.getString("remote_url", null)
        val macName = prefs.getString("mac_name", null)
        val hasSavedPairing = !token.isNullOrBlank() && (!host.isNullOrBlank() || !remoteUrl.isNullOrBlank())

        app.notificationManager.ensureChannels()
        val initialNotif = app.notificationManager.buildConnectionNotification(
            state = app.bridgeClient.connectionState.value,
            pairedMacName = macName,
            macTelemetry = _macTelemetry.value,
            activeTransferCount = app.fileTransferManager.activeTransfers.value.size,
            hasSavedPairing = hasSavedPairing,
            mirroredCount = DexNotificationListener.mirroredCount.value
        )

        val startedOk = runCatching {
            startForeground(DexNotificationManager.NOTIF_CONNECTION_ID, initialNotif)
        }.isSuccess
        if (!startedOk) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!token.isNullOrBlank()) {
            app.bridgeClient.setPairingToken(token)
        }
        if (!macName.isNullOrBlank()) {
            app.bridgeClient.setMacName(macName)
        }
        app.bridgeClient.setCandidateHosts(app.savedCandidateHosts())
        if (!remoteUrl.isNullOrBlank()) {
            app.bridgeClient.setRemoteWssUrl(remoteUrl)
        }

        val userDisconnected = prefs.getBoolean("user_disconnected", false)
        val explicitStart = intent?.getBooleanExtra(EXTRA_USER_INITIATED, false) == true
        if (explicitStart) {
            prefs.edit().putBoolean("user_disconnected", false).apply()
        }

        if (hasSavedPairing && (!userDisconnected || explicitStart)) {
            app.bridgeClient.connect(host.orEmpty(), port, remoteUrl)
        }

        registerClipboardListener()
        registerNetworkCallback()
        startBonjourMonitor(app)
        startTelemetryLoop(app)
        startIncomingListener(app)
        observeConnectionState(app)
        observeAudioState(app)
        return START_STICKY
    }

    private fun startBonjourMonitor(app: GalaxDeckCompanionApp) {
        app.bonjourDiscovery.startDiscovery()
        bonjourJob?.cancel()
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        bonjourJob = serviceScope.launch {
            app.bonjourDiscovery.discoveredHosts.collect { hosts ->
                val userDisconnected = prefs.getBoolean("user_disconnected", false)
                val token = prefs.getString("token", null)
                if (userDisconnected || token.isNullOrBlank()) return@collect
                val mac = hosts.firstOrNull() ?: return@collect
                val remote = prefs.getString("remote_url", null)
                val state = app.bridgeClient.connectionState.value
                prefs.edit().putString("host", mac.host).putInt("port", mac.port).apply()
                app.bridgeClient.setCandidateHosts(app.savedCandidateHosts())
                when (state) {
                    is ConnectionState.Disconnected -> {
                        app.bridgeClient.connect(mac.host, mac.port, remote, force = true)
                    }
                    is ConnectionState.Error -> if (!state.isAuthError) {
                        app.bridgeClient.connect(mac.host, mac.port, remote, force = true)
                    }
                    is ConnectionState.Connecting -> if (state.host != mac.host) {
                        app.bridgeClient.connect(mac.host, mac.port, remote, force = true)
                    }
                    is ConnectionState.Connected -> if (state.isRemote) {
                        app.bridgeClient.onNetworkChanged(true)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        if (!networkCallbackRegistered) {
            runCatching {
                cm.registerDefaultNetworkCallback(networkCallback)
                networkCallbackRegistered = true
            }
        }
        // Also watch local Wi-Fi / Samsung Hotspot (`swlan0`) networks that don't provide INTERNET capability.
        if (!wifiCallbackRegistered) {
            runCatching {
                val request = android.net.NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, localNetworkCallback)
                wifiCallbackRegistered = true
            }
        }
    }

    private fun registerClipboardListener() {
        if (clipboardManager != null) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboardManager = cm
        runCatching { cm.addPrimaryClipChangedListener(clipListener) }
    }

    private fun pushLocalClipboardIfChanged(app: GalaxDeckCompanionApp) {
        if (app.bridgeClient.connectionState.value !is ConnectionState.Connected) return
        val cm = clipboardManager ?: return
        val text = runCatching {
            cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        if (text.isEmpty() || text == lastSyncedClip) return
        lastSyncedClip = text
        app.bridgeClient.send(
            BridgeMessage.SharePayload(
                kind = BridgeMessage.SharePayload.Kind.CLIPBOARD,
                content = text
            )
        )
    }

    private fun observeConnectionState(app: GalaxDeckCompanionApp) {
        stateJob?.cancel()
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        stateJob = serviceScope.launch {
            combine(
                app.bridgeClient.connectionState,
                app.fileTransferManager.activeTransfers,
                _macTelemetry,
                DexNotificationListener.mirroredCount
            ) { state, transfers, macTel, mirrored ->
                Quad(state, transfers.size, macTel, mirrored)
            }.collect { (state, txCount, macTel, mirrored) ->
                val macName = prefs.getString("mac_name", null)
                val hasPairing = !prefs.getString("token", null).isNullOrBlank()

                // Deduplicate SystemUI binder updates so identical states don't burn CPU.
                val notifSig = "$state|$macName|${macTel?.batteryPercent}|${macTel?.cpuPercent}|$txCount|$hasPairing|$mirrored"
                if (notifSig != lastNotifSignature) {
                    lastNotifSignature = notifSig
                    app.notificationManager.updateConnectionNotification(
                        state = state,
                        pairedMacName = macName,
                        macTelemetry = macTel,
                        activeTransferCount = txCount,
                        hasSavedPairing = hasPairing,
                        mirroredCount = mirrored
                    )
                }

                // Pause mDNS multicast discovery once directly connected on Wi-Fi/hotspot (saves battery).
                if (state is ConnectionState.Connected && !state.isRemote) {
                    app.bonjourDiscovery.stopDiscovery()
                } else if (state !is ConnectionState.Disconnected && !prefs.getBoolean("user_disconnected", false)) {
                    app.bonjourDiscovery.startDiscovery()
                }

                val prev = lastConnectionState
                val stateChanged = prev != state
                lastConnectionState = state
                if (stateChanged && state is ConnectionState.Connected) {
                    val cameFromRemote = prev is ConnectionState.Connected && prev.isRemote
                    val cameFromNonWifi = prev !is ConnectionState.Connected || prev.isRemote
                    // Auto-pull any queued Mac file offers the moment direct Wi-Fi comes up.
                    if (!state.isRemote && cameFromNonWifi) {
                        app.fileTransferManager.retryPendingOffers()
                        if (cameFromRemote) {
                            app.notificationManager.showSmartAlert(
                                title = "Switched to Direct Wi-Fi",
                                body = "Fast local link active (${state.host}). Cloudflare stays on standby.",
                                category = AppNotificationCategory.CONNECTION,
                                severity = AppNotificationSeverity.SUCCESS,
                                stableId = 7001
                            )
                        }
                    } else if (state.isRemote && (prev == null || (prev is ConnectionState.Connected && !prev.isRemote))) {
                        app.notificationManager.showSmartAlert(
                            title = "Switched to Cloudflare",
                            body = "Keeping your Mac connected over encrypted tunnel (${state.host}).",
                            category = AppNotificationCategory.CONNECTION,
                            severity = AppNotificationSeverity.INFO,
                            stableId = 7001
                        )
                    }
                }
            }
        }
    }

    private fun observeAudioState(app: GalaxDeckCompanionApp) {
        audioStateJob?.cancel()
        audioStateJob = serviceScope.launch {
            combine(app.audioStreamClient.state, app.audioStreamClient.mode) { s, m -> s to m }
                .collect { (state, mode) ->
                    app.notificationManager.updateAudioNotification(state, mode)
                }
        }
    }

    private fun startIncomingListener(app: GalaxDeckCompanionApp) {
        incomingJob?.cancel()
        incomingJob = serviceScope.launch(Dispatchers.Main) {
            app.bridgeClient.incomingMessages.collect { msg ->
                when (msg) {
                    is BridgeMessage.SharePayload -> {
                        val content = msg.content.trim()
                        if (content.isNotEmpty() &&
                            (msg.kind == BridgeMessage.SharePayload.Kind.CLIPBOARD ||
                                msg.kind == BridgeMessage.SharePayload.Kind.TEXT ||
                                msg.kind == BridgeMessage.SharePayload.Kind.URL)
                        ) {
                            val isUrl = msg.kind == BridgeMessage.SharePayload.Kind.URL ||
                                content.startsWith("http://") || content.startsWith("https://")
                            lastSyncedClip = content
                            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("GalaxDeck", content))
                            app.notificationManager.showClipboardFromMac(content, isUrl)
                        }
                    }
                    is BridgeMessage.NowPlaying -> {
                        latestNowPlaying = if (msg.isPlaying) msg else null
                        _nowPlaying.value = latestNowPlaying
                    }
                    is BridgeMessage.MacTelemetry -> {
                        _macTelemetry.value = msg
                    }
                    is BridgeMessage.FileOffer -> {
                        app.fileTransferManager.handleFileOffer(msg)
                    }
                    is BridgeMessage.FileReceived -> {
                        app.fileTransferManager.recordAdbFileReceived(msg)
                    }
                    is BridgeMessage.MacAudioStream -> {
                        handleMacAudioStream(app, msg)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun handleMacAudioStream(app: GalaxDeckCompanionApp, msg: BridgeMessage.MacAudioStream) {
        if (!msg.enabled) {
            app.audioStreamClient.stop()
            return
        }
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        val host = app.resolveBestLanHost()
        val token = prefs.getString("token", null)
        if (!host.isNullOrBlank() && !token.isNullOrBlank()) {
            app.audioStreamClient.start(host = host, token = token, port = msg.port)
        }
    }

    private fun startTelemetryLoop(app: GalaxDeckCompanionApp) {
        telemetryJob?.cancel()
        val reader = DeviceTelemetryReader(applicationContext)
        telemetryJob = serviceScope.launch {
            while (isActive) {
                val state = app.bridgeClient.connectionState.value
                val delayMs = when {
                    state is ConnectionState.Connected && !state.isRemote -> 25_000L
                    state is ConnectionState.Connected && state.isRemote -> 45_000L
                    else -> 20_000L
                }
                if (state is ConnectionState.Connected) {
                    app.bridgeClient.send(reader.read())
                }
                delay(delayMs)
            }
        }
    }

    override fun onDestroy() {
        if (networkCallbackRegistered) {
            runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        if (wifiCallbackRegistered) {
            runCatching { connectivityManager?.unregisterNetworkCallback(localNetworkCallback) }
            wifiCallbackRegistered = false
        }
        runCatching { clipboardManager?.removePrimaryClipChangedListener(clipListener) }
        clipboardManager = null
        (application as? GalaxDeckCompanionApp)?.audioStreamClient?.stop()
        (application as? GalaxDeckCompanionApp)?.notificationManager?.cancel(DexNotificationManager.NOTIF_AUDIO_ID)
        telemetryJob?.cancel()
        incomingJob?.cancel()
        stateJob?.cancel()
        audioStateJob?.cancel()
        bonjourJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object {
        private const val EXTRA_HOST = "extra_host"
        private const val EXTRA_PORT = "extra_port"
        private const val EXTRA_TOKEN = "extra_token"
        private const val EXTRA_REMOTE_URL = "extra_remote_url"
        private const val EXTRA_USER_INITIATED = "extra_user_initiated"

        @Volatile
        var latestNowPlaying: BridgeMessage.NowPlaying? = null

        private val _nowPlaying = MutableStateFlow<BridgeMessage.NowPlaying?>(null)
        val nowPlayingFlow: StateFlow<BridgeMessage.NowPlaying?> = _nowPlaying.asStateFlow()

        private val _macTelemetry = MutableStateFlow<BridgeMessage.MacTelemetry?>(null)
        val macTelemetryFlow: StateFlow<BridgeMessage.MacTelemetry?> = _macTelemetry.asStateFlow()

        fun start(
            context: Context,
            host: String,
            port: Int = BridgeMessage.DEFAULT_PORT,
            token: String? = null,
            remoteUrl: String? = null,
            userInitiated: Boolean = false
        ) {
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_USER_INITIATED, userInitiated)
                if (!token.isNullOrBlank()) {
                    putExtra(EXTRA_TOKEN, token)
                }
                if (!remoteUrl.isNullOrBlank()) {
                    putExtra(EXTRA_REMOTE_URL, remoteUrl)
                }
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, BridgeForegroundService::class.java))
            }
        }
    }
}
