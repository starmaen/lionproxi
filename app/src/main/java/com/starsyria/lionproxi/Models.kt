package com.starsyria.lionproxi

import org.json.JSONObject
import java.util.UUID

data class ProxyProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val expiry: Long = 0L, // end of the subscription (epoch millis), 0 = unknown
    val type: ProxyType = ProxyType.SOCKS5,
    val fails: Int = 0, // consecutive failed tests (only counted while the phone has internet)
    val disabled: Boolean = false, // excluded automatically after too many failures
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("host", host).put("port", port)
        .put("username", username).put("password", password).put("expiry", expiry).put("type", type.name).put("fails", fails).put("disabled", disabled)

    companion object {
        fun fromJson(o: JSONObject) = ProxyProfile(
            id = o.getString("id"),
            name = o.getString("name"),
            host = o.getString("host"),
            port = o.getInt("port"),
            username = o.optString("username", ""),
            password = o.optString("password", ""),
            expiry = o.optLong("expiry", 0L),
            type = runCatching { ProxyType.valueOf(o.optString("type", "SOCKS5")) }.getOrDefault(ProxyType.SOCKS5),
            fails = o.optInt("fails", 0),
            disabled = o.optBoolean("disabled", false),
        )
    }
}

enum class ProxyType(val label: String) { SOCKS5("SOCKS5"), SOCKS4("SOCKS4"), HTTP("HTTP"), AUTO("تلقائي") }

enum class SplitMode { ALL, ONLY, EXCEPT }
enum class DnsMode { PROXY, CUSTOM }
enum class Lang { AR, EN }

data class AppSettings(
    val splitMode: SplitMode = SplitMode.ALL,
    val splitApps: Set<String> = emptySet(),
    val dnsMode: DnsMode = DnsMode.PROXY,
    val customDns: String = "1.1.1.1",
    val mtu: Int = 1500,
    val ipv6: Boolean = false,
    val udpRelay: Boolean = true,
    val relayPort: Int = 8080,
    val killSwitch: Boolean = true,
    val autoReconnect: Boolean = true,
    val failover: Boolean = true,
    val appLock: Boolean = false,
    val secureScreen: Boolean = true,
    val advanced: Boolean = false,
    val advTransparent: Boolean = false,
    val advGuard: Boolean = true,
    val advIpv6Off: Boolean = false,
    val lang: Lang = Lang.AR,
    val autoBest: Boolean = false,
    val autoOnBoot: Boolean = false,
    val autoOnOpen: Boolean = false,
    val capMb: Int = 0,
    val capDisconnect: Boolean = false,
    val autoExclude: Boolean = true,
    val failLimit: Int = 3,
    val autoDeleteFailed: Boolean = true,
    val autoDeleteExpired: Boolean = true,
)

/** Days left until [expiry]: null = unknown, negative = expired. */
fun daysLeft(expiry: Long): Long? =
    if (expiry <= 0) null else Math.floorDiv(expiry - System.currentTimeMillis(), 86_400_000L)

fun expiryText(expiry: Long): String? = daysLeft(expiry)?.let {
    when {
        it < 0 -> "الاشتراك منتهي"
        it == 0L -> "ينتهي اليوم"
        else -> "متبقي $it يوم"
    }
}

fun parseExpiry(text: String): Long? = try {
    java.time.LocalDate.parse(text.trim()).plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
} catch (e: Exception) {
    null
}

fun formatExpiry(expiry: Long): String =
    if (expiry <= 0) "" else java.time.Instant.ofEpochMilli(expiry - 1).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()

/** A profile that can be used for connecting: not excluded and not expired. */
fun ProxyProfile.isValid(now: Long = System.currentTimeMillis()): Boolean =
    !disabled && (expiry == 0L || expiry > now)

fun ProxyProfile.isExpired(now: Long = System.currentTimeMillis()): Boolean = expiry > 0L && expiry <= now
