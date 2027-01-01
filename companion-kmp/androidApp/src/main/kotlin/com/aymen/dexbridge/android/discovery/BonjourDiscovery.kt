package com.aymen.dexbridge.android.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.aymen.dexbridge.shared.domain.DiscoveredMacHost
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class BonjourDiscovery(private val context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveExecutor = Executors.newSingleThreadExecutor()
    private val registeredCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()

    private val _discoveredHosts = MutableStateFlow<List<DiscoveredMacHost>>(emptyList())
    val discoveredHosts: StateFlow<List<DiscoveredMacHost>> = _discoveredHosts.asStateFlow()

    fun startDiscovery() {
        if (discoveryListener != null) return

        multicastLock = wifiManager.createMulticastLock("GalaxDeckNsdLock").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveService(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName
                unregisterCallback(name)
                _discoveredHosts.value = _discoveredHosts.value.filterNot { it.name == name }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(
                BridgeMessage.MDNS_SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                listener
            )
        }
    }

    fun restartDiscovery() {
        stopDiscovery()
        startDiscovery()
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            registeredCallbacks.keys.toList().forEach { unregisterCallback(it) }
        }
        registeredCallbacks.clear()

        multicastLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        multicastLock = null
    }

    private fun unregisterCallback(serviceName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            registeredCallbacks.remove(serviceName)?.let { cb ->
                runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
            }
        }
    }

    private fun resolveService(serviceInfo: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val name = serviceInfo.serviceName
            unregisterCallback(name)
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    registeredCallbacks.remove(name)
                }
                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val addr = pickBestAddress(info.hostAddresses) ?: return
                    upsertHost(DiscoveredMacHost(info.serviceName, addr, info.port))
                }
                override fun onServiceLost() {
                    registeredCallbacks.remove(name)
                    _discoveredHosts.value = _discoveredHosts.value.filterNot { it.name == name }
                }
                override fun onServiceInfoCallbackUnregistered() {}
            }
            registeredCallbacks[name] = callback
            runCatching {
                nsdManager.registerServiceInfoCallback(serviceInfo, resolveExecutor, callback)
            }.onFailure {
                registeredCallbacks.remove(name)
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.let { pickBestAddress(listOf(it)) } ?: return
                        upsertHost(DiscoveredMacHost(info.serviceName, host, info.port))
                    }
                })
            }
        }
    }

    private fun pickBestAddress(addresses: List<InetAddress>): String? {
        // Prefer IPv4; skip link-local IPv6 addresses that break ws:// URLs.
        val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        if (ipv4 != null) return ipv4
        return addresses
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
            ?.substringBefore('%')
    }

    private fun upsertHost(host: DiscoveredMacHost) {
        val updated = _discoveredHosts.value.filterNot { it.name == host.name } + host
        _discoveredHosts.value = updated
    }
}
