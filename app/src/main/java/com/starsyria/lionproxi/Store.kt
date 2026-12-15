package com.starsyria.lionproxi

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

/** Profiles (with passwords) are kept in EncryptedSharedPreferences (Android Keystore). */
object Store {
    private lateinit var prefs: SharedPreferences
    private lateinit var appCtx: Context

    val profiles = MutableStateFlow<List<ProxyProfile>>(emptyList())
    val activeId = MutableStateFlow<String?>(null)
    val settings = MutableStateFlow(AppSettings())
    val trash = MutableStateFlow<List<ProxyProfile>>(emptyList())
    private const val TRASH_MAX = 60

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        prefs = try {
            val key = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                app, "lion_secure", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            app.getSharedPreferences("lion_plain", Context.MODE_PRIVATE)
        }
        load()
    }

    fun activeProfile(): ProxyProfile? = profiles.value.firstOrNull { it.id == activeId.value }

    private fun load() {
        val list = try {
            val arr = JSONArray(prefs.getString("profiles", "[]"))
            (0 until arr.length()).map { ProxyProfile.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
        profiles.value = list
        trash.value = try {
            val arr = JSONArray(prefs.getString("trash", "[]"))
            (0 until arr.length()).map { ProxyProfile.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
        activeId.value = prefs.getString("active", null)?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
        val d = AppSettings()
        settings.value = AppSettings(
            splitMode = runCatching { SplitMode.valueOf(prefs.getString("splitMode", "ALL")!!) }.getOrDefault(d.splitMode),
            splitApps = prefs.getStringSet("splitApps", emptySet())?.toSet() ?: emptySet(),
            dnsMode = runCatching { DnsMode.valueOf(prefs.getString("dnsMode", "PROXY")!!) }.getOrDefault(d.dnsMode),
            customDns = prefs.getString("customDns", d.customDns) ?: d.customDns,
            mtu = prefs.getInt("mtu", d.mtu),
            ipv6 = prefs.getBoolean("ipv6", d.ipv6),
            udpRelay = prefs.getBoolean("udpRelay", d.udpRelay),
            relayPort = prefs.getInt("relayPort", d.relayPort),
            killSwitch = prefs.getBoolean("killSwitch", d.killSwitch),
            autoReconnect = prefs.getBoolean("autoReconnect", d.autoReconnect),
            failover = prefs.getBoolean("failover", d.failover),
            appLock = prefs.getBoolean("appLock", d.appLock),
            secureScreen = prefs.getBoolean("secureScreen", d.secureScreen),
            advanced = prefs.getBoolean("advanced", d.advanced),
            advTransparent = prefs.getBoolean("advTransparent", d.advTransparent),
            advGuard = prefs.getBoolean("advGuard", d.advGuard),
            advIpv6Off = prefs.getBoolean("advIpv6Off", d.advIpv6Off),
            lang = runCatching { Lang.valueOf(prefs.getString("lang", "AR")!!) }.getOrDefault(d.lang),
            autoBest = prefs.getBoolean("autoBest", d.autoBest),
            autoOnBoot = prefs.getBoolean("autoOnBoot", d.autoOnBoot),
            autoOnOpen = prefs.getBoolean("autoOnOpen", d.autoOnOpen),
            capMb = prefs.getInt("capMb", d.capMb),
            capDisconnect = prefs.getBoolean("capDisconnect", d.capDisconnect),
            autoExclude = prefs.getBoolean("autoExclude", d.autoExclude),
            failLimit = prefs.getInt("failLimit", d.failLimit),
            autoDeleteFailed = prefs.getBoolean("autoDeleteFailed", d.autoDeleteFailed),
            autoDeleteExpired = prefs.getBoolean("autoDeleteExpired", d.autoDeleteExpired),
        )
    }

    fun saveProfile(p: ProxyProfile) {
        val cur = profiles.value
        val next = if (cur.any { it.id == p.id }) cur.map { if (it.id == p.id) p else it } else cur + p
        persistProfiles(next)
        if (activeId.value == null) setActive(p.id)
    }

    fun deleteProfile(id: String) = moveToTrash(setOf(id))

    /** Removes profiles from the list; they stay restorable in the trash. */
    @Synchronized
    fun moveToTrash(ids: Set<String>): Int {
        val gone = profiles.value.filter { it.id in ids }
        if (gone.isEmpty()) return 0
        persistProfiles(profiles.value.filterNot { it.id in ids })
        trash.value = (gone + trash.value).distinctBy { it.id }.take(TRASH_MAX)
        persistTrash()
        if (activeId.value in ids) setActive(profiles.value.firstOrNull { it.isValid() }?.id ?: profiles.value.firstOrNull()?.id)
        return gone.size
    }

    @Synchronized
    fun restoreFromTrash(ids: Set<String>): Int {
        val back = trash.value.filter { it.id in ids }.map { it.copy(fails = 0, disabled = false) }
        if (back.isEmpty()) return 0
        trash.value = trash.value.filterNot { it.id in ids }
        persistTrash()
        persistProfiles(profiles.value + back.filter { b -> profiles.value.none { it.id == b.id } })
        if (activeId.value == null) setActive(profiles.value.firstOrNull()?.id)
        return back.size
    }

    @Synchronized
    fun emptyTrash() {
        trash.value = emptyList()
        persistTrash()
    }

    private fun persistTrash() {
        val arr = JSONArray()
        trash.value.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("trash", arr.toString()).apply()
    }

    /** Re-enable an excluded profile (and clear its failure counter). */
    @Synchronized
    fun reenable(ids: Set<String>) {
        persistProfiles(profiles.value.map { if (it.id in ids) it.copy(disabled = false, fails = 0) else it })
    }

    /** Moves expired profiles to the trash when "auto delete expired" is on. Returns how many were removed. */
    @Synchronized
    fun cleanupExpired(): Int {
        if (!settings.value.autoDeleteExpired) return 0
        val ids = profiles.value.filter { it.isExpired() }.map { it.id }.toSet()
        if (ids.isEmpty()) return 0
        val names = profiles.value.filter { it.id in ids }.joinToString { it.name }
        val n = moveToTrash(ids)
        AppLog.add("حُذف المنتهي: $names")
        return n
    }

    /**
     * Records the outcome of a test. Failures only count while the phone itself has internet, so being
     * offline never deletes anything. After [AppSettings.failLimit] consecutive failures the proxy is excluded
     * and (optionally) moved to the trash.
     */
    @Synchronized
    fun recordTest(id: String, r: ProxyTester.Result) {
        val cur = profiles.value.firstOrNull { it.id == id } ?: return
        if (r.ok) {
            val upd = cur.copy(fails = 0, disabled = false, type = r.detected ?: cur.type)
            if (upd != cur) persistProfiles(profiles.value.map { if (it.id == id) upd else it })
            return
        }
        if (!hasRealInternet(appCtx)) return
        val st = settings.value
        val f = cur.fails + 1
        var upd = cur.copy(fails = f)
        if (st.autoExclude && f >= st.failLimit.coerceAtLeast(1)) {
            upd = upd.copy(disabled = true)
            persistProfiles(profiles.value.map { if (it.id == id) upd else it })
            AppLog.add("استُبعد تلقائياً: ${cur.name} (إخفاقات $f)")
            if (st.autoDeleteFailed) {
                moveToTrash(setOf(id))
                AppLog.add("حُذف تلقائياً: ${cur.name}")
            }
        } else {
            persistProfiles(profiles.value.map { if (it.id == id) upd else it })
        }
    }

    fun setActive(id: String?) {
        activeId.value = id
        prefs.edit().putString("active", id).apply()
    }

    private fun persistProfiles(list: List<ProxyProfile>) {
        profiles.value = list
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("profiles", arr.toString()).apply()
    }

    fun update(change: (AppSettings) -> AppSettings) {
        val s = change(settings.value)
        settings.value = s
        prefs.edit()
            .putString("splitMode", s.splitMode.name)
            .putStringSet("splitApps", s.splitApps)
            .putString("dnsMode", s.dnsMode.name)
            .putString("customDns", s.customDns)
            .putInt("mtu", s.mtu)
            .putBoolean("ipv6", s.ipv6)
            .putBoolean("udpRelay", s.udpRelay)
            .putInt("relayPort", s.relayPort)
            .putBoolean("killSwitch", s.killSwitch)
            .putBoolean("autoReconnect", s.autoReconnect)
            .putBoolean("failover", s.failover)
            .putBoolean("appLock", s.appLock)
            .putBoolean("secureScreen", s.secureScreen)
            .putBoolean("advanced", s.advanced)
            .putBoolean("advTransparent", s.advTransparent)
            .putBoolean("advGuard", s.advGuard)
            .putBoolean("advIpv6Off", s.advIpv6Off)
            .putString("lang", s.lang.name)
            .putBoolean("autoBest", s.autoBest)
            .putBoolean("autoOnBoot", s.autoOnBoot)
            .putBoolean("autoOnOpen", s.autoOnOpen)
            .putInt("capMb", s.capMb)
            .putBoolean("capDisconnect", s.capDisconnect)
            .putBoolean("autoExclude", s.autoExclude)
            .putInt("failLimit", s.failLimit)
            .putBoolean("autoDeleteFailed", s.autoDeleteFailed)
            .putBoolean("autoDeleteExpired", s.autoDeleteExpired)
            .apply()
    }
}
