package com.eldengineer.sshtool.ssh

import com.termux.terminal.TerminalTransport
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.channel.direct.SessionChannel

/** An interactive shell on an SSH connection, feeding a Termux [com.termux.terminal.TerminalSession]. */
class ShellTransport(private val client: SSHClient, private val trackFolder: Boolean) : TerminalTransport {

    @Volatile
    private var channel: SessionChannel? = null

    override fun start(columns: Int, rows: Int, widthPixels: Int, heightPixels: Int, sink: TerminalTransport.Sink) {
        val ch = client.startSession() as SessionChannel
        channel = ch
        ch.allocatePTY("xterm-256color", columns, rows, widthPixels, heightPixels, emptyMap())
        if (trackFolder) ch.exec(PID_WRAPPER) else ch.startShell()
        val input = ch.inputStream
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0 && !sink.onData(buf, 0, n)) break
        }
        runCatching { ch.close() }
    }

    override fun send(data: ByteArray, offset: Int, count: Int) {
        val out = channel?.outputStream ?: return
        out.write(data, offset, count)
        out.flush()
    }

    override fun resize(columns: Int, rows: Int, widthPixels: Int, heightPixels: Int) {
        runCatching { channel?.changeWindowDimensions(columns, rows, widthPixels, heightPixels) }
    }

    override fun close() {
        runCatching { channel?.close() }
    }

    companion object {
        /**
         * Runs the user's normal login shell, but first prints (invisibly, as an OSC escape the terminal
         * swallows) the pid that the shell will have after `exec`. With that pid the file panel can read
         * /proc/<pid>/cwd and follow every `cd`, whatever the shell (bash, zsh, fish...).
         */
        const val PID_WRAPPER =
            "exec /bin/sh -c 'printf \"\\033]1337;SshToolPid=%s\\007\" \"\$\$\"; exec \"\${SHELL:-/bin/sh}\" -l'"
    }
}
