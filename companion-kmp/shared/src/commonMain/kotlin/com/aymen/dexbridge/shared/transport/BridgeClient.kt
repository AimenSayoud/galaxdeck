package com.aymen.dexbridge.shared.transport

import com.aymen.dexbridge.shared.domain.ConnectionState
import com.aymen.dexbridge.shared.protocol.BridgeCodec
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

class BridgeClient(
    private val scope: CoroutineScope,
    private val isOnLocalNetwork: () -> Boolean = { true },
    private val probeLocalHost: suspend (host: String, port: Int) -> Long? = { _, _ -> null },
    private val helloFactory: () -> BridgeMessage.Hello
) {
    private var currentToken: String? = null
    private var currentRemoteWssUrl: String? = null
    private var lastHost: String = ""
    private var lastPort: Int = BridgeMessage.DEFAULT_PORT
    private var lastMacName: String? = null
    private var candidateHosts: MutableList<String> = mutableListOf()
    private var userDisconnected: Boolean = false
    private var wakeSignal: CompletableDeferred<Unit>? = null
    private var handoffProbeJob: Job? = null

    var onHelloAck: ((BridgeMessage.HelloAck) -> Unit)? = null
    var onTunnelUpdate: ((BridgeMessage.TunnelUpdate) -> Unit)? = null
    var onTokenRejected: ((String) -> Unit)? = null

    val currentHost: String get() = lastHost
    val currentPort: Int get() = lastPort
    val currentTunnelUrl: String? get() = currentRemoteWssUrl
    val isManuallyDisconnected: Boolean get() = userDisconnected

    fun setPairingToken(token: String?) {
        currentToken = token
    }

    fun setMacName(name: String?) {
        lastMacName = name?.takeIf { it.isNotBlank() }
    }

    fun setCandidateHosts(hosts: List<String>) {
        val cleaned = hosts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        candidateHosts = cleaned.toMutableList()
        if (lastHost.isEmpty() && cleaned.isNotEmpty()) {
            lastHost = cleaned.first()
        }
    }

    fun setRemoteWssUrl(wssUrl: String?) {
        currentRemoteWssUrl = wssUrl?.trim()?.takeIf {
            it.startsWith("wss://") || it.startsWith("https://")
        }?.replaceFirst("https://", "wss://")
            ?.removeSuffix("/")
    }

    private val httpClient = HttpClient {
        install(WebSockets) {
            pingIntervalMillis = 10_000L
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000L
        }
    }

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _latencyMs = MutableStateFlow<Long?>(null)
    val latencyMs: StateFlow<Long?> = _latencyMs.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<BridgeMessage>(extraBufferCapacity = 96)
    val incomingMessages: SharedFlow<BridgeMessage> = _incomingMessages.asSharedFlow()

    private val outgoingQueue = Channel<BridgeMessage>(capacity = Channel.BUFFERED)
    private var sessionJob: Job? = null
    private var activeTargetKey: String? = null

    fun connect(
        host: String,
        port: Int = BridgeMessage.DEFAULT_PORT,
        remoteWssUrl: String? = currentRemoteWssUrl,
        force: Boolean = false
    ) {
        userDisconnected = false
        if (remoteWssUrl != null) {
            setRemoteWssUrl(remoteWssUrl)
        }
        val cleanHost = host.trim()
        val directIsWss = cleanHost.startsWith("wss://") || cleanHost.startsWith("https://")
        val normalizedDirectWss = if (directIsWss) {
            cleanHost.replaceFirst("https://", "wss://").removeSuffix("/")
        } else null
        val remoteUrl = normalizedDirectWss ?: currentRemoteWssUrl
        if (cleanHost.isNotEmpty() && !directIsWss) {
            lastHost = cleanHost
            candidateHosts.remove(cleanHost)
            candidateHosts.add(0, cleanHost)
            if (candidateHosts.size > 6) {
                candidateHosts = candidateHosts.take(6).toMutableList()
            }
        }
        lastPort = port
        val targetKey = "$lastHost|$port|${remoteUrl.orEmpty()}"

        // Strict priority guard: never tear down an already-live Wi-Fi link or duplicate connect attempt.
        val currentState = _connectionState.value
        if (!force && sessionJob?.isActive == true) {
            if (currentState is ConnectionState.Connected && !currentState.isRemote &&
                !directIsWss && currentState.host == cleanHost && currentState.port == port
            ) {
                return
            }
            if (targetKey == activeTargetKey &&
                (currentState is ConnectionState.Connected || currentState is ConnectionState.Connecting)
            ) {
                return
            }
            if (currentState is ConnectionState.Error && !currentState.isAuthError && targetKey == activeTargetKey) {
                wakeSignal?.complete(Unit)
                return
            }
        }

        // Flush stale real-time events before starting a fresh session
        drainStaleOutgoing()

        activeTargetKey = targetKey
        handoffProbeJob?.cancel()
        sessionJob?.cancel()
        sessionJob = scope.launch(Dispatchers.Default) {
            var backoffMs = 1_200L
            var attempt = 0

            while (isActive) {
                attempt++
                var lastError: String? = null
                var stayedConnected = false
                var authRejected = false
                val onLocal = isOnLocalNetwork()

                // 1) Try direct LAN WebSocket candidates only when on Wi-Fi/Ethernet.
                if (onLocal && !directIsWss) {
                    val orderedLanHosts = buildList {
                        if (lastHost.isNotEmpty()) add(lastHost)
                        candidateHosts.forEach { if (it != lastHost) add(it) }
                    }.distinct()

                    for (lanHost in orderedLanHosts) {
                        if (!isActive) break
                        val wsUrl = "ws://$lanHost:$port/bridge"
                        emitConnectingIfNeeded(lanHost, port, isRemote = false, attempt = attempt)
                        val result = runWebSocketSession(
                            urlString = wsUrl,
                            displayHost = lanHost,
                            displayPort = port,
                            isRemote = false
                        )
                        if (result.authRejected) {
                            authRejected = true
                            lastError = result.error ?: "Pairing token rejected — re-scan QR"
                            break
                        }
                        if (result.didConnect) {
                            stayedConnected = true
                            lastHost = lanHost
                            backoffMs = 1_200L
                            break
                        } else {
                            lastError = result.error
                        }
                    }
                }

                val liveRemoteUrl = normalizedDirectWss ?: currentRemoteWssUrl

                // 2) Seamless Cloudflare Tunnel WSS fallback when LAN is unreachable or on 5G/cellular.
                if (!authRejected && isActive && !liveRemoteUrl.isNullOrBlank() && (!onLocal || !stayedConnected || candidateHosts.isEmpty())) {
                    val wsUrl = if (liveRemoteUrl.endsWith("/bridge")) liveRemoteUrl else "$liveRemoteUrl/bridge"
                    val displayHost = liveRemoteUrl
                        .removePrefix("wss://")
                        .substringBefore("/")
                    emitConnectingIfNeeded(displayHost, 443, isRemote = true, attempt = attempt)
                    val result = runWebSocketSession(
                        urlString = wsUrl,
                        displayHost = displayHost,
                        displayPort = 443,
                        isRemote = true
                    )
                    if (result.authRejected) {
                        authRejected = true
                        lastError = result.error ?: "Pairing token rejected — re-scan QR"
                    } else if (result.didConnect) {
                        stayedConnected = true
                        backoffMs = 1_200L
                    } else {
                        lastError = result.error
                    }
                }

                if (!isActive) break

                if (authRejected) {
                    _latencyMs.value = null
                    _connectionState.value = ConnectionState.Error(
                        message = lastError ?: "Pairing token changed — re-scan Mac QR",
                        isAuthError = true
                    )
                    onTokenRejected?.invoke(lastError ?: "Pairing token rejected")
                    break
                }

                if (!stayedConnected && lastError != null) {
                    _latencyMs.value = null
                    val jitter = Random.nextLong(-backoffMs / 5, backoffMs / 5 + 1)
                    val waitMs = (backoffMs + jitter).coerceIn(1_000L, 18_000L)
                    _connectionState.value = ConnectionState.Error(
                        message = lastError,
                        isAuthError = false,
                        nextRetryInSec = ((waitMs + 500) / 1000).toInt().coerceAtLeast(1)
                    )
                    val wake = CompletableDeferred<Unit>()
                    wakeSignal = wake
                    withTimeoutOrNull(waitMs) { wake.await() }
                    wakeSignal = null
                    backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
                } else {
                    // Clean drop from a live link: reconnect quickly so sleep/wake feels instant.
                    val wake = CompletableDeferred<Unit>()
                    wakeSignal = wake
                    withTimeoutOrNull(900L) { wake.await() }
                    wakeSignal = null
                    backoffMs = 1_200L
                }
            }
        }
    }

    /** Wakes any backoff sleep immediately (e.g. user tapped Reconnect or phone unlocked). */
    fun reconnectNow() {
        userDisconnected = false
        if (sessionJob?.isActive == true) {
            wakeSignal?.complete(Unit)
        } else if (lastHost.isNotEmpty() || !currentRemoteWssUrl.isNullOrBlank()) {
            connect(lastHost, lastPort, currentRemoteWssUrl, force = true)
        }
    }

    /**
     * Zero-downtime network handoff called by Android ConnectivityManager.
     * - Wi-Fi -> 5G: drops stale Wi-Fi socket immediately so Cloudflare takes over fast.
     * - 5G -> Wi-Fi (while on Cloudflare): probes LAN first (800ms) and only upgrades if Mac answers,
     *   avoiding drops when joining café/campus Wi-Fi that can't reach Mac directly.
     */
    fun onNetworkChanged(isLocalWifi: Boolean) {
        if (userDisconnected || sessionJob == null) return
        val current = _connectionState.value
        val host = lastHost
        val remote = currentRemoteWssUrl
        if (host.isEmpty() && remote.isNullOrBlank()) return

        if (!isLocalWifi && current is ConnectionState.Connected && !current.isRemote && !remote.isNullOrBlank()) {
            activeTargetKey = null
            connect(host, lastPort, remote, force = true)
            return
        }

        if (isLocalWifi && current is ConnectionState.Connected && current.isRemote && host.isNotEmpty()) {
            handoffProbeJob?.cancel()
            handoffProbeJob = scope.launch(Dispatchers.Default) {
                val hostsToCheck = buildList {
                    add(host)
                    candidateHosts.forEach { if (it != host) add(it) }
                }.distinct()
                for (candidate in hostsToCheck) {
                    val rtt = runCatching { probeLocalHost(candidate, lastPort) }.getOrNull()
                    if (rtt != null && isActive) {
                        lastHost = candidate
                        activeTargetKey = null
                        connect(candidate, lastPort, remote, force = true)
                        return@launch
                    }
                }
            }
            return
        }

        if (current is ConnectionState.Error && !current.isAuthError) {
            wakeSignal?.complete(Unit)
        } else if (current is ConnectionState.Connecting) {
            wakeSignal?.complete(Unit)
        }
    }

    private fun emitConnectingIfNeeded(host: String, port: Int, isRemote: Boolean, attempt: Int) {
        val current = _connectionState.value
        if (current is ConnectionState.Connecting && current.isRemote == isRemote && current.host == host) {
            return
        }
        _connectionState.value = ConnectionState.Connecting(host, port, isRemote = isRemote, attempt = attempt)
    }

    private data class SessionOutcome(
        val didConnect: Boolean,
        val error: String? = null,
        val authRejected: Boolean = false
    )

    private suspend fun runWebSocketSession(
        urlString: String,
        displayHost: String,
        displayPort: Int,
        isRemote: Boolean
    ): SessionOutcome {
        var didConnect = false
        var authRejected = false
        var rejectReason: String? = null
        var pingSentAtMs = 0L

        return try {
            httpClient.webSocket(urlString = urlString) {
                didConnect = true
                _connectionState.value = ConnectionState.Connected(
                    host = displayHost,
                    port = displayPort,
                    isRemote = isRemote,
                    macName = lastMacName,
                    latencyMs = _latencyMs.value
                )

                val hello = helloFactory().copy(
                    pairingToken = currentToken,
                    transport = if (isRemote) "tunnel" else "wifi"
                )
                send(Frame.Text(BridgeCodec.encode(hello)))

                val senderJob = launch {
                    for (msg in outgoingQueue) {
                        send(Frame.Text(BridgeCodec.encode(msg)))
                    }
                }

                val heartbeatJob = launch {
                    while (isActive) {
                        delay(if (isRemote) 25_000L else 15_000L)
                        pingSentAtMs = System.currentTimeMillis()
                        runCatching {
                            send(Frame.Text(BridgeCodec.encode(BridgeMessage.Heartbeat(timestampMs = pingSentAtMs, isReply = false))))
                        }
                    }
                }

                try {
                    for (frame in incoming) {
                        if (frame is Frame.Text) {
                            val decoded = BridgeCodec.decode(frame.readText()) ?: continue
                            when (decoded) {
                                is BridgeMessage.HelloAck -> {
                                    if (decoded.macName.isNotBlank()) {
                                        lastMacName = decoded.macName
                                    }
                                    if (!decoded.localIP.isNullOrBlank()) {
                                        candidateHosts.remove(decoded.localIP)
                                        candidateHosts.add(0, decoded.localIP)
                                    }
                                    if (!decoded.tunnelUrl.isNullOrBlank()) {
                                        setRemoteWssUrl(decoded.tunnelUrl)
                                    }
                                    _connectionState.value = ConnectionState.Connected(
                                        host = displayHost,
                                        port = displayPort,
                                        isRemote = isRemote,
                                        macName = lastMacName,
                                        latencyMs = _latencyMs.value
                                    )
                                    onHelloAck?.invoke(decoded)
                                }
                                is BridgeMessage.HelloRejected -> {
                                    authRejected = true
                                    rejectReason = decoded.reason
                                    break
                                }
                                is BridgeMessage.TunnelUpdate -> {
                                    if (!decoded.tunnelUrl.isNullOrBlank()) {
                                        setRemoteWssUrl(decoded.tunnelUrl)
                                    }
                                    if (!decoded.localIP.isNullOrBlank()) {
                                        candidateHosts.remove(decoded.localIP)
                                        candidateHosts.add(0, decoded.localIP)
                                    }
                                    onTunnelUpdate?.invoke(decoded)
                                }
                                is BridgeMessage.Heartbeat -> {
                                    if (decoded.isReply) {
                                        val now = System.currentTimeMillis()
                                        val rtt = (now - decoded.timestampMs).coerceAtLeast(1L)
                                        if (rtt in 1L..10_000L) {
                                            _latencyMs.value = rtt
                                            val cur = _connectionState.value
                                            if (cur is ConnectionState.Connected) {
                                                _connectionState.value = cur.copy(latencyMs = rtt)
                                            }
                                        }
                                    } else {
                                        send(
                                            Frame.Text(
                                                BridgeCodec.encode(
                                                    BridgeMessage.Heartbeat(timestampMs = decoded.timestampMs, isReply = true)
                                                )
                                            )
                                        )
                                    }
                                }
                                else -> _incomingMessages.emit(decoded)
                            }
                        }
                    }
                } finally {
                    heartbeatJob.cancel()
                    senderJob.cancel()
                }
            }
            SessionOutcome(
                didConnect = didConnect && !authRejected,
                error = rejectReason,
                authRejected = authRejected
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SessionOutcome(
                didConnect = didConnect && !authRejected,
                error = rejectReason ?: t.message ?: if (isRemote) "Tunnel unreachable" else "Wi-Fi unreachable",
                authRejected = authRejected
            )
        }
    }

    private fun drainStaleOutgoing() {
        val keep = mutableListOf<BridgeMessage>()
        while (true) {
            val next = outgoingQueue.tryReceive().getOrNull() ?: break
            // Never keep stale pointer moves, heartbeats, or old telemetry across sessions
            if (next is BridgeMessage.TrackpadEvent ||
                next is BridgeMessage.Telemetry ||
                next is BridgeMessage.Heartbeat
            ) {
                continue
            }
            if (keep.size < 24) keep.add(next)
        }
        keep.forEach { outgoingQueue.trySend(it) }
    }

    fun send(message: BridgeMessage): Boolean {
        if (_connectionState.value !is ConnectionState.Connected) {
            if (message is BridgeMessage.TrackpadEvent ||
                message is BridgeMessage.Telemetry ||
                message is BridgeMessage.Heartbeat
            ) {
                return false
            }
        }
        return outgoingQueue.trySend(message).isSuccess
    }

    fun disconnect(userInitiated: Boolean = true) {
        userDisconnected = userInitiated
        activeTargetKey = null
        handoffProbeJob?.cancel()
        handoffProbeJob = null
        sessionJob?.cancel()
        sessionJob = null
        wakeSignal?.complete(Unit)
        wakeSignal = null
        _latencyMs.value = null
        _connectionState.value = ConnectionState.Disconnected
    }

    fun close() {
        disconnect(userInitiated = true)
        httpClient.close()
    }
}
