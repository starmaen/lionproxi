package com.starsyria.lionproxi

import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.ServiceCompat
import hev.htproxy.TProxyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetAddress

class LionVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.starsyria.lionproxi.START"
        const val ACTION_STOP = "com.starsyria.lionproxi.STOP"
        private const val NOTIF_ID = 1
        private const val TUN_V4 = "198.18.0.1"
        private const val TUN_V6 = "fc00::1"
        private const val MAP_DNS = "198.18.0.2"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var pfd: ParcelFileDescriptor? = null
    private var configFile: File? = null
    private var nativeStarted = false
    private var statsJob: Job? = null
    @Volatile private var cancelled = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            teardown()
            return START_NOT_STICKY
        }
        goForeground("جارٍ الاتصال…")
        val st = VpnState.state.value
        if (st == ConnState.CONNECTING || st == ConnState.CONNECTED) return START_NOT_STICKY
        cancelled = false
        VpnState.set(ConnState.CONNECTING)
        scope.launch {
            try {
                connect()
            } catch (e: Throwable) {
                fail(if (e is IllegalStateException) (e.message ?: "خطأ") else "${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return START_NOT_STICKY
    }

    private fun goForeground(text: String) {
        val n = Notif.build(this, Notif.CH_VPN, text, LionVpnService::class.java, ACTION_STOP)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun connect() {
        val profile = Store.activeProfile() ?: throw IllegalStateException("اختر ملف بروكسي أولاً")
        val s = Store.settings.value
        if (s.splitMode == SplitMode.ONLY && s.splitApps.isEmpty()) {
            throw IllegalStateException("وضع «التطبيقات المحددة فقط» مفعّل ولم تحدد أي تطبيق")
        }

        // 1) Verify the paid proxy really works before building the tunnel (avoids "connected but no internet").
        val test = ProxyTester.test(profile)
        if (!test.ok) throw IllegalStateException("تعذر استخدام البروكسي: ${test.message}")
        if (cancelled) return

        val ip = InetAddress.getByName(profile.host).hostAddress ?: profile.host

        // 2) Build the TUN interface.
        val b = Builder()
            .setSession("Lion Proxi")
            .setMtu(s.mtu)
            .addAddress(TUN_V4, 32)
            .addRoute("0.0.0.0", 0)
        if (s.ipv6) {
            b.addAddress(TUN_V6, 128)
            b.addRoute("::", 0)
        }
        if (s.dnsMode == DnsMode.PROXY) {
            b.addDnsServer(MAP_DNS)
        } else {
            s.customDns.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                try { b.addDnsServer(it) } catch (_: Exception) {}
            }
        }

        // Our own app is always excluded, so its sockets (proxy connection, hotspot relay) never loop into the tunnel.
        when (s.splitMode) {
            SplitMode.ALL -> b.addDisallowedApplication(packageName)
            SplitMode.EXCEPT -> {
                b.addDisallowedApplication(packageName)
                s.splitApps.forEach { try { b.addDisallowedApplication(it) } catch (_: Exception) {} }
            }
            SplitMode.ONLY -> {
                var added = 0
                s.splitApps.filter { it != packageName }.forEach {
                    try { b.addAllowedApplication(it); added++ } catch (_: Exception) {}
                }
                if (added == 0) throw IllegalStateException("لم يتم العثور على التطبيقات المحددة")
            }
        }

        if (cancelled) return
        val fd = b.establish() ?: throw IllegalStateException("لم يمنح النظام إذن VPN")
        synchronized(lock) { pfd = fd }

        // 3) Start the native tun2socks engine.
        File(filesDir, "tproxy.log").delete()
        val cfg = File(filesDir, "tproxy.yml")
        cfg.writeText(buildConfig(profile, ip, s))
        configFile = cfg
        if (!TProxyService.TProxyStartService(cfg.absolutePath, fd.fd)) {
            throw IllegalStateException("فشل تشغيل محرك النفق")
        }
        nativeStarted = true

        // Give the engine a moment, then make sure it is really running (otherwise show its own log).
        Thread.sleep(1200)
        if (!TProxyService.TProxyIsRunning()) {
            val tail = runCatching { File(filesDir, "tproxy.log").readText().takeLast(300) }.getOrDefault("")
            throw IllegalStateException("توقف محرك النفق فور التشغيل. $tail".trim())
        }

        VpnState.set(ConnState.CONNECTED)
        goForeground("متصل — ${profile.name}")
        startStats()
    }

    private fun buildConfig(p: ProxyProfile, ip: String, s: AppSettings): String {
        fun q(v: String) = "'" + v.replace("'", "''") + "'"
        val sb = StringBuilder()
        sb.append("tunnel:\n  mtu: ${s.mtu}\n  ipv4: $TUN_V4\n")
        if (s.ipv6) sb.append("  ipv6: '$TUN_V6'\n")
        sb.append("socks5:\n  port: ${p.port}\n  address: ${q(ip)}\n  udp: '${if (s.udpRelay) "udp" else "tcp"}'\n")
        if (p.username.isNotEmpty()) {
            sb.append("  username: ${q(p.username)}\n  password: ${q(p.password)}\n")
        }
        if (s.dnsMode == DnsMode.PROXY) {
            sb.append("mapdns:\n  address: $MAP_DNS\n  port: 53\n  network: 100.64.0.0\n  netmask: 255.192.0.0\n  cache-size: 10000\n")
        }
        sb.append("misc:\n  log-level: warn\n  log-file: ${q(File(filesDir, "tproxy.log").absolutePath)}\n")
        return sb.toString()
    }

    private fun startStats() {
        statsJob?.cancel()
        statsJob = scope.launch {
            var lastRx = 0L
            var lastTx = 0L
            while (isActive) {
                delay(1000)
                val st = runCatching { TProxyService.TProxyGetStats() }.getOrNull() ?: continue
                if (st.size < 4) continue
                val tx = st[1]
                val rx = st[3]
                VpnState.txBytes.value = tx
                VpnState.rxBytes.value = rx
                VpnState.txSpeed.value = (tx - lastTx).coerceAtLeast(0)
                VpnState.rxSpeed.value = (rx - lastRx).coerceAtLeast(0)
                lastTx = tx
                lastRx = rx
            }
        }
    }

    private fun cleanup() {
        synchronized(lock) {
            statsJob?.cancel()
            if (nativeStarted) {
                runCatching { TProxyService.TProxyStopService() }
                nativeStarted = false
            }
            closeQuiet(pfd)
            pfd = null
            configFile?.delete()
            configFile = null
        }
    }

    private fun fail(msg: String) {
        cleanup()
        VpnState.set(ConnState.ERROR, msg)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardown() {
        cancelled = true
        scope.launch {
            cleanup()
            VpnState.set(ConnState.DISCONNECTED)
            ServiceCompat.stopForeground(this@LionVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onRevoke() {
        teardown()
    }

    override fun onDestroy() {
        cleanup()
        if (VpnState.state.value != ConnState.ERROR) VpnState.set(ConnState.DISCONNECTED)
        scope.cancel()
        super.onDestroy()
    }
}
