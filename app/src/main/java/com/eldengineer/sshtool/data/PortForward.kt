package com.eldengineer.sshtool.data

/**
 * A local port forward, like `ssh -L [bind:]localPort:remoteHost:remotePort`.
 * Connections to bind:localPort on the phone are carried through the SSH connection to remoteHost:remotePort
 * as seen from the server.
 */
data class PortForward(
    val localPort: Int,
    val remoteHost: String = "localhost",
    val remotePort: Int = localPort,
    /** 127.0.0.1 = only apps on this phone (default); 0.0.0.0 = also other devices on the network. */
    val bindAddress: String = "127.0.0.1",
) {
    /** The `-L` spec, shortened when it is just "the same port on the server". */
    val spec: String
        get() = when {
            bindAddress != "127.0.0.1" -> "$bindAddress:$localPort:$remoteHost:$remotePort"
            remoteHost == "localhost" && remotePort == localPort -> "$localPort"
            else -> "$localPort:$remoteHost:$remotePort"
        }

    /** What a browser on the phone opens. */
    val url: String get() = "http://localhost:$localPort/"

    companion object {
        /**
         * Accepts `3000` (same port, server's localhost), `8080:3000`, `8080:host:3000` and
         * `bind:8080:host:3000`. Throws [IllegalArgumentException] with a readable message.
         */
        fun parse(text: String): PortForward {
            val s = text.trim().removePrefix("-L").trim()
            val p = s.split(':')
            fun port(v: String): Int = v.trim().toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw IllegalArgumentException("\"$v\" is not a port (1-65535)")
            fun host(v: String): String = v.trim().removePrefix("[").removeSuffix("]").ifEmpty {
                throw IllegalArgumentException("missing host in \"$s\"")
            }
            return when (p.size) {
                1 -> PortForward(port(p[0]))
                2 -> PortForward(port(p[0]), remotePort = port(p[1]))
                3 -> PortForward(port(p[0]), host(p[1]), port(p[2]))
                4 -> PortForward(port(p[1]), host(p[2]), port(p[3]), bindAddress = p[0].trim().ifEmpty { "127.0.0.1" }.let {
                    if (it == "*" ) "0.0.0.0" else if (it == "localhost") "127.0.0.1" else it
                })
                else -> throw IllegalArgumentException("use localPort:host:remotePort, e.g. 8080:localhost:80")
            }
        }

        /** One forward per line (or comma separated); blank lines and `#` comments are skipped. */
        fun parseAll(text: String): Result<List<PortForward>> = runCatching {
            val list = text.split('\n', ',').map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.map(::parse)
            list.groupBy { it.localPort }.values.firstOrNull { it.size > 1 }?.let {
                throw IllegalArgumentException("local port ${it[0].localPort} is used twice")
            }
            list
        }
    }
}
