package com.eldengineer.sshtool.ssh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Questions the SSH threads need the user to answer (host key, password, OTP...). Shown one at a time. */
sealed class Prompt {
    data class HostKey(
        val hostLabel: String,
        val address: String,
        val keyType: String,
        val fingerprint: String,
        /** The server presents a different key than the one saved: possible man-in-the-middle. */
        val changed: Boolean,
        val answer: CompletableDeferred<Boolean> = CompletableDeferred(),
    ) : Prompt()

    data class Secret(
        val title: String,
        val message: String,
        val echo: Boolean,
        val offerSave: Boolean,
        val answer: CompletableDeferred<SecretAnswer?> = CompletableDeferred(),
    ) : Prompt()
}

data class SecretAnswer(val text: String, val save: Boolean)

class Prompts {
    private val _current = MutableStateFlow<Prompt?>(null)
    val current: StateFlow<Prompt?> = _current.asStateFlow()
    private val lock = ReentrantLock()

    /** Blocks the calling (SSH) thread until the user answers; null answer on timeout. */
    fun askHostKey(p: Prompt.HostKey): Boolean = show(p) { p.answer.await() } ?: false

    fun askSecret(p: Prompt.Secret): SecretAnswer? = show(p) { p.answer.await() }

    private fun <T> show(p: Prompt, await: suspend () -> T): T? = lock.withLock {
        _current.value = p
        try {
            runBlocking { withTimeoutOrNull(110_000) { await() } }
        } finally {
            _current.value = null
        }
    }
}
