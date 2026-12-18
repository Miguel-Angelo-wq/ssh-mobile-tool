package com.eldengineer.sshtool.ssh

import android.util.Log
import com.eldengineer.sshtool.data.PortForward
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.channel.direct.LocalPortForwarder
import net.schmizz.sshj.connection.channel.direct.Parameters
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/** A forward and whether its local port could be opened. */
data class ForwardStatus(val forward: PortForward, val error: String? = null) {
    val ok: Boolean get() = error == null
}

/**
 * Runs the local port forwards (`ssh -L`) of one connection. Each forward listens on the phone and opens a
 * direct-tcpip channel per incoming connection. A port that cannot be opened (e.g. already used by another
 * session) is reported but does not stop the SSH session.
 */
class PortForwarder(private val client: SSHClient, forwards: List<PortForward>) {

    private val running = mutableListOf<Pair<ServerSocket, LocalPortForwarder>>()

    @Volatile
    private var closed = false

    val status: List<ForwardStatus> = forwards.map(::open)

    private fun open(f: PortForward): ForwardStatus = try {
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName(f.bindAddress), f.localPort))
        }
        val lpf = client.newLocalPortForwarder(Parameters(f.bindAddress, f.localPort, f.remoteHost, f.remotePort), ss)
        synchronized(running) { running += ss to lpf }
        Thread({
            try {
                lpf.listen()
            } catch (e: Exception) {
                if (!closed) Log.w(TAG, "forward ${f.spec} stopped", e)
            }
        }, "forward-${f.localPort}").apply { isDaemon = true; start() }
        ForwardStatus(f)
    } catch (e: BindException) {
        ForwardStatus(f, "port ${f.localPort} is already in use on the phone")
    } catch (e: Exception) {
        ForwardStatus(f, e.message ?: e.javaClass.simpleName)
    }

    fun close() {
        closed = true
        val all = synchronized(running) { running.toList().also { running.clear() } }
        all.forEach { (ss, lpf) ->
            runCatching { lpf.close() }
            runCatching { ss.close() }
        }
    }

    private companion object {
        const val TAG = "PortForwarder"
    }
}
