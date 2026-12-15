package com.starsyria.lionproxi

import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Full-tunnel VPN over SOCKS5 (hev-socks5-tunnel).
 *  - Kill switch: when the proxy drops, the TUN stays up and swallows traffic instead of leaking.
 *  - Auto-reconnect on network change / health-check failure, with failover to other profiles.
 */
class LionVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.starsyria.lionproxi.START"
        const val ACTION_STOP = "com.starsyria.lionproxi.STOP"
        const val ACTION_BEST = "com.starsyria.lionproxi.BEST"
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
    private var watchJob: Job? = null
    private var recoverJob: Job? = null
    private val recovering = AtomicBoolean(false)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var netCb: ConnectivityManager.NetworkCallback? = null

    @Volatile private var userStopped = false
    @Volatile private var lastNetwork: Network? = null
    @Volatile private var netLost = false
    @Volatile private var forceBest = false
    private var bridge: ProxyRelay? = null
    private val bridgeProfile = AtomicReference<ProxyProfile?>(null)

    // ------------------------------------------------------------------ lifecycle

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            teardown()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_BEST) {
            if (VpnState.state.value == ConnState.CONNECTED) {
                forceBest = true
                AppLog.add("طلب التبديل لأسرع بروكسي")
                triggerRecovery("التبديل لأسرع بروكسي")
            }
            return START_NOT_STICKY
        }
        goForeground("جارٍ الاتصال…")
        val st = VpnState.state.value
        if (st == ConnState.CONNECTING || st == ConnState.CONNECTED || st == ConnState.RECONNECTING) {
            return START_NOT_STICKY
        }
        userStopped = false
        VpnState.set(ConnState.CONNECTING)
        AppLog.add("بدء الاتصال")
        scope.launch {
            try {
                initialConnect()
            } catch (e: Throwable) {
                fail(describe(e))
            }
        }
        return START_NOT_STICKY
    }

    private fun describe(e: Throwable): String =
        if (e is IllegalStateException) (e.message ?: "خطأ") else "${e.javaClass.simpleName}: ${e.message}"

    private fun goForeground(text: String) {
        val n = Notif.build(this, Notif.CH_VPN, text, LionVpnService::class.java, ACTION_STOP)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    // ------------------------------------------------------------------ connect

    private fun initialConnect() {
        val s = Store.settings.value
        if (s.splitMode == SplitMode.ONLY && s.splitApps.isEmpty()) {
            throw IllegalStateException("وضع «التطبيقات المحددة فقط» مفعّل ولم تحدد أي تطبيق")
        }
        val p = pickWorkingProfile()
        if (userStopped) return
        ensureTun(s, force = true)
        startEngine(p, s)
        onConnected(p)
    }

    private fun candidates(): List<ProxyProfile> {
        val all = Store.profiles.value.filter { it.isValid() }
        val active = Store.activeProfile()?.takeIf { it.isValid() }
        val failover = Store.settings.value.failover
        return when {
            active == null -> if (failover) all else emptyList()
            failover -> listOf(active) + all.filter { it.id != active.id }
            else -> listOf(active)
        }
    }

    private fun autoCandidates(): List<ProxyProfile> = Store.profiles.value.filter { it.isValid() }

    /** Picks the proxy: fastest of all (auto mode) or first working one (active, then fail-over list). */
    private fun pickWorkingProfile(): ProxyProfile {
        Store.cleanupExpired()
        val auto = Store.settings.value.autoBest || forceBest
        val list = if (auto) autoCandidates() else candidates()
        if (list.isEmpty()) {
            throw IllegalStateException(
                if (Store.profiles.value.isEmpty()) "اختر ملف بروكسي أولاً" else "لا يوجد بروكسي صالح (المستبعد والمنتهي لا يُستخدمان)",
            )
        }

        if (auto && list.size > 1) {
            val pool = Executors.newFixedThreadPool(minOf(list.size, 6))
            try {
                val futures = list.map { p -> p to pool.submit<ProxyTester.Result> { ProxyTester.test(p) } }
                var best: Pair<ProxyProfile, Long>? = null
                var firstErr: String? = null
                for ((p, f) in futures) {
                    val r = try {
                        f.get(25, TimeUnit.SECONDS)
                    } catch (e: Exception) {
                        ProxyTester.Result(false, e.message ?: "timeout")
                    }
                    AppLog.add("فحص ${p.name}: ${r.message}")
                    VpnState.latency.update { it + (p.id to (if (r.ok) r.ms else -1L)) }
                    Store.recordTest(p.id, r)
                    val b = best
                    if (r.ok && (b == null || r.ms < b.second)) best = (if (r.detected != null) p.copy(type = r.detected) else p) to r.ms
                    else if (!r.ok && firstErr == null) firstErr = "${p.name}: ${r.message}"
                }
                val b = best
                if (b != null) {
                    AppLog.add("الأسرع: ${b.first.name} (${b.second}ms)")
                    forceBest = false
                    return b.first
                }
                throw IllegalStateException("تعذر استخدام البروكسي — $firstErr")
            } finally {
                pool.shutdownNow()
            }
        }

        var firstErr: String? = null
        for (p in list) {
            if (userStopped) throw IllegalStateException("تم الإيقاف")
            val r = ProxyTester.test(p)
            AppLog.add("فحص ${p.name}: ${r.message}")
            VpnState.latency.update { it + (p.id to (if (r.ok) r.ms else -1L)) }
            Store.recordTest(p.id, r)
            if (r.ok) {
                forceBest = false
                return if (r.detected != null) p.copy(type = r.detected) else p
            }
            if (firstErr == null) firstErr = "${p.name}: ${r.message}"
        }
        throw IllegalStateException("تعذر استخدام البروكسي — $firstErr")
    }

    private fun ensureTun(s: AppSettings, force: Boolean) {
        synchronized(lock) { if (!force && pfd != null) return }
        val b = Builder()
            .setSession("Lion Proxi")
            .setMtu(s.mtu)
            .addAddress(TUN_V4, 32)
            .addRoute("0.0.0.0", 0)
            // IPv6 is always routed into the tunnel; when IPv6 is off the engine drops it, so nothing leaks outside.
            .addAddress(TUN_V6, 128)
            .addRoute("::", 0)
        if (s.dnsMode == DnsMode.PROXY) {
            b.addDnsServer(MAP_DNS)
        } else {
            s.customDns.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                try { b.addDnsServer(it) } catch (_: Exception) {}
            }
        }
        // Our own app is always excluded so its sockets (proxy link, hotspot relay, tests) never loop into the tunnel.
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
        lastNetwork?.let { try { b.setUnderlyingNetworks(arrayOf(it)) } catch (_: Exception) {} }
        val fd = b.establish() ?: throw IllegalStateException("لم يمنح النظام إذن VPN")
        val old: ParcelFileDescriptor?
        synchronized(lock) { old = pfd; pfd = fd }
        closeQuiet(old)
    }

    private fun closeTun() {
        val old: ParcelFileDescriptor?
        synchronized(lock) { old = pfd; pfd = null }
        closeQuiet(old)
    }

    private data class Ep(val host: String, val port: Int, val user: String, val pass: String, val udp: Boolean)

    /** HTTP/SOCKS4 upstreams are reached through a local SOCKS5 bridge because the tunnel engine only speaks SOCKS5. */
    private fun ensureBridge(p: ProxyProfile): Int {
        bridgeProfile.set(p)
        val b = bridge ?: ProxyRelay(0, true) { bridgeProfile.get() }.also {
            it.start()
            bridge = it
        }
        return b.localPort
    }

    private fun startEngine(p: ProxyProfile, s: AppSettings) {
        val fd = synchronized(lock) { pfd } ?: throw IllegalStateException("لا يوجد نفق نشط")
        val ep = if (p.type == ProxyType.SOCKS5) {
            Ep(InetAddress.getByName(p.host).hostAddress ?: p.host, p.port, p.username, p.password, s.udpRelay)
        } else {
            Ep("127.0.0.1", ensureBridge(p), "", "", false)
        }
        File(filesDir, "tproxy.log").delete()
        val cfg = File(filesDir, "tproxy.yml")
        cfg.writeText(buildConfig(ep, s))
        configFile = cfg
        if (!TProxyService.TProxyStartService(cfg.absolutePath, fd.fd)) {
            throw IllegalStateException("فشل تشغيل محرك النفق")
        }
        nativeStarted = true
        Thread.sleep(1200)
        if (!TProxyService.TProxyIsRunning()) {
            val tail = runCatching { File(filesDir, "tproxy.log").readText().takeLast(300) }.getOrDefault("")
            stopEngine()
            throw IllegalStateException("توقف محرك النفق فور التشغيل. $tail".trim())
        }
    }

    private fun stopEngine() {
        synchronized(lock) {
            if (nativeStarted) {
                runCatching { TProxyService.TProxyStopService() }
                nativeStarted = false
            }
        }
    }

    private fun onConnected(p: ProxyProfile) {
        VpnState.currentProfile.value = p.name
        VpnState.set(ConnState.CONNECTED)
        goForeground("متصل — ${p.name}")
        AppLog.add("متصل عبر ${p.name}")
        val st = Store.settings.value
        if (st.advanced) scope.launch { runCatching { Advanced.onVpnConnected(st) } }
        startStats()
        startWatchdog(p)
        registerNetwork()
    }

    private fun buildConfig(ep: Ep, s: AppSettings): String {
        fun q(v: String) = "'" + v.replace("'", "''") + "'"
        val sb = StringBuilder()
        sb.append("tunnel:\n  mtu: ${s.mtu}\n  ipv4: $TUN_V4\n")
        if (s.ipv6) sb.append("  ipv6: '$TUN_V6'\n")
        sb.append("socks5:\n  port: ${ep.port}\n  address: ${q(ep.host)}\n  udp: '${if (ep.udp) "udp" else "tcp"}'\n")
        if (ep.user.isNotEmpty()) {
            sb.append("  username: ${q(ep.user)}\n  password: ${q(ep.pass)}\n")
        }
        if (s.dnsMode == DnsMode.PROXY) {
            sb.append("mapdns:\n  address: $MAP_DNS\n  port: 53\n  network: 100.64.0.0\n  netmask: 255.192.0.0\n  cache-size: 10000\n")
        }
        sb.append("misc:\n  log-level: warn\n  log-file: ${q(File(filesDir, "tproxy.log").absolutePath)}\n")
        return sb.toString()
    }

    // ------------------------------------------------------------------ stats + health

    private fun startStats() {
        statsJob?.cancel()
        val baseRx = VpnState.rxBytes.value
        val baseTx = VpnState.txBytes.value
        statsJob = scope.launch {
            var lastRx = 0L
            var lastTx = 0L
            var ticks = 0
            while (isActive) {
                delay(1000)
                val st = runCatching { TProxyService.TProxyGetStats() }.getOrNull() ?: continue
                if (st.size < 4) continue
                val tx = st[1]
                val rx = st[3]
                VpnState.txBytes.value = baseTx + tx
                VpnState.rxBytes.value = baseRx + rx
                VpnState.txSpeed.value = (tx - lastTx).coerceAtLeast(0)
                VpnState.rxSpeed.value = (rx - lastRx).coerceAtLeast(0)
                Usage.add((tx - lastTx).coerceAtLeast(0) + (rx - lastRx).coerceAtLeast(0))
                lastTx = tx
                lastRx = rx
                if (++ticks % 15 == 0 && checkCap()) break
            }
        }
    }

    /** Monthly data cap: alert once, optionally disconnect. Returns true if the connection was stopped. */
    private fun checkCap(): Boolean {
        val s = Store.settings.value
        val cap = s.capMb.toLong() * 1024 * 1024
        if (cap <= 0 || Usage.month.value < cap) return false
        if (!Usage.capNotified()) {
            Usage.markCapNotified()
            Notif.alert(this, "تم بلوغ سقف الاستهلاك الشهري", "استهلكت ${formatBytes(Usage.month.value)} هذا الشهر")
            AppLog.add("بلغ الاستهلاك الشهري السقف المحدد")
        }
        if (s.capDisconnect) {
            AppLog.add("قطع الاتصال بسبب بلوغ سقف الاستهلاك")
            teardown()
            return true
        }
        return false
    }

    private fun startWatchdog(p: ProxyProfile) {
        watchJob?.cancel()
        watchJob = scope.launch {
            var fails = 0
            while (isActive) {
                delay(20_000)
                if (VpnState.state.value != ConnState.CONNECTED) continue
                val engineOk = runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)
                val upstreamOk = engineOk && ProxyTester.quickCheck(p)
                if (engineOk && upstreamOk) {
                    fails = 0
                    continue
                }
                fails++
                AppLog.add("فحص الصحة فشل ($fails)")
                if (!engineOk || fails >= 2) {
                    fails = 0
                    triggerRecovery(if (!engineOk) "توقف المحرك" else "البروكسي لا يستجيب")
                }
            }
        }
    }

    // ------------------------------------------------------------------ recovery (kill switch / failover)

    private fun triggerRecovery(reason: String) {
        if (userStopped) return
        if (!recovering.compareAndSet(false, true)) return
        recoverJob = scope.launch {
            try {
                recover(reason)
            } catch (e: Throwable) {
                AppLog.add("خطأ أثناء الاسترجاع: ${describe(e)}")
            } finally {
                recovering.set(false)
            }
        }
    }

    private suspend fun recover(reason: String) {
        val s0 = Store.settings.value
        AppLog.add("انقطاع: $reason")
        statsJob?.cancel()
        watchJob?.cancel()
        stopEngine()
        // Kill switch ON: the TUN stays established with no engine behind it, so traffic is blocked, not leaked.
        if (!s0.killSwitch) closeTun()

        if (!s0.autoReconnect) {
            if (s0.killSwitch) {
                VpnState.set(ConnState.ERROR, "انقطع الاتصال والحركة محجوبة (قاطع الطوارئ). اضغط للاتصال من جديد، أو أوقف الخدمة من الإشعار.")
                goForeground("انقطع — الحركة محجوبة")
            } else {
                fail("انقطع الاتصال: $reason")
            }
            return
        }

        VpnState.set(ConnState.RECONNECTING, if (s0.killSwitch) "الحركة محجوبة حتى يعود الاتصال" else "جارٍ إعادة الاتصال…")
        goForeground("إعادة الاتصال…")
        var attempt = 0
        while (!userStopped) {
            attempt++
            try {
                val s = Store.settings.value
                val p = pickWorkingProfile()
                ensureTun(s, force = false)
                startEngine(p, s)
                AppLog.add("عاد الاتصال بعد $attempt محاولة")
                onConnected(p)
                return
            } catch (e: Exception) {
                AppLog.add("محاولة $attempt فشلت: ${describe(e)}")
                stopEngine()
            }
            withTimeoutOrNull(minOf(30_000L, 2_000L * attempt)) { wake.receive() }
        }
    }

    private fun registerNetwork() {
        if (netCb != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
                val prev = lastNetwork
                lastNetwork = network
                try { setUnderlyingNetworks(arrayOf(network)) } catch (_: Exception) {}
                when (VpnState.state.value) {
                    ConnState.CONNECTED -> if (netLost || (prev != null && prev != network)) {
                        netLost = false
                        AppLog.add("تغيّرت الشبكة — إعادة ربط النفق")
                        triggerRecovery("تغيّرت الشبكة")
                    }
                    ConnState.RECONNECTING -> {
                        netLost = false
                        wake.trySend(Unit)
                    }
                    else -> {}
                }
            }

            override fun onLost(network: Network) {
                if (network == lastNetwork) {
                    lastNetwork = null
                    netLost = true
                    AppLog.add("فُقدت الشبكة")
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (e: Exception) {
            AppLog.add("تعذر مراقبة الشبكة: ${e.message}")
        }
    }

    private fun unregisterNetwork() {
        val cb = netCb ?: return
        netCb = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    // ------------------------------------------------------------------ stop

    private fun cleanup() {
        Usage.save()
        if (Advanced.guardOn.value || Advanced.ipv6Off.value) {
            Thread { runCatching { Advanced.onVpnStopped() } }.start()
        }
        statsJob?.cancel()
        watchJob?.cancel()
        stopEngine()
        runCatching { bridge?.stop() }
        bridge = null
        closeTun()
        configFile?.delete()
        configFile = null
    }

    private fun fail(msg: String) {
        AppLog.add("فشل: $msg")
        unregisterNetwork()
        cleanup()
        VpnState.set(ConnState.ERROR, msg)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardown() {
        userStopped = true
        AppLog.add("إيقاف الاتصال")
        wake.trySend(Unit)
        scope.launch {
            unregisterNetwork()
            recoverJob?.cancel()
            cleanup()
            VpnState.currentProfile.value = null
            VpnState.set(ConnState.DISCONNECTED)
            ServiceCompat.stopForeground(this@LionVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onRevoke() {
        teardown()
    }

    override fun onDestroy() {
        userStopped = true
        unregisterNetwork()
        cleanup()
        if (VpnState.state.value != ConnState.ERROR) VpnState.set(ConnState.DISCONNECTED)
        scope.cancel()
        super.onDestroy()
    }
}
