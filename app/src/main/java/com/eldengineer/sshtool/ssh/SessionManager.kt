package com.eldengineer.sshtool.ssh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.widget.Toast
import com.eldengineer.sshtool.data.Host
import com.eldengineer.sshtool.data.HostStore
import com.eldengineer.sshtool.files.FileManager
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient

/** What the visible terminal screen implements so sessions can redraw it. */
interface TerminalScreen {
    fun onScreenUpdated(session: TerminalSession)
    fun onColorsChanged(session: TerminalSession)
}

class SessionManager(
    private val context: Context,
    private val store: HostStore,
    private val prompts: Prompts,
    private val files: FileManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connector = SshConnector(store, prompts)

    private val _sessions = MutableStateFlow<List<ActiveSession>>(emptyList())
    val sessions: StateFlow<List<ActiveSession>> = _sessions.asStateFlow()

    /** The session shown in the terminal screen. */
    val currentId = MutableStateFlow<String?>(null)

    @Volatile
    var screen: TerminalScreen? = null

    fun get(id: String?): ActiveSession? = _sessions.value.firstOrNull { it.id == id }

    fun connect(host: Host): ActiveSession {
        val s = ActiveSession(host)
        _sessions.value = _sessions.value + s
        currentId.value = s.id
        start(s)
        return s
    }

    fun reconnect(s: ActiveSession) {
        if (s.state.value != SessionState.Connecting) {
            s.host = store.get(s.host.id) ?: s.host
            start(s)
        }
    }

    private fun start(s: ActiveSession) {
        s.state.value = SessionState.Connecting
        s.shellPid = null
        SshService.update(context)
        scope.launch {
            try {
                val client = withContext(Dispatchers.IO) { connector.connect(s.host) }
                s.remote.reset()
                s.client = client
                startForwards(s, client)
                val term = TerminalSession(ShellTransport(client, s.host.trackFolder), TRANSCRIPT_ROWS, client(s))
                term.mSessionName = s.host.label
                term.setListener { _, pid -> s.shellPid = pid.trim().takeIf { p -> p.all(Char::isDigit) } }
                s.terminalFlow.value = term
                s.state.value = SessionState.Connected
            } catch (e: Throwable) {
                Log.w(TAG, "connect ${s.host.address} failed", e)
                val msg = if (e is CancelledException || e.cause is CancelledException) "Cancelled"
                else describe(e)
                s.state.value = SessionState.Closed(msg)
            }
            SshService.update(context)
        }
    }

    /** Disconnects and removes the tab; its temporary files are deleted. */
    fun close(s: ActiveSession) {
        _sessions.value = _sessions.value - s
        if (currentId.value == s.id) currentId.value = _sessions.value.lastOrNull()?.id
        disconnect(s)
        files.discardAll(s)
        SshService.update(context)
    }

    fun closeAll() = _sessions.value.toList().forEach(::close)

    private fun disconnect(s: ActiveSession) {
        s.terminal?.finishIfRunning()
        val c = s.client
        s.client = null
        s.remote.reset()
        stopForwards(s)
        if (c != null) scope.launch(Dispatchers.IO) { runCatching { c.disconnect() } }
    }

    private suspend fun startForwards(s: ActiveSession, client: SSHClient) {
        // close a previous connection's listeners first, so reconnecting can bind the same ports again
        s.forwarder?.let { old -> s.forwarder = null; withContext(Dispatchers.IO) { old.close() } }
        s.forwards.value = emptyList()
        if (s.host.forwards.isEmpty()) return
        val f = withContext(Dispatchers.IO) { PortForwarder(client, s.host.forwards) }
        s.forwarder = f
        s.forwards.value = f.status
        val failed = f.status.filterNot { it.ok }
        if (failed.isNotEmpty()) {
            Toast.makeText(
                context,
                "Port forward failed: " + failed.joinToString("; ") { "${it.forward.spec}: ${it.error}" },
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun stopForwards(s: ActiveSession) {
        val f = s.forwarder ?: return
        s.forwarder = null
        s.forwards.value = emptyList()
        scope.launch(Dispatchers.IO) { f.close() }
    }

    /** Sessions that are connected or connecting (they keep the foreground service alive). */
    val liveCount: Int get() = _sessions.value.count { it.state.value !is SessionState.Closed }

    private fun client(s: ActiveSession) = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            screen?.onScreenUpdated(changedSession)
        }

        override fun onTitleChanged(changedSession: TerminalSession) {
            s.title.value = changedSession.title?.takeIf { it.isNotBlank() } ?: s.host.label
        }

        override fun onSessionFinished(finishedSession: TerminalSession) {
            if (s.terminal !== finishedSession) return
            s.state.value = SessionState.Closed("Disconnected")
            val c = s.client
            s.client = null
            s.remote.reset()
            stopForwards(s)
            if (c != null) scope.launch(Dispatchers.IO) { runCatching { c.disconnect() } }
            SshService.update(context)
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        }

        override fun onPasteTextFromClipboard(session: TerminalSession) {
            val cm = context.getSystemService(ClipboardManager::class.java)
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: return
            session.emulator?.paste(text)
        }

        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {
            screen?.onColorsChanged(session)
        }

        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) { Log.e(tag, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message.orEmpty()) }
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "error", e) }
    }

    companion object {
        private const val TAG = "SessionManager"
        const val TRANSCRIPT_ROWS = 5000

        fun describe(e: Throwable): String {
            val root = generateSequence(e) { it.cause }.last()
            return when (root) {
                is java.net.UnknownHostException -> "Unknown host: ${root.message}"
                is java.net.ConnectException -> "Connection refused or unreachable"
                is java.net.SocketTimeoutException -> "Connection timed out"
                else -> (e.message ?: root.message ?: root.javaClass.simpleName)
            }
        }
    }
}
