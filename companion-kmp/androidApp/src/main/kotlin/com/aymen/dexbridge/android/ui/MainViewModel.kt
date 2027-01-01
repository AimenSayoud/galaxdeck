package com.aymen.dexbridge.android.ui

import android.app.Application
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aymen.dexbridge.android.GalaxDeckCompanionApp
import com.aymen.dexbridge.android.audio.AudioCapturePermissions
import com.aymen.dexbridge.android.audio.AudioPlaybackState
import com.aymen.dexbridge.android.audio.AudioStreamMode
import com.aymen.dexbridge.android.audio.UpSource
import com.aymen.dexbridge.android.notification.AppNotificationCategory
import com.aymen.dexbridge.android.notification.AppNotificationItem
import com.aymen.dexbridge.android.notification.NotificationSettingsState
import com.aymen.dexbridge.android.service.BridgeForegroundService
import com.aymen.dexbridge.android.service.DexNotificationListener
import com.aymen.dexbridge.android.share.ActiveTransfer
import com.aymen.dexbridge.android.share.PendingFileOffer
import com.aymen.dexbridge.android.share.ReceivedFileRecord
import com.aymen.dexbridge.android.share.TransferRecord
import com.aymen.dexbridge.android.telemetry.DeviceTelemetryReader
import com.aymen.dexbridge.shared.domain.ConnectionState
import com.aymen.dexbridge.shared.domain.DiscoveredMacHost
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import com.aymen.dexbridge.shared.protocol.BridgeMessage.MacCommand.CommandType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class DiscoveredApk(
    val label: String,
    val exportName: String,
    val file: File,
    val sizeMb: String,
    val isDownloadedFile: Boolean
)

@Serializable
enum class MacroKind {
    APP,
    URL,
    SCRIPT
}

