package com.aymen.dexbridge.android.share

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.aymen.dexbridge.android.GalaxDeckCompanionApp
import com.aymen.dexbridge.android.service.BridgeForegroundService
import com.aymen.dexbridge.shared.protocol.BridgeMessage

class ShareReceiverActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as GalaxDeckCompanionApp
        val action = intent?.action
        val type = intent?.type

        if (action == Intent.ACTION_SEND && type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            if (sharedText.isNotEmpty()) {
                val isUrl = sharedText.startsWith("http://") || sharedText.startsWith("https://")
                val payload = BridgeMessage.SharePayload(
                    kind = if (isUrl) BridgeMessage.SharePayload.Kind.URL else BridgeMessage.SharePayload.Kind.TEXT,
                    content = sharedText,
                    title = subject
                )
                val sent = app.bridgeClient.send(payload)
                Toast.makeText(
                    this,
                    if (sent) "Sent to Mac" else "Pair with Mac first",
                    Toast.LENGTH_SHORT
                ).show()
            }
            finish()
            return
        }

        val uris: List<Uri> = when (action) {
            Intent.ACTION_SEND -> listOfNotNull(extractUri(intent, Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> extractUriList(intent, Intent.EXTRA_STREAM)
            else -> emptyList()
        }

        if (uris.isEmpty()) {
            finish()
            return
        }

        val prefs = getSharedPreferences("galaxdeck_pairing", Context.MODE_PRIVATE)
        val token = prefs.getString("token", null)
        val savedHost = prefs.getString("host", null)
        val savedRemote = prefs.getString("remote_url", null)
        val savedPort = prefs.getInt("port", BridgeMessage.DEFAULT_PORT)
        if (token.isNullOrBlank() || (savedHost.isNullOrBlank() && app.resolveBestLanHost().isNullOrBlank())) {
            Toast.makeText(this, "Scan Mac QR in GalaxDeck first", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Keep process alive via foreground service while uploading large files/videos.
        BridgeForegroundService.start(
            context = applicationContext,
            host = app.resolveBestLanHost().orEmpty(),
            port = savedPort,
            token = token,
            remoteUrl = savedRemote
        )
        Toast.makeText(this, "Sending ${uris.size} file${if (uris.size == 1) "" else "s"} — see notification bar", Toast.LENGTH_SHORT).show()
        app.fileTransferManager.enqueueUploads(uris)
        finish()
    }

    @Suppress("DEPRECATION")
    private fun extractUri(intent: Intent, key: String): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }

    @Suppress("DEPRECATION")
    private fun extractUriList(intent: Intent, key: String): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }
}
