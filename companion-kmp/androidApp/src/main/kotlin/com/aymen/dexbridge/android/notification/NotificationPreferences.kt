package com.aymen.dexbridge.android.notification

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NotificationSettingsState(
    val showConnectionActions: Boolean = true,
    val showTransferProgress: Boolean = true,
    val showTransferCompleted: Boolean = true,
    val showClipboardAlerts: Boolean = true,
    val showAudioBar: Boolean = true,
    val showCloudflareSwitchAlerts: Boolean = true,
    val showMacAlerts: Boolean = true,
    val quietMode: Boolean = false,
    val mutedPackages: Set<String> = emptySet()
)

class NotificationPreferences(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<NotificationSettingsState> = _state.asStateFlow()

    val current: NotificationSettingsState get() = _state.value

    private fun load(): NotificationSettingsState = NotificationSettingsState(
        showConnectionActions = prefs.getBoolean(KEY_CONN_ACTIONS, true),
        showTransferProgress = prefs.getBoolean(KEY_TRANSFER_PROGRESS, true),
        showTransferCompleted = prefs.getBoolean(KEY_TRANSFER_DONE, true),
        showClipboardAlerts = prefs.getBoolean(KEY_CLIPBOARD, true),
        showAudioBar = prefs.getBoolean(KEY_AUDIO, true),
        showCloudflareSwitchAlerts = prefs.getBoolean(KEY_CF_SWITCH, true),
        showMacAlerts = prefs.getBoolean(KEY_MAC_ALERTS, true),
        quietMode = prefs.getBoolean(KEY_QUIET, false),
        mutedPackages = prefs.getStringSet(KEY_MUTED_PKGS, emptySet())?.toSet() ?: emptySet()
    )

    fun update(transform: (NotificationSettingsState) -> NotificationSettingsState) {
        val next = transform(_state.value)
        _state.value = next
        prefs.edit()
            .putBoolean(KEY_CONN_ACTIONS, next.showConnectionActions)
            .putBoolean(KEY_TRANSFER_PROGRESS, next.showTransferProgress)
            .putBoolean(KEY_TRANSFER_DONE, next.showTransferCompleted)
            .putBoolean(KEY_CLIPBOARD, next.showClipboardAlerts)
            .putBoolean(KEY_AUDIO, next.showAudioBar)
            .putBoolean(KEY_CF_SWITCH, next.showCloudflareSwitchAlerts)
            .putBoolean(KEY_MAC_ALERTS, next.showMacAlerts)
            .putBoolean(KEY_QUIET, next.quietMode)
            .putStringSet(KEY_MUTED_PKGS, next.mutedPackages)
            .apply()
    }

    fun toggleMutedPackage(packageName: String) {
        update { cur ->
            val next = if (packageName in cur.mutedPackages) {
                cur.mutedPackages - packageName
            } else {
                cur.mutedPackages + packageName
            }
            cur.copy(mutedPackages = next)
        }
    }

    fun isPackageMuted(packageName: String): Boolean = packageName in _state.value.mutedPackages

    companion object {
        private const val PREFS_NAME = "galaxdeck_notifications"
        private const val KEY_CONN_ACTIONS = "show_conn_actions"
        private const val KEY_TRANSFER_PROGRESS = "show_transfer_progress"
        private const val KEY_TRANSFER_DONE = "show_transfer_done"
        private const val KEY_CLIPBOARD = "show_clipboard_alerts"
        private const val KEY_AUDIO = "show_audio_bar"
        private const val KEY_CF_SWITCH = "show_cf_switch_alerts"
        private const val KEY_MAC_ALERTS = "show_mac_alerts"
        private const val KEY_QUIET = "quiet_mode"
        private const val KEY_MUTED_PKGS = "muted_packages"
    }
}
