package com.eldengineer.sshtool.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Saved hosts and known host keys, kept in one JSON document encrypted with AES-256-GCM.
 * The AES key lives in the Android Keystore (hardware-backed on the M53) and never leaves it,
 * so the file is useless if copied off the phone.
 */
class HostStore(context: Context) {

    private val file = File(context.filesDir, "hosts.enc")
    private val lock = Any()

    private val _hosts = MutableStateFlow<List<Host>>(emptyList())
    val hosts: StateFlow<List<Host>> = _hosts.asStateFlow()

    /** "hostname:port" -> "keyType base64(publicKey)" */
    private var knownHosts: MutableMap<String, String> = mutableMapOf()

    init {
        load()
    }

    fun get(id: String): Host? = _hosts.value.firstOrNull { it.id == id }

    fun save(host: Host) = synchronized(lock) {
        val list = _hosts.value.toMutableList()
        val i = list.indexOfFirst { it.id == host.id }
        if (i >= 0) list[i] = host else list.add(host)
        _hosts.value = list
        persist()
    }

    fun delete(id: String) = synchronized(lock) {
        _hosts.value = _hosts.value.filterNot { it.id == id }
        persist()
    }

    fun knownHostKey(hostname: String, port: Int): String? = synchronized(lock) { knownHosts["$hostname:$port"] }

    fun rememberHostKey(hostname: String, port: Int, key: String) = synchronized(lock) {
        knownHosts["$hostname:$port"] = key
        persist()
    }

    fun forgetHostKey(hostname: String, port: Int) = synchronized(lock) {
        knownHosts.remove("$hostname:$port")
        persist()
    }

    private fun load() = synchronized(lock) {
        if (!file.exists()) return
        val json = runCatching { JSONObject(String(decrypt(file.readBytes()), Charsets.UTF_8)) }.getOrElse {
            // Unreadable (e.g. keystore key lost after a factory reset restore): keep a copy, start empty.
            file.copyTo(File(file.parentFile, "hosts.enc.unreadable"), overwrite = true)
            return
        }
        val arr = json.optJSONArray("hosts") ?: JSONArray()
        _hosts.value = (0 until arr.length()).map { Host.fromJson(arr.getJSONObject(it)) }
        val kh = json.optJSONObject("knownHosts") ?: JSONObject()
        knownHosts = kh.keys().asSequence().associateWith { kh.getString(it) }.toMutableMap()
    }

    private fun persist() {
        val json = JSONObject()
            .put("version", 1)
            .put("hosts", JSONArray().apply { _hosts.value.forEach { put(it.toJson()) } })
            .put("knownHosts", JSONObject(knownHosts as Map<*, *>))
        val tmp = File(file.parentFile, "hosts.enc.tmp")
        tmp.writeBytes(encrypt(json.toString().toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) {
            file.delete(); tmp.renameTo(file)
        }
    }

    // --- crypto -------------------------------------------------------------------------------

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        return byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        val ivLen = data[0].toInt()
        val iv = data.copyOfRange(1, 1 + ivLen)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return c.doFinal(data, 1 + ivLen, data.size - 1 - ivLen)
    }

    private companion object {
        const val KEY_ALIAS = "sshtool_hosts_v1"
    }
}
