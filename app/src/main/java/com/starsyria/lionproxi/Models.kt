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
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("host", host).put("port", port)
        .put("username", username).put("password", password)

    companion object {
        fun fromJson(o: JSONObject) = ProxyProfile(
            id = o.getString("id"),
            name = o.getString("name"),
            host = o.getString("host"),
            port = o.getInt("port"),
            username = o.optString("username", ""),
            password = o.optString("password", ""),
        )
    }
}

enum class SplitMode { ALL, ONLY, EXCEPT }
enum class DnsMode { PROXY, CUSTOM }

data class AppSettings(
    val splitMode: SplitMode = SplitMode.ALL,
    val splitApps: Set<String> = emptySet(),
    val dnsMode: DnsMode = DnsMode.PROXY,
    val customDns: String = "1.1.1.1",
    val mtu: Int = 1500,
    val ipv6: Boolean = false,
    val udpRelay: Boolean = true,
    val relayPort: Int = 8080,
)
