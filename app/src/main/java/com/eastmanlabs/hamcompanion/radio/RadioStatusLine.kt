package com.eastmanlabs.hamcompanion.radio

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

/** "Radio · 82% · Bluetooth Strong" while connected; nothing otherwise. */
@Composable
fun RadioStatusLine() {
    val h by Radio.health.collectAsStateWithLifecycle()
    val health = h ?: return
    Row {
        Text("Radio", color = HamColors.Secondary, fontSize = 12.sp)
        health.batteryPercent?.let {
            Text(" · $it%", fontSize = 12.sp, color = if (it <= 20) HamColors.Amber else HamColors.Text)
        }
        health.rssi?.let {
            val label = signalLabel(it)
            Text(" · Bluetooth $label", fontSize = 12.sp, color = if (label == "Weak") HamColors.Amber else HamColors.Text)
        }
    }
}
