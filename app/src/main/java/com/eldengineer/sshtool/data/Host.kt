package com.eldengineer.sshtool.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AuthType { PASSWORD, KEY, KEY_AND_PASSWORD }

/** A saved server. Secrets live only inside the encrypted [HostStore] file. */
data class Host(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val hostname: String = "",
    val port: Int = 22,
    val username: String = "",
    val authType: AuthType = AuthType.PASSWORD,
    /** Empty = ask on every connect. */
    val password: String = "",
    /** OpenSSH / PEM / PuTTY private key text. */
    val privateKey: String = "",
    val keyPassphrase: String = "",
    /** Start the shell through a small wrapper that reports its pid, so the file panel can follow `cd`. */
    val trackFolder: Boolean = true,
    /** Local port forwards (`ssh -L`) opened with the connection. */
    val forwards: List<PortForward> = emptyList(),
) {
    val label: String get() = name.ifBlank { "$username@$hostname" }
    val address: String get() = if (port == 22) "$username@$hostname" else "$username@$hostname:$port"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("hostname", hostname).put("port", port)
        .put("username", username).put("authType", authType.name).put("password", password)
        .put("privateKey", privateKey).put("keyPassphrase", keyPassphrase).put("trackFolder", trackFolder)
        .put("forwards", JSONArray().apply { forwards.forEach { put(it.spec) } })

    companion object {
        fun fromJson(o: JSONObject) = Host(
            id = o.getString("id"),
            name = o.optString("name"),
            hostname = o.optString("hostname"),
            port = o.optInt("port", 22),
            username = o.optString("username"),
            authType = runCatching { AuthType.valueOf(o.optString("authType")) }.getOrDefault(AuthType.PASSWORD),
            password = o.optString("password"),
            privateKey = o.optString("privateKey"),
            keyPassphrase = o.optString("keyPassphrase"),
            trackFolder = o.optBoolean("trackFolder", true),
            forwards = o.optJSONArray("forwards")?.let { a ->
                (0 until a.length()).mapNotNull { runCatching { PortForward.parse(a.getString(it)) }.getOrNull() }
            }.orEmpty(),
        )
    }
}
