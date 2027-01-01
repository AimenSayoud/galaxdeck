package com.aymen.dexbridge.android.notification

import android.Manifest
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aymen.dexbridge.android.R
import com.aymen.dexbridge.android.audio.AudioPlaybackState
import com.aymen.dexbridge.android.audio.AudioStreamMode
import com.aymen.dexbridge.android.audio.UpSource
import com.aymen.dexbridge.android.ui.MainActivity
import com.aymen.dexbridge.shared.domain.ConnectionState
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import kotlin.math.roundToInt

enum class TransferDirection { UPLOAD, DOWNLOAD }

data class TransferNotificationPayload(
    val id: String,
    val fileName: String,
    val direction: TransferDirection,
    val bytesDone: Long,
    val totalBytes: Long,
    val speedBps: Long,
    val activeCount: Int = 1
)

class DexNotificationManager(
    private val context: Context,
    private val preferences: NotificationPreferences,
    private val store: NotificationCenterStore
) {
    private val nm = context.getSystemService(NotificationManager::class.java)

    fun ensureChannels() {
        // Clean up legacy single-channel ID from v1.0 builds
        runCatching { nm.deleteNotificationChannel("galaxdeck_bridge_channel") }

        val group = NotificationChannelGroup(GROUP_ID, "GalaxDeck Continuity")
        nm.createNotificationChannelGroup(group)

        val channels = listOf(
            NotificationChannel(
                CHANNEL_CONNECTION,
                "Background Connection Bar",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent status bar showing Mac link, transport, latency, and quick actions"
                this.group = GROUP_ID
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_TRANSFERS_PROGRESS,
                "File Transfer Progress",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live upload and download progress bars between phone and Mac"
                this.group = GROUP_ID
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_TRANSFERS_DONE,
                "File Transfer Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications when files finish sending, arrive from Mac, or fail"
                this.group = GROUP_ID
                enableLights(true)
                lightColor = Color.parseColor("#38BDF8")
                setShowBadge(true)
            },
            NotificationChannel(
                CHANNEL_CLIPBOARD,
                "Clipboard & Links from Mac",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Quick actions for copied text and links received from your Mac"
                this.group = GROUP_ID
                setShowBadge(false)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_AUDIO,
                "Duplex Audio Stream",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing controls while streaming Mac audio or phone microphone"
                this.group = GROUP_ID
                setShowBadge(false)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_ALERTS,
                "Smart Link & System Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Important alerts: pairing token changes, Cloudflare handoffs, and recovery prompts"
                this.group = GROUP_ID
                enableLights(true)
                lightColor = Color.parseColor("#10B981")
                setShowBadge(true)
            }
        )
        nm.createNotificationChannels(channels)
    }

    private fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return nm.areNotificationsEnabled()
    }

    private fun safeNotify(id: Int, notification: Notification) {
        if (!canPost()) return
        runCatching { nm.notify(id, notification) }
    }

    fun cancel(id: Int) {
        runCatching { nm.cancel(id) }
    }

    // -------------------------------------------------------------------------
    // 1. Persistent Background Connection Work Notification
    // -------------------------------------------------------------------------

    fun buildConnectionNotification(
        state: ConnectionState,
        pairedMacName: String?,
        macTelemetry: BridgeMessage.MacTelemetry?,
        activeTransferCount: Int,
        hasSavedPairing: Boolean,
        mirroredCount: Int
    ): Notification {
        val openPending = openAppPendingIntent(requestCode = 10)
        val macLabel = pairedMacName?.takeIf { it.isNotBlank() } ?: "Mac"

        val (title, subText, shortText, accent, iconRes) = when (state) {
            is ConnectionState.Connected -> {
                val rtt = state.latencyMs?.let { " · ${it}ms" } ?: ""
                val via = if (state.isRemote) "Cloudflare" else "Wi-Fi"
                val icon = if (state.isRemote) R.drawable.ic_stat_galaxdeck_cf else R.drawable.ic_stat_galaxdeck
                val accent = if (state.isRemote) COLOR_CYAN else COLOR_EMERALD
                val summary = buildString {
                    append("$via Direct$rtt")
                    if (activeTransferCount > 0) append(" · $activeTransferCount transfer${if (activeTransferCount > 1) "s" else ""}")
                    macTelemetry?.let { append(" · Mac ${it.batteryPercent}%") }
                }
                Quintuple(
                    "Linked · $via",
                    state.macName ?: macLabel,
                    summary,
                    accent,
                    icon
                )
            }
            is ConnectionState.Connecting -> {
                val via = if (state.isRemote) "Cloudflare" else "Wi-Fi"
                val icon = if (state.isRemote) R.drawable.ic_stat_galaxdeck_cf else R.drawable.ic_stat_galaxdeck
                Quintuple(
                    "Connecting via $via…",
                    "Try #${state.attempt}",
                    "$macLabel · ${state.host}",
                    COLOR_AMBER,
                    icon
                )
            }
            ConnectionState.Discovering -> Quintuple(
                "Searching for Mac…",
                "Bonjour",
                "Scanning Wi-Fi & Hotspot",
                COLOR_AMBER,
                R.drawable.ic_stat_galaxdeck
            )
            is ConnectionState.Error -> {
                if (state.isAuthError) {
                    Quintuple(
                        "Re-scan Mac QR",
                        "Token Changed",
                        "Open GalaxDeck Settings on Mac",
                        COLOR_CORAL,
                        R.drawable.ic_stat_alert
                    )
                } else {
                    val retry = state.nextRetryInSec?.let { "Retrying in ${it}s" } ?: "Auto-retrying"
                    Quintuple(
                        "Waiting for Mac",
                        macLabel,
                        "$retry · ${state.message.take(38)}",
                        COLOR_AMBER,
                        R.drawable.ic_stat_galaxdeck_cf
                    )
                }
            }
            ConnectionState.Disconnected -> Quintuple(
                "GalaxDeck Paused",
                "Offline",
                if (hasSavedPairing) "Tap Reconnect to resume with last scan" else "Open app to scan Mac QR code",
                COLOR_MUTED,
                R.drawable.ic_stat_galaxdeck
            )
        }

        val bigBody = buildString {
            append(shortText)
            macTelemetry?.let {
                append("\nMac CPU ${it.cpuPercent}% · RAM ${it.ramPercent}% (${it.ramUsedGb}/${it.ramTotalGb}G)")
            }
            if (mirroredCount > 0) {
                append("\nSynced $mirroredCount notification${if (mirroredCount == 1) "" else "s"} this session")
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_CONNECTION)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setContentText(shortText)
            .setSubText(subText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigBody))
            .setColor(accent)
            .setColorized(false)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(state is ConnectionState.Connected)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (preferences.current.showConnectionActions) {
            when (state) {
                is ConnectionState.Connected -> {
                    builder.addAction(
                        R.drawable.ic_stat_clipboard,
                        "Push Clip",
                        actionBroadcastIntent(NotificationActionReceiver.ACTION_PUSH_CLIPBOARD, 101)
                    )
                    builder.addAction(
                        R.drawable.ic_stat_galaxdeck,
                        "Snap DeX",
                        actionBroadcastIntent(NotificationActionReceiver.ACTION_SNAP_DEX, 102)
                    )
                    builder.addAction(
                        0,
                        "Disconnect",
                        actionBroadcastIntent(NotificationActionReceiver.ACTION_DISCONNECT, 103)
                    )
                }
                is ConnectionState.Connecting, ConnectionState.Discovering, is ConnectionState.Error -> {
                    builder.addAction(
                        0,
                        "Retry Now",
                        actionBroadcastIntent(NotificationActionReceiver.ACTION_RECONNECT, 104)
                    )
                    builder.addAction(
                        0,
                        "Pause",
                        actionBroadcastIntent(NotificationActionReceiver.ACTION_DISCONNECT, 105)
                    )
                }
                ConnectionState.Disconnected -> {
                    if (hasSavedPairing) {
                        builder.addAction(
                            0,
                            "Reconnect",
                            actionBroadcastIntent(NotificationActionReceiver.ACTION_RECONNECT, 106)
                        )
                    }
                    builder.addAction(0, "Open", openPending)
                }
            }
        }

        return builder.build()
    }

    fun updateConnectionNotification(
        state: ConnectionState,
        pairedMacName: String?,
        macTelemetry: BridgeMessage.MacTelemetry?,
        activeTransferCount: Int,
        hasSavedPairing: Boolean,
        mirroredCount: Int
    ) {
        safeNotify(
            NOTIF_CONNECTION_ID,
            buildConnectionNotification(
                state = state,
                pairedMacName = pairedMacName,
                macTelemetry = macTelemetry,
                activeTransferCount = activeTransferCount,
                hasSavedPairing = hasSavedPairing,
                mirroredCount = mirroredCount
            )
        )
    }

    // -------------------------------------------------------------------------
    // 2. File Transfer Progress & Completion Notifications (Grouped!)
    // -------------------------------------------------------------------------

    fun showTransferProgress(payload: TransferNotificationPayload) {
        if (!preferences.current.showTransferProgress) return

        val verb = if (payload.direction == TransferDirection.UPLOAD) "Sending to Mac" else "Receiving from Mac"
        val hasTotal = payload.totalBytes > 0L
        val pct = if (hasTotal) ((payload.bytesDone * 100.0) / payload.totalBytes).roundToInt().coerceIn(0, 100) else 0
        val bytesText = if (hasTotal) {
            "${formatBytes(payload.bytesDone)} / ${formatBytes(payload.totalBytes)}"
        } else {
            formatBytes(payload.bytesDone)
        }
        val speedText = if (payload.speedBps > 0L) " · ${formatBytes(payload.speedBps)}/s" else ""
        val etaText = if (hasTotal && payload.speedBps > 1024L && payload.bytesDone < payload.totalBytes) {
            val sec = ((payload.totalBytes - payload.bytesDone) / payload.speedBps).coerceAtLeast(1L)
            " · ${formatDuration(sec)}"
        } else ""

        val cancelIntent = actionBroadcastIntent(
            NotificationActionReceiver.ACTION_CANCEL_TRANSFER,
            requestCode = 3000 + (payload.id.hashCode() and 0x0FFF)
        ) {
            putExtra(NotificationActionReceiver.EXTRA_TRANSFER_ID, payload.id)
        }

        val notifId = transferNotifId(payload.id)
        val notif = NotificationCompat.Builder(context, CHANNEL_TRANSFERS_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_transfer)
            .setContentTitle(if (hasTotal) "$verb · $pct%" else verb)
            .setContentText(payload.fileName)
            .setSubText("$bytesText$speedText$etaText")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("${payload.fileName}\n$bytesText$speedText$etaText")
            )
            .setColor(COLOR_CYAN)
            .setProgress(100, pct, !hasTotal)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_TRANSFERS)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent(requestCode = 20, extraTab = "share"))
            .addAction(0, "Cancel", cancelIntent)
            .build()

        safeNotify(notifId, notif)
        if (payload.activeCount > 1) {
            updateTransferSummary(payload.activeCount)
        }
    }

    fun dismissTransferProgress(transferId: String, remainingActive: Int) {
        cancel(transferNotifId(transferId))
        if (remainingActive <= 1) {
            cancel(NOTIF_TRANSFER_SUMMARY_ID)
        } else {
            updateTransferSummary(remainingActive)
        }
    }

    private fun updateTransferSummary(activeCount: Int) {
        val summary = NotificationCompat.Builder(context, CHANNEL_TRANSFERS_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_transfer)
            .setContentTitle("GalaxDeck File Transfers")
            .setContentText("$activeCount active transfer${if (activeCount == 1) "" else "s"}…")
            .setGroup(GROUP_TRANSFERS)
            .setGroupSummary(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(COLOR_CYAN)
            .setContentIntent(openAppPendingIntent(requestCode = 21, extraTab = "share"))
            .build()
        safeNotify(NOTIF_TRANSFER_SUMMARY_ID, summary)
    }

    fun showTransferCompleted(
        transferId: String,
        fileName: String,
        direction: TransferDirection,
        sizeBytes: Long,
        contentUri: Uri? = null,
        mimeType: String? = null,
        savedPath: String? = null
    ) {
        val title = if (direction == TransferDirection.UPLOAD) "Sent to Mac" else "Received from Mac"
        val sizePart = if (sizeBytes > 0) " (${formatBytes(sizeBytes)})" else ""
        val destPart = if (direction == TransferDirection.UPLOAD) {
            "Saved to Mac ~/Downloads"
        } else {
            "Saved to Download/GalaxDeck"
        }

        store.post(
            AppNotificationItem(
                id = "tx-$transferId",
                category = AppNotificationCategory.TRANSFER,
                severity = AppNotificationSeverity.SUCCESS,
                title = "$title$sizePart",
                body = "$fileName · $destPart",
                fileUri = contentUri?.toString()
            )
        )

        if (!preferences.current.showTransferCompleted || preferences.current.quietMode) return

        val openContentIntent = if (direction == TransferDirection.DOWNLOAD && contentUri != null) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mimeType?.ifBlank { "*/*" } ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PendingIntent.getActivity(
                context,
                4000 + (transferId.hashCode() and 0x0FFF),
                viewIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            openAppPendingIntent(requestCode = 22, extraTab = "share")
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_TRANSFERS_DONE)
            .setSmallIcon(R.drawable.ic_stat_transfer)
            .setContentTitle("$title$sizePart")
            .setContentText("$fileName · $destPart")
            .setColor(COLOR_EMERALD)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openContentIntent)

        if (direction == TransferDirection.DOWNLOAD) {
            if (contentUri != null) {
                builder.addAction(0, "Open File", openContentIntent)
            }
            val downloadsIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val folderPending = PendingIntent.getActivity(
                context,
                5000 + (transferId.hashCode() and 0x0FFF),
                downloadsIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "Downloads", folderPending)
        }

        safeNotify(transferDoneNotifId(transferId), builder.build())
    }

    fun showTransferFailed(
        transferId: String,
        fileName: String,
        direction: TransferDirection,
        reason: String,
        canRetry: Boolean = false
    ) {
        val verb = if (direction == TransferDirection.UPLOAD) "Upload failed" else "Download failed"
        store.post(
            AppNotificationItem(
                id = "tx-fail-$transferId",
                category = AppNotificationCategory.TRANSFER,
                severity = AppNotificationSeverity.ERROR,
                title = "$verb: $fileName",
                body = reason
            )
        )

        if (!preferences.current.showTransferCompleted) return

        val builder = NotificationCompat.Builder(context, CHANNEL_TRANSFERS_DONE)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle("$verb · $fileName")
            .setContentText(reason)
            .setColor(COLOR_CORAL)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(requestCode = 23, extraTab = "share"))

        if (canRetry) {
            val retryIntent = actionBroadcastIntent(
                NotificationActionReceiver.ACTION_RETRY_OFFERS,
                requestCode = 6000 + (transferId.hashCode() and 0x0FFF)
            )
            builder.addAction(0, "Retry", retryIntent)
        }

        safeNotify(transferDoneNotifId(transferId), builder.build())
    }

    fun showTransferWaitingForWifi(offerId: String, fileName: String, sizeBytes: Long) {
        val sizePart = if (sizeBytes > 0) " (${formatBytes(sizeBytes)})" else ""
        store.post(
            AppNotificationItem(
                id = "tx-wait-$offerId",
                category = AppNotificationCategory.TRANSFER,
                severity = AppNotificationSeverity.WARNING,
                title = "Queued for Wi-Fi: $fileName$sizePart",
                body = "Will download automatically as soon as both devices are on Wi-Fi"
            )
        )
        if (!preferences.current.showTransferCompleted) return

        val notif = NotificationCompat.Builder(context, CHANNEL_TRANSFERS_DONE)
            .setSmallIcon(R.drawable.ic_stat_galaxdeck_cf)
            .setContentTitle("Queued for Wi-Fi")
            .setContentText("$fileName$sizePart will download when back on Wi-Fi")
            .setColor(COLOR_AMBER)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(requestCode = 24, extraTab = "share"))
            .addAction(
                0,
                "Retry Now",
                actionBroadcastIntent(NotificationActionReceiver.ACTION_RETRY_OFFERS, 6500)
            )
            .build()
        safeNotify(transferDoneNotifId(offerId), notif)
    }

    // -------------------------------------------------------------------------
    // 3. Duplex Audio Notification Bar
    // -------------------------------------------------------------------------

    fun updateAudioNotification(state: AudioPlaybackState, mode: AudioStreamMode) {
        if (!preferences.current.showAudioBar || state is AudioPlaybackState.Idle) {
            cancel(NOTIF_AUDIO_ID)
            return
        }

        val dirLabel = when {
            mode.down && mode.up == UpSource.MIC -> "Full Duplex · Mac ↔ Phone"
            mode.up == UpSource.MIC -> "Phone Mic → Mac"
            else -> "Mac Audio → Phone"
        }

        val (text, color) = when (state) {
            is AudioPlaybackState.Playing -> {
                val via = if (state.isUSB) "USB" else "Wi-Fi"
                "$via · ${state.bufferMs}ms buffer · ${state.lost} lost" to COLOR_EMERALD
            }
            is AudioPlaybackState.Connecting -> "Connecting audio (${state.host})…" to COLOR_AMBER
            is AudioPlaybackState.Error -> state.message to COLOR_CORAL
            AudioPlaybackState.Idle -> return
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_AUDIO)
            .setSmallIcon(R.drawable.ic_stat_audio)
            .setContentTitle(dirLabel)
            .setContentText(text)
            .setColor(color)
            .setOngoing(state !is AudioPlaybackState.Error)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent(requestCode = 30, extraTab = "connect"))
            .addAction(
                0,
                "Stop Audio",
                actionBroadcastIntent(NotificationActionReceiver.ACTION_STOP_AUDIO, 301)
            )
            .build()

        safeNotify(NOTIF_AUDIO_ID, notif)
    }

    // -------------------------------------------------------------------------
    // 4. Mac Clipboard & Link Notification
    // -------------------------------------------------------------------------

    fun showClipboardFromMac(text: String, isUrl: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        store.post(
            AppNotificationItem(
                category = AppNotificationCategory.CLIPBOARD,
                severity = AppNotificationSeverity.INFO,
                title = if (isUrl) "Link from Mac" else "Clipboard from Mac",
                body = clean.take(180),
                actionUrl = if (isUrl) clean else null,
                clipText = clean
            )
        )

        if (!preferences.current.showClipboardAlerts || preferences.current.quietMode) return

        val preview = clean.take(110)
        val builder = NotificationCompat.Builder(context, CHANNEL_CLIPBOARD)
            .setSmallIcon(R.drawable.ic_stat_clipboard)
            .setContentTitle(if (isUrl) "Link received from Mac" else "Synced to clipboard from Mac")
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(clean.take(400)))
            .setColor(COLOR_CYAN)
            .setAutoCancel(true)
            .setTimeoutAfter(18_000L)
            .setContentIntent(openAppPendingIntent(requestCode = 40, extraTab = "share"))
            .addAction(
                0,
                "Copy Again",
                actionBroadcastIntent(NotificationActionReceiver.ACTION_COPY_CLIP, 401) {
                    putExtra(NotificationActionReceiver.EXTRA_CLIP_TEXT, clean.take(4000))
                }
            )

        if (isUrl && (clean.startsWith("http://") || clean.startsWith("https://"))) {
            val openUrlIntent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val urlPending = PendingIntent.getActivity(
                context,
                402,
                openUrlIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "Open Link", urlPending)
            builder.setContentIntent(urlPending)
        }

        safeNotify(NOTIF_CLIPBOARD_ID, builder.build())
    }

    // -------------------------------------------------------------------------
    // 5. Smart Link / Cloudflare / Auth Alerts
    // -------------------------------------------------------------------------

    fun showSmartAlert(
        title: String,
        body: String,
        category: AppNotificationCategory = AppNotificationCategory.SYSTEM,
        severity: AppNotificationSeverity = AppNotificationSeverity.INFO,
        isHighPriority: Boolean = false,
        stableId: Int? = null
    ) {
        store.post(
            AppNotificationItem(
                category = category,
                severity = severity,
                title = title,
                body = body
            )
        )

        if (category == AppNotificationCategory.CONNECTION && !preferences.current.showCloudflareSwitchAlerts) return
        if (category == AppNotificationCategory.SYSTEM && !preferences.current.showMacAlerts) return
        if (preferences.current.quietMode && !isHighPriority) return

        val color = when (severity) {
            AppNotificationSeverity.SUCCESS -> COLOR_EMERALD
            AppNotificationSeverity.WARNING -> COLOR_AMBER
            AppNotificationSeverity.ERROR -> COLOR_CORAL
            AppNotificationSeverity.INFO -> COLOR_CYAN
        }

        val icon = when (category) {
            AppNotificationCategory.CONNECTION -> R.drawable.ic_stat_galaxdeck_cf
            AppNotificationCategory.TRANSFER -> R.drawable.ic_stat_transfer
            AppNotificationCategory.AUDIO -> R.drawable.ic_stat_audio
            AppNotificationCategory.CLIPBOARD -> R.drawable.ic_stat_clipboard
            else -> R.drawable.ic_stat_alert
        }

        val builder = NotificationCompat.Builder(
            context,
            if (isHighPriority) CHANNEL_ALERTS else CHANNEL_TRANSFERS_DONE
        )
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setColor(color)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(requestCode = 50))

        safeNotify(stableId ?: (8000 + (title.hashCode() and 0x0FFF)), builder.build())
    }

    fun sendTestNotification() {
        showSmartAlert(
            title = "GalaxDeck Notifications Ready",
            body = "Live connection bar, file transfer progress, clipboard actions, and smart alerts are active.",
            category = AppNotificationCategory.SYSTEM,
            severity = AppNotificationSeverity.SUCCESS,
            isHighPriority = true,
            stableId = 9999
        )
    }

    fun openSystemChannelSettings(channelId: String? = null) {
        val intent = if (channelId != null) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        runCatching { context.startActivity(intent) }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun openAppPendingIntent(requestCode: Int, extraTab: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (extraTab != null) putExtra(EXTRA_OPEN_TAB, extraTab)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun actionBroadcastIntent(
        action: String,
        requestCode: Int,
        configure: (Intent.() -> Unit)? = null
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            configure?.invoke(this)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun transferNotifId(id: String): Int = 2000 + (id.hashCode() and 0x03FF)
    private fun transferDoneNotifId(id: String): Int = 4000 + (id.hashCode() and 0x03FF)

    private data class Quintuple<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )

    companion object {
        const val GROUP_ID = "galaxdeck_group"
        const val GROUP_TRANSFERS = "galaxdeck_transfers_group"

        const val CHANNEL_CONNECTION = "galaxdeck_connection"
        const val CHANNEL_TRANSFERS_PROGRESS = "galaxdeck_transfers_progress"
        const val CHANNEL_TRANSFERS_DONE = "galaxdeck_transfers_done"
        const val CHANNEL_CLIPBOARD = "galaxdeck_clipboard"
        const val CHANNEL_AUDIO = "galaxdeck_audio"
        const val CHANNEL_ALERTS = "galaxdeck_alerts"

        const val NOTIF_CONNECTION_ID = 1001
        const val NOTIF_AUDIO_ID = 1002
        const val NOTIF_CLIPBOARD_ID = 1003
        const val NOTIF_TRANSFER_SUMMARY_ID = 1999

        const val EXTRA_OPEN_TAB = "extra_open_tab"

        private val COLOR_CYAN = Color.parseColor("#38BDF8")
        private val COLOR_EMERALD = Color.parseColor("#10B981")
        private val COLOR_AMBER = Color.parseColor("#F59E0B")
        private val COLOR_CORAL = Color.parseColor("#EF4444")
        private val COLOR_MUTED = Color.parseColor("#64748B")

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
            return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
        }

        private fun formatDuration(seconds: Long): String {
            if (seconds < 60L) return "${seconds}s left"
            val mins = seconds / 60L
            val secs = seconds % 60L
            return "${mins}m ${secs}s left"
        }
    }
}
