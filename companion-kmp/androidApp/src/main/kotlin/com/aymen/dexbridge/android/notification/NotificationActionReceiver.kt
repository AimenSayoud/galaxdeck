package com.aymen.dexbridge.android.notification

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.aymen.dexbridge.android.GalaxDeckCompanionApp
import com.aymen.dexbridge.android.service.BridgeForegroundService
import com.aymen.dexbridge.shared.protocol.BridgeMessage

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? GalaxDeckCompanionApp ?: return
        when (intent.action) {
            ACTION_RECONNECT -> {
                val prefs = context.getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
                prefs.edit().putBoolean("user_disconnected", false).apply()
                val host = prefs.getString("host", "").orEmpty()
                val port = prefs.getInt("port", BridgeMessage.DEFAULT_PORT)
                val token = prefs.getString("token", null)
                val remote = prefs.getString("remote_url", null)
                if (!token.isNullOrBlank() && (host.isNotEmpty() || !remote.isNullOrBlank())) {
                    BridgeForegroundService.start(context, host, port, token, remote)
                    app.bridgeClient.reconnectNow()
                }
            }
            ACTION_DISCONNECT -> {
                val prefs = context.getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
                prefs.edit().putBoolean("user_disconnected", true).apply()
                app.bridgeClient.disconnect(userInitiated = true)
                app.audioStreamClient.stop()
                BridgeForegroundService.stop(context)
            }
            ACTION_PUSH_CLIPBOARD -> {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
                val text = runCatching {
                    cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                }.getOrDefault("")
                if (text.isNotEmpty()) {
                    app.bridgeClient.send(
                        BridgeMessage.SharePayload(
                            kind = BridgeMessage.SharePayload.Kind.CLIPBOARD,
                            content = text
                        )
                    )
                    Toast.makeText(context, "Clipboard sent to Mac", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                }
            }
            ACTION_SNAP_DEX -> {
                val ok = app.bridgeClient.send(
                    BridgeMessage.MacCommand(BridgeMessage.MacCommand.CommandType.SNAP_DEX)
                )
                Toast.makeText(
                    context,
                    if (ok) "Requested DeX screenshot" else "Not connected to Mac",
                    Toast.LENGTH_SHORT
                ).show()
            }
            ACTION_CANCEL_TRANSFER -> {
                val id = intent.getStringExtra(EXTRA_TRANSFER_ID) ?: return
                app.fileTransferManager.cancel(id)
            }
            ACTION_RETRY_OFFERS -> {
                app.fileTransferManager.retryPendingOffers()
            }
            ACTION_STOP_AUDIO -> {
                app.audioStreamClient.stop()
            }
            ACTION_COPY_CLIP -> {
                val text = intent.getStringExtra(EXTRA_CLIP_TEXT).orEmpty()
                if (text.isNotEmpty()) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("GalaxDeck", text))
                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        const val ACTION_RECONNECT = "com.aymen.galaxdeck.ACTION_RECONNECT"
        const val ACTION_DISCONNECT = "com.aymen.galaxdeck.ACTION_DISCONNECT"
        const val ACTION_PUSH_CLIPBOARD = "com.aymen.galaxdeck.ACTION_PUSH_CLIPBOARD"
        const val ACTION_SNAP_DEX = "com.aymen.galaxdeck.ACTION_SNAP_DEX"
        const val ACTION_CANCEL_TRANSFER = "com.aymen.galaxdeck.ACTION_CANCEL_TRANSFER"
        const val ACTION_RETRY_OFFERS = "com.aymen.galaxdeck.ACTION_RETRY_OFFERS"
        const val ACTION_STOP_AUDIO = "com.aymen.galaxdeck.ACTION_STOP_AUDIO"
        const val ACTION_COPY_CLIP = "com.aymen.galaxdeck.ACTION_COPY_CLIP"

        const val EXTRA_TRANSFER_ID = "extra_transfer_id"
        const val EXTRA_CLIP_TEXT = "extra_clip_text"
    }
}
