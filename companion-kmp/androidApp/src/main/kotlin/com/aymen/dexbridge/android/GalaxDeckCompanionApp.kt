package com.aymen.dexbridge.android

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.aymen.dexbridge.android.audio.AudioStreamClient
import com.aymen.dexbridge.android.discovery.BonjourDiscovery
import com.aymen.dexbridge.android.notification.AppNotificationCategory
import com.aymen.dexbridge.android.notification.AppNotificationSeverity
import com.aymen.dexbridge.android.notification.DexNotificationManager
import com.aymen.dexbridge.android.notification.NotificationCenterStore
import com.aymen.dexbridge.android.notification.NotificationPreferences
import com.aymen.dexbridge.android.share.FileTransferManager
import com.aymen.dexbridge.shared.domain.ConnectionState
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import com.aymen.dexbridge.shared.transport.BridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

class GalaxDeckCompanionApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val notificationPreferences: NotificationPreferences by lazy {
        NotificationPreferences(applicationContext)
    }

    val notificationCenterStore: NotificationCenterStore by lazy {
        NotificationCenterStore(applicationContext)
    }

    val notificationManager: DexNotificationManager by lazy {
        DexNotificationManager(applicationContext, notificationPreferences, notificationCenterStore)
    }

    val bridgeClient: BridgeClient by lazy {
        BridgeClient(
            scope = appScope,
            isOnLocalNetwork = { isWifiOrEthernetActive() },
            probeLocalHost = { host, port -> probeTcpRttMs(host, port) }
        ) {
            BridgeMessage.Hello(
                deviceName = Build.DEVICE,
                model = "${Build.MANUFACTURER} ${Build.MODEL}",
                androidSdk = Build.VERSION.SDK_INT
            )
        }.also { client ->
            client.onHelloAck = { ack ->
                persistMacEndpoints(ack.macName, ack.localIP, ack.tunnelUrl)
            }
            client.onTunnelUpdate = { update ->
                persistMacEndpoints(null, update.localIP, update.tunnelUrl)
                if (!update.tunnelUrl.isNullOrBlank()) {
                    notificationManager.showSmartAlert(
                        title = "Cloudflare Link Updated",
                        body = "Saved refreshed remote endpoint automatically — no QR re-scan needed.",
                        category = AppNotificationCategory.CONNECTION,
                        severity = AppNotificationSeverity.INFO,
                        stableId = 7101
                    )
                }
            }
            client.onTokenRejected = { reason ->
                notificationManager.showSmartAlert(
                    title = "Re-Scan Mac QR Code",
                    body = "$reason. Open GalaxDeck Settings on your Mac and enlarge the QR code.",
                    category = AppNotificationCategory.CONNECTION,
                    severity = AppNotificationSeverity.ERROR,
                    isHighPriority = true,
                    stableId = 7102
                )
            }
        }
    }

    val bonjourDiscovery: BonjourDiscovery by lazy {
        BonjourDiscovery(applicationContext)
    }

    val audioStreamClient: AudioStreamClient by lazy {
        AudioStreamClient(appScope, applicationContext)
    }

    val fileTransferManager: FileTransferManager by lazy {
        FileTransferManager(
            context = applicationContext,
            scope = appScope,
            bridgeClient = bridgeClient,
            notifications = notificationManager,
            lanHostResolver = { resolveBestLanHost() }
        )
    }

    fun resolveBestLanHost(): String? {
        val state = bridgeClient.connectionState.value
        if (state is ConnectionState.Connected && !state.isRemote && state.host.isNotBlank()) {
            return state.host
        }
        bonjourDiscovery.discoveredHosts.value.firstOrNull()?.host?.let { return it }
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        return prefs.getString("host", null)?.takeIf { it.isNotBlank() }
    }

    fun persistMacEndpoints(macName: String?, localIP: String?, tunnelUrl: String?) {
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        var changed = false
        if (!macName.isNullOrBlank()) {
            editor.putString("mac_name", macName)
            changed = true
        }
        if (!localIP.isNullOrBlank()) {
            editor.putString("host", localIP)
            val existing = prefs.getString("host_history", "").orEmpty()
                .split(',')
                .filter { it.isNotBlank() && it != localIP }
            editor.putString("host_history", (listOf(localIP) + existing).take(5).joinToString(","))
            changed = true
        }
        if (!tunnelUrl.isNullOrBlank() && (tunnelUrl.startsWith("wss://") || tunnelUrl.startsWith("https://"))) {
            val normalized = tunnelUrl.replaceFirst("https://", "wss://").removeSuffix("/")
            editor.putString("remote_url", normalized)
            changed = true
        }
        if (changed) {
            editor.putLong("last_connected_at_ms", System.currentTimeMillis())
            editor.apply()
        }
    }

    fun savedCandidateHosts(): List<String> {
        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        val primary = prefs.getString("host", null)?.takeIf { it.isNotBlank() }
        val history = prefs.getString("host_history", "").orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val discovered = bonjourDiscovery.discoveredHosts.value.map { it.host }
        return buildList {
            if (primary != null) add(primary)
            addAll(discovered)
            addAll(history)
        }.distinct()
    }

    /**
     * Returns true whenever ANY local LAN path is active — including Wi-Fi client (`wlan0`),
     * Ethernet, USB tethering (`rndis0`/`usb0`), or **Samsung Mobile Hotspot (`swlan0`/`ap0`)**
     * even while Android reports 5G cellular as the default internet `activeNetwork`!
     */
    fun isWifiOrEthernetActive(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (activeCaps != null &&
                (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            ) {
                return true
            }
            @Suppress("DEPRECATION")
            val allNetworks = runCatching { cm.allNetworks }.getOrNull().orEmpty()
            for (net in allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)
                ) {
                    return true
                }
            }
        }
        // Fallback/primary check for Samsung Hotspot (`swlan0`), SoftAP (`ap0`/`softap0`), USB tether.
        return runCatching {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val isLanIface = name.startsWith("wlan") ||
                    name.startsWith("swlan") ||
                    name.startsWith("ap") ||
                    name.startsWith("softap") ||
                    name.startsWith("eth") ||
                    name.startsWith("rndis") ||
                    name.startsWith("usb")
                if (!isLanIface) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    private suspend fun probeTcpRttMs(host: String, port: Int): Long? = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 800)
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        }.getOrNull()
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager.ensureChannels()
    }

    companion object {
        const val CHANNEL_ID = DexNotificationManager.CHANNEL_CONNECTION
    }
}
