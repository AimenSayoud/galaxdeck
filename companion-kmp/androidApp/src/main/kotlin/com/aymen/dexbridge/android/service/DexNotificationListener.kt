package com.aymen.dexbridge.android.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.aymen.dexbridge.android.GalaxDeckCompanionApp
import com.aymen.dexbridge.android.notification.AppNotificationCategory
import com.aymen.dexbridge.android.notification.AppNotificationItem
import com.aymen.dexbridge.android.notification.AppNotificationSeverity
import com.aymen.dexbridge.shared.protocol.BridgeMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class DexNotificationListener : NotificationListenerService() {

    companion object {
        private val _recentNotifications = MutableStateFlow<List<BridgeMessage.NotificationEvent>>(emptyList())
        val recentNotifications: StateFlow<List<BridgeMessage.NotificationEvent>> = _recentNotifications.asStateFlow()

        private val _mirroredCount = MutableStateFlow(0)
        val mirroredCount: StateFlow<Int> = _mirroredCount.asStateFlow()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val replyActions = ConcurrentHashMap<String, Notification.Action>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = application as GalaxDeckCompanionApp
        scope.launch {
            app.bridgeClient.incomingMessages.collect { msg ->
                if (msg is BridgeMessage.NotificationAction) {
                    handleMacAction(msg)
                }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val app = application as GalaxDeckCompanionApp
        if (app.notificationPreferences.isPackageMuted(sbn.packageName)) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val text = if (bigText.length > rawText.length) bigText else rawText
        if (title.isBlank() && text.isBlank()) return

        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(sbn.packageName)

        if (sbn.notification.category == Notification.CATEGORY_TRANSPORT) {
            app.bridgeClient.send(
                BridgeMessage.NowPlaying(
                    title = title,
                    artist = text,
                    source = appLabel,
                    isPlaying = true
                )
            )
            return
        }

        val replyAction = findReplyAction(sbn.notification)
        if (replyAction != null) {
            replyActions[sbn.key] = replyAction
        }

        val otp = extractOtp("$title $text")
        val event = BridgeMessage.NotificationEvent(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = appLabel,
            title = title,
            text = text,
            canReply = replyAction != null,
            otpCode = otp,
            timestampMs = sbn.postTime
        )

        _recentNotifications.value = (listOf(event) + _recentNotifications.value.filterNot { it.key == event.key }).take(30)
        val sent = app.bridgeClient.send(event)
        if (sent) {
            _mirroredCount.value += 1
        }
        app.notificationCenterStore.post(
            AppNotificationItem(
                id = "mir-${sbn.key}-${sbn.postTime}",
                category = AppNotificationCategory.MIRROR,
                severity = if (otp != null) AppNotificationSeverity.SUCCESS else AppNotificationSeverity.INFO,
                title = if (title.isNotBlank()) "$appLabel · $title" else appLabel,
                body = text.take(200),
                timestampMs = sbn.postTime,
                isRead = true,
                otpCode = otp,
                packageName = sbn.packageName
            )
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        replyActions.remove(sbn.key)
        if (sbn.notification.category == Notification.CATEGORY_TRANSPORT) {
            val app = application as? GalaxDeckCompanionApp ?: return
            app.bridgeClient.send(
                BridgeMessage.NowPlaying(
                    title = "",
                    artist = "",
                    source = sbn.packageName,
                    isPlaying = false
                )
            )
        }
    }

    private fun handleMacAction(action: BridgeMessage.NotificationAction) {
        when (action.action) {
            BridgeMessage.NotificationAction.ActionType.DISMISS -> {
                runCatching { cancelNotification(action.key) }
            }
            BridgeMessage.NotificationAction.ActionType.REPLY -> {
                val replyText = action.replyText ?: return
                val notifAction = replyActions[action.key] ?: return
                val remoteInputs = notifAction.remoteInputs ?: return
                val bundle = Bundle()
                for (input in remoteInputs) {
                    bundle.putCharSequence(input.resultKey, replyText)
                }
                val replyIntent = Intent().apply {
                    RemoteInput.addResultsToIntent(remoteInputs, this, bundle)
                }
                runCatching { notifAction.actionIntent.send(this, 0, replyIntent) }
            }
        }
    }

    private fun findReplyAction(notification: Notification): Notification.Action? =
        notification.actions?.firstOrNull { action ->
            action.remoteInputs?.isNotEmpty() == true
        }

    private fun extractOtp(text: String): String? {
        val lower = text.lowercase()
        val keywords = listOf("code", "otp", "verify", "verification", "pin", "passcode", "token", "رمز", "كود")
        if (keywords.none { lower.contains(it) }) return null
        return Regex("\\b(\\d{4,8})\\b").find(text)?.groupValues?.getOrNull(1)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