@Serializable
data class CustomMacro(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: MacroKind,
    val payload: String,
    val requireBiometric: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as GalaxDeckCompanionApp
    private val prefs = app.getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
    private val jsonCodec = Json { ignoreUnknownKeys = true }

    val connectionState: StateFlow<ConnectionState> = app.bridgeClient.connectionState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConnectionState.Disconnected)

    val audioPlaybackState: StateFlow<AudioPlaybackState> = app.audioStreamClient.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AudioPlaybackState.Idle)

    val audioMode: StateFlow<AudioStreamMode> = app.audioStreamClient.mode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AudioStreamMode())

    private val _hasMicPermission = MutableStateFlow(AudioCapturePermissions.hasMicPermission(app))
    val hasMicPermission: StateFlow<Boolean> = _hasMicPermission.asStateFlow()

    val discoveredHosts: StateFlow<List<DiscoveredMacHost>> = app.bonjourDiscovery.discoveredHosts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Notification Center & Preferences
    val notificationItems: StateFlow<List<AppNotificationItem>> = app.notificationCenterStore.items
    val unreadNotificationCount: StateFlow<Int> = app.notificationCenterStore.unreadCount
    val notificationPrefs: StateFlow<NotificationSettingsState> = app.notificationPreferences.state

    // Transfer Engine
    val activeTransfers: StateFlow<List<ActiveTransfer>> = app.fileTransferManager.activeTransfers
    val pendingOffers: StateFlow<List<PendingFileOffer>> = app.fileTransferManager.pendingOffers
    val transferHistory: StateFlow<List<TransferRecord>> = app.fileTransferManager.transferHistory
    val receivedFromMac: StateFlow<List<ReceivedFileRecord>> = app.fileTransferManager.receivedFromMac

    // Persistent Mac Telemetry & Now Playing (survives tab switches!)
    val nowPlaying: StateFlow<BridgeMessage.NowPlaying?> = BridgeForegroundService.nowPlayingFlow
    val macTelemetry: StateFlow<BridgeMessage.MacTelemetry?> = BridgeForegroundService.macTelemetryFlow

    val recentNotifications: StateFlow<List<BridgeMessage.NotificationEvent>> =
        DexNotificationListener.recentNotifications

    private val _notificationAccessGranted = MutableStateFlow(false)
    val notificationAccessGranted: StateFlow<Boolean> = _notificationAccessGranted.asStateFlow()

    private val _pairedMacName = MutableStateFlow(prefs.getString("mac_name", null))
    val pairedMacName: StateFlow<String?> = _pairedMacName.asStateFlow()

    private val _savedCloudflareAvailable = MutableStateFlow(!prefs.getString("remote_url", null).isNullOrBlank())
    val savedCloudflareAvailable: StateFlow<Boolean> = _savedCloudflareAvailable.asStateFlow()

    private val _hasSavedPairing = MutableStateFlow(hasValidSavedPairing())
    val hasSavedPairing: StateFlow<Boolean> = _hasSavedPairing.asStateFlow()

    private val _scanStatusMessage = MutableStateFlow<String?>(null)
    val scanStatusMessage: StateFlow<String?> = _scanStatusMessage.asStateFlow()

    private val _activeAudioCommand = MutableStateFlow(CommandType.SET_AUDIO_MAC)
    val activeAudioCommand: StateFlow<CommandType> = _activeAudioCommand.asStateFlow()

    private val _isPhoneMicActive = MutableStateFlow(false)
    val isPhoneMicActive: StateFlow<Boolean> = _isPhoneMicActive.asStateFlow()

    private val _isPrivacyShieldOn = MutableStateFlow(false)
    val isPrivacyShieldOn: StateFlow<Boolean> = _isPrivacyShieldOn.asStateFlow()

    private val _isRecordingVoiceMemo = MutableStateFlow(false)
    val isRecordingVoiceMemo: StateFlow<Boolean> = _isRecordingVoiceMemo.asStateFlow()

    private val _customMacros = MutableStateFlow(loadSavedMacros())
    val customMacros: StateFlow<List<CustomMacro>> = _customMacros.asStateFlow()

    private val _requireBiometric = MutableStateFlow(prefs.getBoolean("require_biometric", true))
    val requireBiometric: StateFlow<Boolean> = _requireBiometric.asStateFlow()

    private val _telemetry = MutableStateFlow(DeviceTelemetryReader(app).read())
    val telemetry: StateFlow<BridgeMessage.Telemetry> = _telemetry.asStateFlow()

    private val _availableApks = MutableStateFlow<List<DiscoveredApk>>(emptyList())
    val availableApks: StateFlow<List<DiscoveredApk>> = _availableApks.asStateFlow()

    private val _trackpadSensitivity = MutableStateFlow(1.6f)
    val trackpadSensitivity: StateFlow<Float> = _trackpadSensitivity.asStateFlow()

    private val _naturalScroll = MutableStateFlow(prefs.getBoolean("natural_scroll", true))
    val naturalScroll: StateFlow<Boolean> = _naturalScroll.asStateFlow()

    private var lastAutoPushedClip: String? = null

    init {
        app.bonjourDiscovery.startDiscovery()
        refreshPermissions()
        observeTransferStatusEvents()
        observeConnectionPairingMetadata()
        autoReconnectIfSaved()
        observeBonjourAutoConnect()
    }

    private fun hasValidSavedPairing(): Boolean {
        val token = prefs.getString("token", null)
        val host = prefs.getString("host", null)
        val remote = prefs.getString("remote_url", null)
        return !token.isNullOrBlank() && (!host.isNullOrBlank() || !remote.isNullOrBlank())
    }

    private fun refreshPairingFlags() {
        _pairedMacName.value = prefs.getString("mac_name", null)
        _savedCloudflareAvailable.value = !prefs.getString("remote_url", null).isNullOrBlank()
        _hasSavedPairing.value = hasValidSavedPairing()
    }

    private fun observeTransferStatusEvents() {
        viewModelScope.launch {
            app.fileTransferManager.statusEvent.collect { msg ->
                _scanStatusMessage.value = msg
            }
        }
    }

    private fun observeConnectionPairingMetadata() {
        viewModelScope.launch {
            app.bridgeClient.connectionState.collect {
                refreshPairingFlags()
            }
        }
    }

    private fun observeBonjourAutoConnect() {
        viewModelScope.launch {
            discoveredHosts.collect { hosts ->
                val state = app.bridgeClient.connectionState.value
                val savedToken = prefs.getString("token", null)
                val savedRemote = prefs.getString("remote_url", null)
                val userDisconnected = prefs.getBoolean("user_disconnected", false)
                if (!userDisconnected && !savedToken.isNullOrBlank()) {
                    val mac = hosts.firstOrNull() ?: return@collect
                    prefs.edit().putString("host", mac.host).putInt("port", mac.port).apply()
                    app.bridgeClient.setCandidateHosts(app.savedCandidateHosts())
                    when (state) {
                        is ConnectionState.Disconnected -> {
                            BridgeForegroundService.start(app, mac.host, mac.port, savedToken, savedRemote)
                        }
                        is ConnectionState.Error -> if (!state.isAuthError) {
                            app.bridgeClient.connect(mac.host, mac.port, savedRemote, force = true)
                        }
                        is ConnectionState.Connected -> if (state.isRemote) {
                            // Discovered Mac right here on LAN/hotspot while on Cloudflare — probe & upgrade cleanly.
                            app.bridgeClient.onNetworkChanged(true)
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    private fun autoReconnectIfSaved() {
        val userDisconnected = prefs.getBoolean("user_disconnected", false)
        if (userDisconnected) return
        val savedHost = prefs.getString("host", null)
        val savedPort = prefs.getInt("port", BridgeMessage.DEFAULT_PORT)
        val savedToken = prefs.getString("token", null)
        val savedRemote = prefs.getString("remote_url", null)
        if (!savedToken.isNullOrBlank() && (!savedHost.isNullOrBlank() || !savedRemote.isNullOrBlank())) {
            app.bridgeClient.setPairingToken(savedToken)
            app.bridgeClient.setRemoteWssUrl(savedRemote)
            app.bridgeClient.setCandidateHosts(app.savedCandidateHosts())
            BridgeForegroundService.start(app, savedHost.orEmpty(), savedPort, savedToken, savedRemote)
        }
    }

    fun handleScannedQrUri(rawValue: String) {
        val uri = runCatching { Uri.parse(rawValue.trim()) }.getOrNull()
        if (uri == null || uri.scheme != "galaxdeck" || uri.host != "pair") {
            _scanStatusMessage.value = "Invalid GalaxDeck QR code"
            return
        }
        val host = uri.getQueryParameter("h")?.trim().orEmpty()
        val port = uri.getQueryParameter("p")?.toIntOrNull() ?: BridgeMessage.DEFAULT_PORT
        val token = uri.getQueryParameter("t")?.trim().orEmpty()
        val macName = uri.getQueryParameter("n")?.trim().orEmpty().ifEmpty { "MacBook" }
        val remoteUrl = uri.getQueryParameter("w")?.trim().orEmpty()
            .takeIf { it.startsWith("wss://") || it.startsWith("https://") }
            ?.replaceFirst("https://", "wss://")
            ?.removeSuffix("/")

        if ((host.isEmpty() && remoteUrl.isNullOrBlank()) || token.isEmpty()) {
            _scanStatusMessage.value = "QR code missing host or token"
            return
        }

        prefs.edit().apply {
            if (host.isNotEmpty()) putString("host", host)
            putInt("port", port)
            putString("token", token)
            putString("mac_name", macName)
            putBoolean("user_disconnected", false)
            putLong("paired_at_ms", System.currentTimeMillis())
            if (!remoteUrl.isNullOrBlank()) putString("remote_url", remoteUrl) else remove("remote_url")
            apply()
        }

        refreshPairingFlags()
        _scanStatusMessage.value = if (!remoteUrl.isNullOrBlank()) {
            "Paired with $macName (Wi-Fi + Cloudflare auto-reconnect)"
        } else {
            "Paired with $macName ($host)"
        }
        app.bridgeClient.setPairingToken(token)
        app.bridgeClient.setMacName(macName)
        app.bridgeClient.setRemoteWssUrl(remoteUrl)
        app.bridgeClient.setCandidateHosts(app.savedCandidateHosts())
        BridgeForegroundService.start(app, host, port, token, remoteUrl, userInitiated = true)
    }

    fun showMessage(msg: String) {
        _scanStatusMessage.value = msg
    }

    fun refreshPermissions() {
        val flat = Settings.Secure.getString(
            app.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val cn = ComponentName(app, DexNotificationListener::class.java).flattenToString()
        _notificationAccessGranted.value = flat.contains(cn)
        _hasMicPermission.value = AudioCapturePermissions.hasMicPermission(app)
        _telemetry.value = DeviceTelemetryReader(app).read()
        refreshPairingFlags()
    }

    // Notification Center & Preferences actions
    fun markNotificationsRead() = app.notificationCenterStore.markAllRead()
    fun dismissNotification(id: String) = app.notificationCenterStore.dismiss(id)
    fun clearNotifications(category: AppNotificationCategory? = null) = app.notificationCenterStore.clear(category)
    fun updateNotificationPrefs(transform: (NotificationSettingsState) -> NotificationSettingsState) {
        app.notificationPreferences.update(transform)
    }
    fun toggleMutedPackage(pkg: String) = app.notificationPreferences.toggleMutedPackage(pkg)
    fun sendTestNotification() = app.notificationManager.sendTestNotification()
    fun openSystemNotificationSettings(channelId: String? = null) = app.notificationManager.openSystemChannelSettings(channelId)

    fun copyTextToClipboard(text: String) {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("GalaxDeck", text))
        _scanStatusMessage.value = "Copied to clipboard"
    }

    fun openUrl(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }

    fun requestDuplexAudioMode(down: Boolean, up: UpSource) {
        val newMode = AudioStreamMode(down = down, up = up)
        app.audioStreamClient.requestMode(newMode)
        if (!down && up == UpSource.OFF) {
            app.audioStreamClient.stop()
            return
        }
        val state = app.audioStreamClient.state.value
        if (state is AudioPlaybackState.Idle || state is AudioPlaybackState.Error) {
            val host = app.resolveBestLanHost()
            val token = prefs.getString("token", null)
            if (!host.isNullOrBlank() && !token.isNullOrBlank()) {
                app.audioStreamClient.start(host = host, token = token)
            } else {
                _scanStatusMessage.value = "Link Mac first to start duplex audio"
            }
        }
    }

    fun stopDuplexAudio() {
        app.audioStreamClient.stop()
    }

    fun reconnectSaved() {
        val savedHost = prefs.getString("host", null)
        val savedPort = prefs.getInt("port", BridgeMessage.DEFAULT_PORT)
        val savedToken = prefs.getString("token", null)
        val savedRemote = prefs.getString("remote_url", null)
        if (!savedToken.isNullOrBlank() && (!savedHost.isNullOrBlank() || !savedRemote.isNullOrBlank())) {
            prefs.edit().putBoolean("user_disconnected", false).apply()
            app.bridgeClient.setPairingToken(savedToken)
            app.bridgeClient.setRemoteWssUrl(savedRemote)
            app.bridgeClient.setCandidateHosts(app.savedCandidateHosts())
            BridgeForegroundService.start(app, savedHost.orEmpty(), savedPort, savedToken, savedRemote, userInitiated = true)
            app.bridgeClient.reconnectNow()
        } else {
            _scanStatusMessage.value = "Scan Mac QR code first"
        }
    }

    fun connect(host: String, port: Int = BridgeMessage.DEFAULT_PORT) {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.startsWith("galaxdeck://pair")) {
            handleScannedQrUri(trimmed)
            return
        }
        val savedToken = prefs.getString("token", null)
        val savedRemote = prefs.getString("remote_url", null)
        prefs.edit().putBoolean("user_disconnected", false).apply()
        if (trimmed.startsWith("wss://") || trimmed.startsWith("https://")) {
            val wss = trimmed.replaceFirst("https://", "wss://").removeSuffix("/")
            prefs.edit().putString("remote_url", wss).apply()
            refreshPairingFlags()
            BridgeForegroundService.start(app, prefs.getString("host", "").orEmpty(), port, savedToken, wss, userInitiated = true)
        } else {
            BridgeForegroundService.start(app, trimmed, port, savedToken, savedRemote, userInitiated = true)
        }
    }

    fun disconnect() {
        prefs.edit().putBoolean("user_disconnected", true).apply()
        app.bridgeClient.disconnect(userInitiated = true)
        app.audioStreamClient.stop()
        BridgeForegroundService.stop(app)
    }

    fun sendCommand(command: CommandType, argument: String? = null) {
        when (command) {
            CommandType.SET_AUDIO_MAC, CommandType.SET_AUDIO_PHONE, CommandType.SET_AUDIO_BOTH ->
                _activeAudioCommand.value = command
            CommandType.TOGGLE_PHONE_MIC ->
                _isPhoneMicActive.value = !_isPhoneMicActive.value
            CommandType.TOGGLE_VOICE_MEMO ->
                _isRecordingVoiceMemo.value = !_isRecordingVoiceMemo.value
            CommandType.TOGGLE_PRIVACY_SHIELD ->
                _isPrivacyShieldOn.value = !_isPrivacyShieldOn.value
            else -> Unit
        }
        app.bridgeClient.send(BridgeMessage.MacCommand(command, argument))
    }

    fun sendKeyboardText(text: String) {
        if (text.isEmpty()) return
        app.bridgeClient.send(BridgeMessage.KeyboardInput(text = text))
    }

    fun sendSpecialKey(key: BridgeMessage.KeyboardInput.SpecialKey) {
        app.bridgeClient.send(BridgeMessage.KeyboardInput(key = key))
    }

    fun setRequireBiometric(enabled: Boolean) {
        _requireBiometric.value = enabled
        prefs.edit().putBoolean("require_biometric", enabled).apply()
    }

    fun setNaturalScroll(enabled: Boolean) {
        _naturalScroll.value = enabled
        prefs.edit().putBoolean("natural_scroll", enabled).apply()
    }

    fun runMacro(macro: CustomMacro) {
        val cmd = when (macro.kind) {
            MacroKind.APP -> CommandType.LAUNCH_MAC_APP
            MacroKind.URL -> CommandType.OPEN_MAC_URL
            MacroKind.SCRIPT -> CommandType.RUN_MACRO_SCRIPT
        }
        sendCommand(cmd, macro.payload)
    }

    fun addMacro(name: String, kind: MacroKind, payload: String, requireBiometric: Boolean) {
        val trimmedName = name.trim()
        val trimmedPayload = payload.trim()
        if (trimmedName.isEmpty() || trimmedPayload.isEmpty()) return
        val updated = _customMacros.value + CustomMacro(
            name = trimmedName,
            kind = kind,
            payload = trimmedPayload,
            requireBiometric = requireBiometric
        )
        _customMacros.value = updated
        saveMacros(updated)
    }

    fun deleteMacro(id: String) {
        val updated = _customMacros.value.filterNot { it.id == id }
        _customMacros.value = updated
        saveMacros(updated)
    }

    fun moveMacro(id: String, delta: Int) {
        val list = _customMacros.value.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        val target = idx + delta
        if (idx < 0 || target !in list.indices) return
        val item = list.removeAt(idx)
        list.add(target, item)
        _customMacros.value = list
        saveMacros(list)
    }

    fun sendShareText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val isUrl = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        app.bridgeClient.send(
            BridgeMessage.SharePayload(
                kind = if (isUrl) BridgeMessage.SharePayload.Kind.URL else BridgeMessage.SharePayload.Kind.TEXT,
                content = trimmed
            )
        )
        _scanStatusMessage.value = if (isUrl) "Sent link to Mac" else "Sent text to Mac"
    }

    fun autoSyncClipboardIfFocused() {
        if (app.bridgeClient.connectionState.value !is ConnectionState.Connected) return
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = runCatching {
            clipboard.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        if (text.isEmpty() || text == lastAutoPushedClip) return
        lastAutoPushedClip = text
        app.bridgeClient.send(
            BridgeMessage.SharePayload(
                kind = BridgeMessage.SharePayload.Kind.CLIPBOARD,
                content = text
            )
        )
    }

    fun pushPhoneClipboardToMac(): Boolean {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = runCatching {
            clipboard.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        if (text.isEmpty()) return false
        lastAutoPushedClip = text
        return app.bridgeClient.send(
            BridgeMessage.SharePayload(
                kind = BridgeMessage.SharePayload.Kind.CLIPBOARD,
                content = text
            )
        )
    }

    fun setTrackpadSensitivity(value: Float) {
        _trackpadSensitivity.value = value
    }

    fun sendPickedFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val token = prefs.getString("token", null)
        val savedRemote = prefs.getString("remote_url", null)
        val savedPort = prefs.getInt("port", BridgeMessage.DEFAULT_PORT)
        if (!token.isNullOrBlank()) {
            BridgeForegroundService.start(
                context = app,
                host = app.resolveBestLanHost().orEmpty(),
                port = savedPort,
                token = token,
                remoteUrl = savedRemote
            )
        }
        app.fileTransferManager.enqueueUploads(uris)
    }

    fun cancelTransfer(id: String) = app.fileTransferManager.cancel(id)
    fun retryPendingOffers() = app.fileTransferManager.retryPendingOffers()

    fun loadAvailableApks() {
        viewModelScope.launch(Dispatchers.IO) {
            val results = mutableListOf<DiscoveredApk>()

            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            downloadsDir?.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
                ?.forEach { file ->
                    results.add(
                        DiscoveredApk(
                            label = file.nameWithoutExtension,
                            exportName = file.name,
                            file = file,
                            sizeMb = String.format("%.1f MB", file.length() / (1024.0 * 1024.0)),
                            isDownloadedFile = true
                        )
                    )
                }

            val pm = app.packageManager
            val apps = pm.getInstalledApplications(0)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != app.packageName }
                .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }

            for (info in apps) {
                val apkFile = File(info.sourceDir)
                if (apkFile.exists() && apkFile.canRead()) {
                    val label = pm.getApplicationLabel(info).toString()
                    val cleanName = label.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    results.add(
                        DiscoveredApk(
                            label = label,
                            exportName = "$cleanName.apk",
                            file = apkFile,
                            sizeMb = String.format("%.1f MB", apkFile.length() / (1024.0 * 1024.0)),
                            isDownloadedFile = false
                        )
                    )
                }
            }

            _availableApks.value = results
        }
    }

    fun sendApkItem(item: DiscoveredApk) {
        app.fileTransferManager.enqueueLocalFileUpload(item.file, item.exportName)
    }

    fun resendTransfer(entry: TransferRecord) {
        if (!entry.uriString.isNullOrBlank()) {
            sendPickedFiles(listOf(Uri.parse(entry.uriString)))
            return
        }
        val path = entry.filePath ?: return
        val file = File(path)
        if (!file.exists()) {
            _scanStatusMessage.value = "Original file no longer available"
            return
        }
        app.fileTransferManager.enqueueLocalFileUpload(file, entry.fileName)
    }

    fun openReceivedFile(record: ReceivedFileRecord) {
        val uriStr = record.contentUri
        if (!uriStr.isNullOrBlank()) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uriStr), record.mimeType?.ifBlank { "*/*" } ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val opened = runCatching { app.startActivity(viewIntent) }.isSuccess
            if (opened) return
        }
        openPhoneFolder(record.remotePath)
    }

    fun sendTrackpad(
        action: BridgeMessage.TrackpadEvent.TrackpadAction,
        dx: Float = 0f,
        dy: Float = 0f,
        scrollY: Float = 0f,
        scrollX: Float = 0f
    ) {
        app.bridgeClient.send(
            BridgeMessage.TrackpadEvent(
                action = action,
                dx = dx,
                dy = dy,
                scrollY = scrollY,
                scrollX = scrollX
            )
        )
    }

    private fun saveMacros(list: List<CustomMacro>) {
        runCatching {
            prefs.edit().putString("custom_macros_v1", jsonCodec.encodeToString(list)).apply()
        }
    }

    private fun loadSavedMacros(): List<CustomMacro> {
        val raw = prefs.getString("custom_macros_v1", null)
        if (!raw.isNullOrBlank()) {
            val decoded = runCatching { jsonCodec.decodeFromString<List<CustomMacro>>(raw) }.getOrNull()
            if (decoded != null) return decoded
        }
        return listOf(
            CustomMacro(name = "Terminal", kind = MacroKind.APP, payload = "Terminal", requireBiometric = false),
            CustomMacro(name = "Safari", kind = MacroKind.APP, payload = "Safari", requireBiometric = false),
            CustomMacro(name = "Clean RAM", kind = MacroKind.SCRIPT, payload = "purge || true", requireBiometric = true)
        )
    }

    fun openPhoneFolder(remotePath: String? = null) {
        val myFilesIntent = app.packageManager.getLaunchIntentForPackage("com.sec.android.app.myfiles")
        if (myFilesIntent != null) {
            myFilesIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                app.startActivity(myFilesIntent)
                return
            }
        }
        val downloadsIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(downloadsIntent) }
    }

    override fun onCleared() {
        app.bonjourDiscovery.stopDiscovery()
        super.onCleared()
    }
}
