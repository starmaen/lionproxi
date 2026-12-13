package com.starsyria.lionproxi

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat

class RelayService : Service() {
    companion object {
        const val ACTION_START = "com.starsyria.lionproxi.RELAY_START"
        const val ACTION_STOP = "com.starsyria.lionproxi.RELAY_STOP"
        private const val NOTIF_ID = 2
    }

    private var relay: ProxyRelay? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRelay()
            return START_NOT_STICKY
        }
        val port = Store.settings.value.relayPort
        val n = Notif.build(this, Notif.CH_RELAY, "بث الشبكة يعمل على المنفذ $port", RelayService::class.java, ACTION_STOP)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
        if (relay == null) {
            try {
                relay = ProxyRelay(port) { Store.activeProfile() }.also { it.start() }
                VpnState.relayRunning.value = true
                VpnState.relayMessage.value = null
            } catch (e: Exception) {
                relay = null
                VpnState.relayRunning.value = false
                VpnState.relayMessage.value = "تعذر تشغيل البث على المنفذ $port: ${e.message}"
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun stopRelay() {
        relay?.stop()
        relay = null
        VpnState.relayRunning.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        relay?.stop()
        relay = null
        VpnState.relayRunning.value = false
        super.onDestroy()
    }
}
