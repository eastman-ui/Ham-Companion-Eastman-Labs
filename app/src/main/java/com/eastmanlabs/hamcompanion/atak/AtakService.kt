// Multicast sending and network choice adapted from APRS2TAK 539724204b3e (MIT, Copyright (c) 2026 BubsGarage,
// https://github.com/BubsGarage/APRS2TAK). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.atak

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.IBinder
import com.eastmanlabs.hamcompanion.aprs.AprsDb
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.aprs.lastLocation
import com.eastmanlabs.hamcompanion.station.StationDb
import com.eastmanlabs.hamcompanion.station.StationKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/**
 * Shares heard APRS stations and nearby repeaters with ATAK.
 * The local TAK server works with no network. UDP 4242 is the backup while a network is up.
 * Multicast reaches other ATAK devices on the same Wi-Fi or mesh. Nothing is transmitted on the radio.
 */
class AtakService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tak = LocalTak()
    private var lock: WifiManager.MulticastLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "ATAK share", NotificationManager.IMPORTANCE_MIN))
        startForeground(NOTIF, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        lock = getSystemService(WifiManager::class.java).createMulticastLock("ham-companion-atak").also {
            it.setReferenceCounted(false); it.acquire()
        }
        tak.start()
        scope.launch { tak.linked.collect { linked.value = it; refreshNote() } }
        scope.launch { tak.error.collect { serverError.value = it; refreshNote() } }
        scope.launch { publishLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!AtakPrefs(this).on) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        tak.stop()
        linked.value = false
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private suspend fun publishLoop() {
        val aprs = AprsDb.get(this).aprs()
        val stations = StationDb.get(this).stations()
        val prefs = ListenPrefs(this)
        val local = InetAddress.getByName("127.0.0.1")
        val group = InetAddress.getByName(ATAK_GROUP)
        DatagramSocket().use { udp ->
            while (scope.isActive) {
                val now = System.currentTimeMillis()
                val events = ArrayList<String>()
                aprs.inBox(-90.0, -180.0, 90.0, 180.0).mapNotNullTo(events) { heardCot(it, now) }
                lastLocation.value?.let { (lat, lon) ->
                    val d = prefs.radiusKm / 111.0
                    stations.inBox(lat - d, lon - d, lat + d, lon + d, setOf(StationKind.Repeater), lat, lon, 200)
                        .mapNotNullTo(events) { repeaterCot(it, now) }
                }
                val mesh = meshSocket()
                for (xml in events) {
                    tak.publish(xml)
                    val bytes = xml.toByteArray(Charsets.UTF_8)
                    runCatching { udp.send(DatagramPacket(bytes, bytes.size, local, ATAK_UDP_PORT)) }
                    mesh?.let { sock -> runCatching { sock.send(DatagramPacket(bytes, bytes.size, group, ATAK_PORT)) } }
                }
                mesh?.close()
                delay(20_000)
            }
        }
    }

    /** Wi-Fi or Ethernet only. Mobile data is not used for the mesh share. */
    private fun meshSocket(): MulticastSocket? {
        val name = meshInterface() ?: return null
        return runCatching {
            MulticastSocket().apply {
                timeToLive = 1
                @Suppress("DEPRECATION")
                loopbackMode = true // true means do not loop back; this phone already has the local server
                NetworkInterface.getByName(name)?.let { networkInterface = it }
            }
        }.getOrNull()
    }

    private fun meshInterface(): String? {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return null
        var wifi: String? = null
        var eth: String? = null
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            val link = cm.getLinkProperties(n) ?: continue
            val iface = link.interfaceName ?: continue
            if (wifi == null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = iface
            else if (eth == null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) eth = iface
        }
        return wifi ?: eth
    }

    private fun refreshNote() {
        getSystemService(NotificationManager::class.java).notify(NOTIF, notification())
    }

    private fun notification(): Notification {
        val text = when {
            serverError.value != null -> "Not sharing yet: ${serverError.value}"
            linked.value -> "ATAK linked"
            else -> "Waiting for ATAK on 127.0.0.1:18087"
        }
        return Notification.Builder(this, CH)
            .setContentTitle("Sharing with ATAK")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CH = "atak"
        private const val NOTIF = 4
        val linked = MutableStateFlow(false)
        val serverError = MutableStateFlow<String?>(null)
    }
}
