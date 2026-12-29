package com.eastmanlabs.hamcompanion.atak

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/** Whether Ham Companion publishes heard APRS stations and nearby repeaters to ATAK. */
class AtakPrefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("atak", Context.MODE_PRIVATE)
    var on: Boolean
        get() = p.getBoolean("on", false)
        set(v) = p.edit { putBoolean("on", v) }
}

object AtakShare {
    fun sync(context: Context) {
        val i = Intent(context, AtakService::class.java)
        if (AtakPrefs(context).on) ContextCompat.startForegroundService(context, i)
        else context.stopService(i)
    }
}
