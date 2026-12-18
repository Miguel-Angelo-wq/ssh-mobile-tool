package com.eldengineer.sshtool.ssh

import com.eldengineer.sshtool.data.AuthType
import com.eldengineer.sshtool.data.Host
import com.eldengineer.sshtool.data.HostStore
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.method.AuthKeyboardInteractive
import net.schmizz.sshj.userauth.method.AuthMethod
import net.schmizz.sshj.userauth.method.AuthPassword
import net.schmizz.sshj.userauth.method.AuthPublickey
import net.schmizz.sshj.userauth.method.ChallengeResponseProvider
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64

class CancelledException : RuntimeException("Cancelled")

/** Opens and authenticates an [SSHClient] for a saved [Host]. Blocking: call from a background thread. */
class SshConnector(private val store: HostStore, private val prompts: Prompts) {

    fun connect(host: Host): SSHClient {
        val config = DefaultConfig().apply { keepAliveProvider = KeepAliveProvider.KEEP_ALIVE }
        val ssh = SSHClient(config)
        ssh.connectTimeout = 15_000
        ssh.addHostKeyVerifier(Verifier(host))
        try {
            ssh.connect(host.hostname, host.port)
            // keep NAT/mobile connections alive and detect dead links (5 missed replies = disconnect)
            ssh.connection.keepAlive.keepAliveInterval = 15
            authenticate(ssh, host)
            return ssh
        } catch (e: Throwable) {
            runCatching { ssh.disconnect() }
            throw e
        }
    }

    private fun authenticate(ssh: SSHClient, host: Host) {
        val secrets = Secrets(host)
        val methods = mutableListOf<AuthMethod>()
        if (host.authType != AuthType.PASSWORD && host.privateKey.isNotBlank()) {
            val kp = ssh.loadKeys(host.privateKey.trim() + "\n", null, secrets.passphraseFinder)
            methods += AuthPublickey(kp)
        }
        if (host.authType != AuthType.KEY) {
            methods += AuthPassword(secrets.passwordFinder)
            methods += AuthKeyboardInteractive(secrets.interactive)
        }
        ssh.auth(host.username, methods)
        secrets.saveIfAsked()
    }

    /** Uses the saved password/passphrase, asks the user when missing or wrong. */
    private inner class Secrets(private val host: Host) {
        private var password: String? = host.password.ifEmpty { null }
        private var passwordAttempts = 0
        private var savePassword = false
        private var passphrase: String? = host.keyPassphrase.ifEmpty { null }
        private var passphraseAttempts = 0
        private var savePassphrase = false
        private var interactiveUsedPassword = false

        private fun askPassword(retry: Boolean): String {
            val a = prompts.askSecret(
                Prompt.Secret(
                    title = "Password",
                    message = (if (retry) "Wrong password. " else "") + "Password for ${host.address}",
                    echo = false,
                    offerSave = true,
                )
            ) ?: throw CancelledException()
            savePassword = a.save
            return a.text
        }

        val passwordFinder = object : PasswordFinder {
            override fun reqPassword(resource: Resource<*>?): CharArray {
                passwordAttempts++
                val p = if (passwordAttempts == 1 && password != null) password!! else askPassword(passwordAttempts > 1)
                password = p
                return p.toCharArray()
            }

            override fun shouldRetry(resource: Resource<*>?) = passwordAttempts < 3
        }

        val passphraseFinder = object : PasswordFinder {
            override fun reqPassword(resource: Resource<*>?): CharArray {
                passphraseAttempts++
                val p = if (passphraseAttempts == 1 && passphrase != null) passphrase!! else {
                    val a = prompts.askSecret(
                        Prompt.Secret(
                            title = "Key passphrase",
                            message = (if (passphraseAttempts > 1) "Wrong passphrase. " else "") +
                                "Passphrase for the private key of ${host.label}",
                            echo = false,
                            offerSave = true,
                        )
                    ) ?: throw CancelledException()
                    savePassphrase = a.save
                    a.text
                }
                passphrase = p
                return p.toCharArray()
            }

            override fun shouldRetry(resource: Resource<*>?) = passphraseAttempts < 3
        }

        /** keyboard-interactive: answers "Password:" with the password, asks the user for anything else (OTP...). */
        val interactive = object : ChallengeResponseProvider {
            override fun getSubmethods(): List<String> = emptyList()
            override fun init(resource: Resource<*>?, name: String?, instruction: String?) {}
            override fun shouldRetry() = false
            override fun getResponse(prompt: String, echo: Boolean): CharArray {
                if (!echo && prompt.contains("password", ignoreCase = true) && !interactiveUsedPassword) {
                    interactiveUsedPassword = true
                    val p = password ?: askPassword(false).also { password = it }
                    return p.toCharArray()
                }
                val a = prompts.askSecret(
                    Prompt.Secret(title = host.label, message = prompt.trim(), echo = echo, offerSave = false)
                ) ?: throw CancelledException()
                return a.text.toCharArray()
            }
        }

        fun saveIfAsked() {
            if (!savePassword && !savePassphrase) return
            val current = store.get(host.id) ?: return
            store.save(
                current.copy(
                    password = if (savePassword) password.orEmpty() else current.password,
                    keyPassphrase = if (savePassphrase) passphrase.orEmpty() else current.keyPassphrase,
                )
            )
        }
    }

    /** Trust on first use, loud warning when the key changes. */
    private inner class Verifier(private val host: Host) : HostKeyVerifier {
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            val type = KeyType.fromKey(key).toString()
            val encoded = Buffer.PlainBuffer().putPublicKey(key).compactData
            val entry = "$type ${Base64.getEncoder().encodeToString(encoded)}"
            val known = store.knownHostKey(host.hostname, host.port)
            if (known == entry) return true
            val fp = "SHA256:" + Base64.getEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(encoded))
            val ok = prompts.askHostKey(
                Prompt.HostKey(
                    hostLabel = host.label,
                    address = "${host.hostname}:${host.port}",
                    keyType = type,
                    fingerprint = fp,
                    changed = known != null,
                )
            )
            if (ok) store.rememberHostKey(host.hostname, host.port, entry)
            return ok
        }

        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
    }
}
