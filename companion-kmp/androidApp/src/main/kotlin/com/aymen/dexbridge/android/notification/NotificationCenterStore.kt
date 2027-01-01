package com.aymen.dexbridge.android.notification

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
enum class AppNotificationCategory {
    CONNECTION,
    TRANSFER,
    CLIPBOARD,
    AUDIO,
    MIRROR,
    SYSTEM
}

@Serializable
enum class AppNotificationSeverity {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

@Serializable
data class AppNotificationItem(
    val id: String = UUID.randomUUID().toString(),
    val category: AppNotificationCategory,
    val severity: AppNotificationSeverity = AppNotificationSeverity.INFO,
    val title: String,
    val body: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isRead: Boolean = false,
    val otpCode: String? = null,
    val actionUrl: String? = null,
    val fileUri: String? = null,
    val clipText: String? = null,
    val packageName: String? = null
)

class NotificationCenterStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<AppNotificationItem>> = _items.asStateFlow()

    private val _unreadCount = MutableStateFlow(_items.value.count { !it.isRead })
    val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    @Synchronized
    fun post(item: AppNotificationItem) {
        val next = (listOf(item) + _items.value.filterNot { it.id == item.id }).take(MAX_ITEMS)
        publish(next)
    }

    @Synchronized
    fun markAllRead() {
        val next = _items.value.map { if (it.isRead) it else it.copy(isRead = true) }
        publish(next)
    }

    @Synchronized
    fun dismiss(id: String) {
        publish(_items.value.filterNot { it.id == id })
    }

    @Synchronized
    fun clear(category: AppNotificationCategory? = null) {
        val next = if (category == null) emptyList() else _items.value.filterNot { it.category == category }
        publish(next)
    }

    private fun publish(list: List<AppNotificationItem>) {
        _items.value = list
        _unreadCount.value = list.count { !it.isRead }
        runCatching {
            prefs.edit().putString(KEY_ITEMS, json.encodeToString(list)).apply()
        }
    }

    private fun load(): List<AppNotificationItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<AppNotificationItem>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "galaxdeck_notification_center"
        private const val KEY_ITEMS = "items_v1"
        private const val MAX_ITEMS = 80
    }
}
