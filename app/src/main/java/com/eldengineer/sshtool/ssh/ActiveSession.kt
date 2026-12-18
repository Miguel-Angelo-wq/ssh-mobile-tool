package com.eldengineer.sshtool.ssh

import com.eldengineer.sshtool.data.Host
import com.eldengineer.sshtool.files.OpenedFile
import com.eldengineer.sshtool.files.RemoteFiles
import com.termux.terminal.TerminalSession
import kotlinx.coroutines.flow.MutableStateFlow
import net.schmizz.sshj.SSHClient
import java.util.UUID

sealed class SessionState {
    data object Connecting : SessionState()
    data object Connected : SessionState()
    data class Closed(val message: String?) : SessionState()
}

/** One open tab: an SSH connection, its terminal, and the files opened from it. */
class ActiveSession(var host: Host) {
    val id: String = UUID.randomUUID().toString()
    val state = MutableStateFlow<SessionState>(SessionState.Connecting)
    val title = MutableStateFlow(host.label)

    @Volatile
    var client: SSHClient? = null
        internal set

    /** Changes on reconnect, so observe [terminalFlow] from the UI. */
    val terminalFlow = MutableStateFlow<TerminalSession?>(null)
    val terminal: TerminalSession? get() = terminalFlow.value

    /** Remote pid of the login shell (reported by [ShellTransport.PID_WRAPPER]); null if unknown. */
    @Volatile
    var shellPid: String? = null

    val remote = RemoteFiles(this)

    /** Port forwards of the current connection; empty when the host has none or the session is closed. */
    val forwards = MutableStateFlow<List<ForwardStatus>>(emptyList())

    internal var forwarder: PortForwarder? = null

    val openedFiles = MutableStateFlow<List<OpenedFile>>(emptyList())

    /** The folder the file panel showed last, so reopening the panel is instant when the shell did not move. */
    @Volatile
    var lastPanelPath: String? = null

    val isConnected: Boolean get() = state.value == SessionState.Connected
}
