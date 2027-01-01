package com.aymen.dexbridge.android.share

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import com.aymen.dexbridge.android.notification.DexNotificationManager
import com.aymen.dexbridge.android.notification.TransferDirection
import com.aymen.dexbridge.android.notification.TransferNotificationPayload
import com.aymen.dexbridge.shared.domain.ConnectionState
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import com.aymen.dexbridge.shared.transport.BridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class ActiveTransfer(
    val id: String,
    val fileName: String,
    val direction: TransferDirection,
    val bytesDone: Long,
    val totalBytes: Long,
    val speedBps: Long = 0L,
    val progress: Float? = null
)

data class PendingFileOffer(
    val offer: BridgeMessage.FileOffer,
    val queuedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class TransferRecord(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val sizeLabel: String,
    val timestampLabel: String,
    val uriString: String? = null,
    val filePath: String? = null,
    val succeeded: Boolean = true
)

@Serializable
data class ReceivedFileRecord(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val remotePath: String,
    val contentUri: String? = null,
    val mimeType: String? = null,
    val isDirectory: Boolean = false,
    val timestampLabel: String
)

class FileTransferManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val bridgeClient: BridgeClient,
    private val notifications: DexNotificationManager,
    private val lanHostResolver: () -> String?
) {
    private val prefs = context.getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _activeTransfers = MutableStateFlow<List<ActiveTransfer>>(emptyList())
    val activeTransfers: StateFlow<List<ActiveTransfer>> = _activeTransfers.asStateFlow()

    private val _pendingOffers = MutableStateFlow<List<PendingFileOffer>>(emptyList())
    val pendingOffers: StateFlow<List<PendingFileOffer>> = _pendingOffers.asStateFlow()

    private val _transferHistory = MutableStateFlow(loadHistory())
    val transferHistory: StateFlow<List<TransferRecord>> = _transferHistory.asStateFlow()

    private val _receivedFromMac = MutableStateFlow(loadReceived())
    val receivedFromMac: StateFlow<List<ReceivedFileRecord>> = _receivedFromMac.asStateFlow()

    private val _statusEvent = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val statusEvent = _statusEvent.asSharedFlow()

    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val activeOfferIds = ConcurrentHashMap.newKeySet<String>()

    fun resolveHostAndToken(): Pair<String, String>? {
        val token = prefs.getString("token", null)?.takeIf { it.isNotBlank() } ?: return null
        val host = lanHostResolver()?.takeIf { it.isNotBlank() } ?: return null
        return host to token
    }

    fun cancel(transferId: String) {
        cancelFlags[transferId]?.set(true)
        removeActive(transferId)
        notifications.dismissTransferProgress(transferId, _activeTransfers.value.size)
    }

    fun enqueueUploads(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val creds = resolveHostAndToken()
        if (creds == null) {
            _statusEvent.tryEmit("Scan Mac QR code first")
            notifications.showTransferFailed(
                transferId = UUID.randomUUID().toString(),
                fileName = if (uris.size == 1) "file" else "${uris.size} files",
                direction = TransferDirection.UPLOAD,
                reason = "Not paired with Mac yet"
            )
            return
        }
        val (host, token) = creds
        val connState = bridgeClient.connectionState.value
        if (connState is ConnectionState.Connected && connState.isRemote) {
            _statusEvent.tryEmit("Large file transfer requires Wi-Fi (trying saved LAN IP)")
        }

        scope.launch(Dispatchers.IO) {
            var okCount = 0
            for (uri in uris) {
                val (name, totalBytes, _) = BinaryTransferClient.resolveFileMetadata(context, uri)
                val id = UUID.randomUUID().toString()
                val cancelled = AtomicBoolean(false)
                cancelFlags[id] = cancelled
                val startMs = System.currentTimeMillis()
                upsertActive(
                    ActiveTransfer(
                        id = id,
                        fileName = name,
                        direction = TransferDirection.UPLOAD,
                        bytesDone = 0L,
                        totalBytes = totalBytes,
                        progress = if (totalBytes > 0L) 0f else null
                    )
                )
                postProgress(id, name, TransferDirection.UPLOAD, 0L, totalBytes, 0L, "active")

                val result = BinaryTransferClient.sendFile(
                    context = context,
                    uri = uri,
                    host = host,
                    token = token,
                    transferId = id,
                    isCancelled = { cancelled.get() }
                ) { sent, total ->
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.1)
                    val speed = (sent / elapsedSec).toLong()
                    val pct = if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    upsertActive(ActiveTransfer(id, name, TransferDirection.UPLOAD, sent, total, speed, pct))
                    postProgress(id, name, TransferDirection.UPLOAD, sent, total, speed, "active")
                }

                cancelFlags.remove(id)
                removeActive(id)
                notifications.dismissTransferProgress(id, _activeTransfers.value.size)

                val sizeLabel = if (totalBytes > 0L) DexNotificationManager.formatBytes(totalBytes) else "—"
                val succeeded = result != null && !cancelled.get()
                recordHistory(
                    TransferRecord(
                        id = id,
                        fileName = name,
                        sizeLabel = sizeLabel,
                        timestampLabel = nowTimeLabel(),
                        uriString = uri.toString(),
                        succeeded = succeeded
                    )
                )
                if (succeeded) {
                    okCount++
                    postProgress(id, name, TransferDirection.UPLOAD, maxOf(totalBytes, 0L), totalBytes, 0L, "done")
                    notifications.showTransferCompleted(id, name, TransferDirection.UPLOAD, totalBytes)
                } else if (cancelled.get()) {
                    postProgress(id, name, TransferDirection.UPLOAD, 0L, totalBytes, 0L, "cancelled")
                    _statusEvent.tryEmit("Cancelled $name")
                } else {
                    val reason = "Could not reach Mac on $host:47893 (Wi-Fi required)"
                    postProgress(id, name, TransferDirection.UPLOAD, 0L, totalBytes, 0L, "failed", reason)
                    notifications.showTransferFailed(id, name, TransferDirection.UPLOAD, reason)
                }
            }
            if (okCount > 0) {
                _statusEvent.tryEmit("Sent $okCount file${if (okCount == 1) "" else "s"} → Mac ~/Downloads")
            }
        }
    }

    fun enqueueLocalFileUpload(file: File, exportName: String) {
        val creds = resolveHostAndToken()
        if (creds == null) {
            _statusEvent.tryEmit("Scan Mac QR code first")
            return
        }
        val (host, token) = creds
        val id = UUID.randomUUID().toString()
        val totalBytes = file.length()
        val cancelled = AtomicBoolean(false)
        cancelFlags[id] = cancelled

        scope.launch(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            upsertActive(ActiveTransfer(id, exportName, TransferDirection.UPLOAD, 0L, totalBytes, 0L, 0f))
            postProgress(id, exportName, TransferDirection.UPLOAD, 0L, totalBytes, 0L, "active")

            val result = BinaryTransferClient.sendLocalFile(
                file = file,
                exportName = exportName,
                host = host,
                token = token,
                transferId = id,
                isCancelled = { cancelled.get() }
            ) { sent, total ->
                val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.1)
                val speed = (sent / elapsedSec).toLong()
                val pct = if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                upsertActive(ActiveTransfer(id, exportName, TransferDirection.UPLOAD, sent, total, speed, pct))
                postProgress(id, exportName, TransferDirection.UPLOAD, sent, total, speed, "active")
            }

            cancelFlags.remove(id)
            removeActive(id)
            notifications.dismissTransferProgress(id, _activeTransfers.value.size)

            val succeeded = result != null && !cancelled.get()
            recordHistory(
                TransferRecord(
                    id = id,
                    fileName = exportName,
                    sizeLabel = DexNotificationManager.formatBytes(totalBytes),
                    timestampLabel = nowTimeLabel(),
                    filePath = file.absolutePath,
                    succeeded = succeeded
                )
            )
            if (succeeded) {
                postProgress(id, exportName, TransferDirection.UPLOAD, totalBytes, totalBytes, 0L, "done")
                notifications.showTransferCompleted(id, exportName, TransferDirection.UPLOAD, totalBytes)
                _statusEvent.tryEmit("Sent $exportName → Mac ~/Downloads")
            } else if (cancelled.get()) {
                postProgress(id, exportName, TransferDirection.UPLOAD, 0L, totalBytes, 0L, "cancelled")
            } else {
                val reason = "Could not reach Mac on $host:47893"
                postProgress(id, exportName, TransferDirection.UPLOAD, 0L, totalBytes, 0L, "failed", reason)
                notifications.showTransferFailed(id, exportName, TransferDirection.UPLOAD, reason)
            }
        }
    }

    fun handleFileOffer(offer: BridgeMessage.FileOffer) {
        if (!activeOfferIds.add(offer.offerId)) return

        val creds = resolveHostAndToken()
        if (creds == null) {
            activeOfferIds.remove(offer.offerId)
            queuePendingOffer(offer)
            return
        }
        val (host, token) = creds
        val id = offer.offerId
        val cancelled = AtomicBoolean(false)
        cancelFlags[id] = cancelled

        scope.launch(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            val connState = bridgeClient.connectionState.value
            val isRemoteOnly = connState is ConnectionState.Connected && connState.isRemote

            upsertActive(
                ActiveTransfer(
                    id = id,
                    fileName = offer.name,
                    direction = TransferDirection.DOWNLOAD,
                    bytesDone = 0L,
                    totalBytes = offer.size,
                    progress = if (offer.size > 0L) 0f else null
                )
            )
            bridgeClient.send(BridgeMessage.FileOfferAck(offerId = id, status = "downloading"))

            val pullResult = BinaryTransferClient.pullOfferedFile(
                context = context,
                host = host,
                token = token,
                offerId = id,
                fileName = offer.name,
                mimeType = offer.mimeType,
                isCancelled = { cancelled.get() }
            ) { received, total ->
                val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.1)
                val speed = (received / elapsedSec).toLong()
                val pct = if (total > 0L) (received.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                upsertActive(ActiveTransfer(id, offer.name, TransferDirection.DOWNLOAD, received, total, speed, pct))
                postProgress(id, offer.name, TransferDirection.DOWNLOAD, received, total, speed, "active")
            }

            cancelFlags.remove(id)
            activeOfferIds.remove(id)
            removeActive(id)
            notifications.dismissTransferProgress(id, _activeTransfers.value.size)

            if (pullResult != null && !cancelled.get()) {
                _pendingOffers.value = _pendingOffers.value.filterNot { it.offer.offerId == id }
                MediaScannerConnection.scanFile(context, arrayOf(pullResult.savedPath), arrayOf(pullResult.mimeType), null)
                recordReceived(
                    ReceivedFileRecord(
                        id = id,
                        name = pullResult.fileName,
                        remotePath = pullResult.savedPath,
                        contentUri = pullResult.contentUri.toString(),
                        mimeType = pullResult.mimeType,
                        isDirectory = false,
                        timestampLabel = nowTimeLabel()
                    )
                )
                bridgeClient.send(
                    BridgeMessage.FileOfferAck(
                        offerId = id,
                        status = "completed",
                        savedPath = pullResult.savedPath
                    )
                )
                postProgress(id, pullResult.fileName, TransferDirection.DOWNLOAD, pullResult.sizeBytes, pullResult.sizeBytes, 0L, "done")
                notifications.showTransferCompleted(
                    transferId = id,
                    fileName = pullResult.fileName,
                    direction = TransferDirection.DOWNLOAD,
                    sizeBytes = pullResult.sizeBytes,
                    contentUri = pullResult.contentUri,
                    mimeType = pullResult.mimeType,
                    savedPath = pullResult.savedPath
                )
                _statusEvent.tryEmit("Saved ${pullResult.fileName} to Download/GalaxDeck")
            } else if (cancelled.get()) {
                bridgeClient.send(BridgeMessage.FileOfferAck(offerId = id, status = "cancelled"))
                postProgress(id, offer.name, TransferDirection.DOWNLOAD, 0L, offer.size, 0L, "cancelled")
            } else if (isRemoteOnly) {
                queuePendingOffer(offer)
                bridgeClient.send(
                    BridgeMessage.FileOfferAck(
                        offerId = id,
                        status = "waiting_wifi",
                        error = "Phone is on Cloudflare — queued until Wi-Fi connects"
                    )
                )
            } else {
                val reason = "Could not download from $host:47893"
                queuePendingOffer(offer, notify = false)
                bridgeClient.send(BridgeMessage.FileOfferAck(offerId = id, status = "failed", error = reason))
                notifications.showTransferFailed(id, offer.name, TransferDirection.DOWNLOAD, reason, canRetry = true)
            }
        }
    }

    fun recordAdbFileReceived(msg: BridgeMessage.FileReceived) {
        MediaScannerConnection.scanFile(context, arrayOf(msg.remotePath), null, null)
        recordReceived(
            ReceivedFileRecord(
                name = msg.name,
                remotePath = msg.remotePath,
                isDirectory = msg.isDirectory,
                timestampLabel = nowTimeLabel()
            )
        )
        notifications.showTransferCompleted(
            transferId = "adb-${msg.name.hashCode()}-${msg.timestampMs}",
            fileName = msg.name,
            direction = TransferDirection.DOWNLOAD,
            sizeBytes = -1L,
            savedPath = msg.remotePath
        )
    }

    fun retryPendingOffers() {
        val pending = _pendingOffers.value
        if (pending.isEmpty()) return
        val cutoff = System.currentTimeMillis() - 15 * 60_000L
        val fresh = pending.filter { it.queuedAtMs >= cutoff }
        _pendingOffers.value = fresh
        fresh.forEach { handleFileOffer(it.offer) }
    }

    private fun queuePendingOffer(offer: BridgeMessage.FileOffer, notify: Boolean = true) {
        val current = _pendingOffers.value.filterNot { it.offer.offerId == offer.offerId }
        _pendingOffers.value = (listOf(PendingFileOffer(offer)) + current).take(12)
        if (notify) {
            notifications.showTransferWaitingForWifi(offer.offerId, offer.name, offer.size)
        }
    }

    private fun upsertActive(transfer: ActiveTransfer) {
        val current = _activeTransfers.value.toMutableList()
        val idx = current.indexOfFirst { it.id == transfer.id }
        if (idx >= 0) current[idx] = transfer else current.add(0, transfer)
        _activeTransfers.value = current

        notifications.showTransferProgress(
            TransferNotificationPayload(
                id = transfer.id,
                fileName = transfer.fileName,
                direction = transfer.direction,
                bytesDone = transfer.bytesDone,
                totalBytes = transfer.totalBytes,
                speedBps = transfer.speedBps,
                activeCount = current.size
            )
        )
    }

    private fun removeActive(id: String) {
        _activeTransfers.value = _activeTransfers.value.filterNot { it.id == id }
    }

    private fun postProgress(
        transferId: String,
        fileName: String,
        direction: TransferDirection,
        bytesDone: Long,
        totalBytes: Long,
        speedBps: Long,
        state: String,
        error: String? = null
    ) {
        bridgeClient.send(
            BridgeMessage.TransferProgress(
                transferId = transferId,
                fileName = fileName,
                direction = if (direction == TransferDirection.UPLOAD) "upload" else "download",
                bytesDone = bytesDone,
                totalBytes = totalBytes,
                state = state,
                speedBps = speedBps,
                error = error
            )
        )
    }

    private fun recordHistory(entry: TransferRecord) {
        val updated = (listOf(entry) + _transferHistory.value).take(24)
        _transferHistory.value = updated
        runCatching {
            prefs.edit().putString("transfer_history_v1", json.encodeToString(updated)).apply()
        }
    }

    private fun recordReceived(entry: ReceivedFileRecord) {
        val updated = (listOf(entry) + _receivedFromMac.value.filterNot { it.id == entry.id }).take(16)
        _receivedFromMac.value = updated
        runCatching {
            prefs.edit().putString("received_from_mac_v1", json.encodeToString(updated)).apply()
        }
    }

    private fun loadHistory(): List<TransferRecord> {
        val raw = prefs.getString("transfer_history_v1", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<TransferRecord>>(raw) }.getOrDefault(emptyList())
    }

    private fun loadReceived(): List<ReceivedFileRecord> {
        val raw = prefs.getString("received_from_mac_v1", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ReceivedFileRecord>>(raw) }.getOrDefault(emptyList())
    }

    private fun nowTimeLabel(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
}
