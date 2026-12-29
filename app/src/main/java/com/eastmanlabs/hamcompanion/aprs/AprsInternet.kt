package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import com.eastmanlabs.hamcompanion.winlink.KeystoreBox
import com.eastmanlabs.hamcompanion.winlink.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** APRS-IS credentials are kept sealed in the Android Keystore. */
class AprsInternetPrefs(ctx: Context, private val box: SecretBox = KeystoreBox("aprs-is")) {
    private val prefs = ctx.applicationContext.getSharedPreferences("aprs_is", Context.MODE_PRIVATE)
    fun passcode(): String? = prefs.getString("passcode", null)?.let { runCatching { box.open(it) }.getOrNull() }
    fun save(raw: String): Boolean {
        val code = raw.trim()
        if (!validAprsPasscode(code)) return false
        prefs.edit().putString("passcode", box.seal(code)).apply()
        return true
    }
    fun clear() { prefs.edit().remove("passcode").apply() }
    val configured: Boolean get() = prefs.contains("passcode")
}

fun validAprsPasscode(code: String) = code.matches(Regex("[0-9]{1,5}")) && (code.toIntOrNull() ?: -1) in 0..32767

/** A single TNC2 packet from the authenticated station, with no RF routing path. */
fun internetPacket(call: String, info: String): String? {
    if (call.any { it.code < 32 || it.code > 126 }) return null
    val station = call.trim().uppercase()
    if (!station.matches(Regex("[A-Z0-9]{3,7}(-([1-9]|1[0-5]))?"))) return null
    if (info.isEmpty() || info.length > 400 || info.any { it.code !in 32..126 }) return null
    return "$station>APZHC0,TCPIP*:$info"
}

/** Sends exactly one packet after a verified login. APRS-IS does not confirm end-to-end delivery. */
class AprsInternetSender(private val host: String = "rotate.aprs2.net", private val port: Int = 14580) {
    suspend fun send(call: String, passcode: String, info: String): String? = withContext(Dispatchers.IO) {
        val packet = internetPacket(call, info) ?: return@withContext "Invalid APRS packet."
        if (!validAprsPasscode(passcode)) return@withContext "Enter a valid APRS-IS passcode."
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 15_000)
                socket.soTimeout = 15_000
                val out = socket.getOutputStream().bufferedWriter(Charsets.US_ASCII)
                val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                out.write("user ${call.trim().uppercase()} pass $passcode vers HamCompanion 0.9\r\n")
                out.flush()
                var verified = false
                for (i in 0 until 30) {
                    val line = input.readLine() ?: throw IOException("APRS-IS closed the connection.")
                    if (line.startsWith("# logresp", ignoreCase = true)) {
                        val parts = line.trim().split(Regex("\\s+"))
                        if (parts.size < 4 || !parts[2].equals(call.trim(), true) ||
                            !parts[3].trimEnd(',').equals("verified", true))
                            return@withContext "APRS-IS did not verify the callsign and passcode."
                        verified = true
                        break
                    }
                }
                if (!verified) return@withContext "APRS-IS did not confirm the login."
                out.write(packet + "\r\n")
                out.flush()
            }
            null
        } catch (e: IOException) {
            "APRS-IS connection failed: ${e.message ?: "network error"}"
        }
    }
}
