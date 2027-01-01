package com.aymen.dexbridge.shared.domain

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Discovering : ConnectionState
    data class Connecting(
        val host: String,
        val port: Int,
        val isRemote: Boolean = false,
        val attempt: Int = 1
    ) : ConnectionState
    data class Connected(
        val host: String,
        val port: Int,
        val isRemote: Boolean = false,
        val macName: String? = null,
        val latencyMs: Long? = null
    ) : ConnectionState
    data class Error(
        val message: String,
        val isAuthError: Boolean = false,
        val nextRetryInSec: Int? = null
    ) : ConnectionState
}

data class DiscoveredMacHost(
    val name: String,
    val host: String,
    val port: Int
)
