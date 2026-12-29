package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Battery percent and Bluetooth signal (dBm); either may be unknown. */
data class RadioHealth(val batteryPercent: Int?, val rssi: Int?)

private suspend fun <T> quietly(block: suspend () -> T?): T? =
    try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

/**
 * Every [intervalMs] while connected (and right after connecting), reads battery and signal into [out].
 * Skips while channel programming owns the radio; null when disconnected.
 */
suspend fun pollRadioHealth(link: RadioLink, busy: StateFlow<String?>, out: MutableStateFlow<RadioHealth?>, intervalMs: Long = 30_000) {
    while (true) {
        if (link.connectionState.value != LinkState.Connected) out.value = null
        else if (busy.value == null) {
            val pct = quietly { decodeBatteryPercent(link.call(encodeReadBatteryPercent(), REPLY_READ_STATUS, 2_000)) }
            out.value = RadioHealth(pct, quietly { link.readRssi() })
        }
        withTimeoutOrNull(intervalMs) { link.connectionState.drop(1).first() }
    }
}
