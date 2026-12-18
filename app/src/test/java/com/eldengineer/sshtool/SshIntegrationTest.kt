package com.eldengineer.sshtool

import com.eldengineer.sshtool.data.Host
import com.eldengineer.sshtool.data.PortForward
import com.eldengineer.sshtool.ssh.ActiveSession
import com.eldengineer.sshtool.ssh.PortForwarder
import com.eldengineer.sshtool.ssh.ShellTransport
import com.termux.terminal.TerminalTransport
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.transport.verification.PromiscuousVerifier
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.Security

/**
 * Talks to a real sshd. Skipped unless SSHTOOL_TEST_PORT and SSHTOOL_TEST_KEY are set, e.g.
 * SSHTOOL_TEST_PORT=2222 SSHTOOL_TEST_KEY=/path/to/client ./gradlew :app:testDebugUnitTest
 */
class SshIntegrationTest {

    private lateinit var client: SSHClient
    private lateinit var session: ActiveSession
    private val output = StringBuffer()
    private lateinit var transport: ShellTransport
    private lateinit var shellThread: Thread

    @Before
    fun setUp() {
        val port = System.getenv("SSHTOOL_TEST_PORT")?.toIntOrNull()
        val key = System.getenv("SSHTOOL_TEST_KEY")
        assumeTrue("no test sshd configured", port != null && key != null)
        Security.removeProvider("BC")
        Security.insertProviderAt(BouncyCastleProvider(), 1)

        client = SSHClient()
        client.addHostKeyVerifier(PromiscuousVerifier())
        client.connect("127.0.0.1", port!!)
        client.authPublickey(System.getProperty("user.name"), client.loadKeys(File(key!!).readText(), null, null))

        session = ActiveSession(Host(hostname = "127.0.0.1", port = port, username = System.getProperty("user.name")))
        session.client = client

        transport = ShellTransport(client, trackFolder = true)
        shellThread = Thread {
            transport.start(80, 24, 800, 480, object : TerminalTransport.Sink {
                override fun onData(data: ByteArray, offset: Int, count: Int): Boolean {
                    output.append(String(data, offset, count, Charsets.UTF_8)); return true
                }
                override fun onClosed(message: String?) {}
            })
        }.apply { isDaemon = true; start() }
    }

    @After
    fun tearDown() {
        if (::client.isInitialized) {
            transport.close(); client.disconnect()
        }
    }

    private fun type(s: String) {
        val b = s.toByteArray()
        transport.send(b, 0, b.size)
    }

    private fun waitFor(timeoutMs: Long = 5000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("timeout; output so far:\n$output")
            Thread.sleep(50)
        }
    }

    @Test
    fun shellReportsPidAndPanelFollowsCd() {
        val re = Regex("\u001b]1337;SshToolPid=(\\d+)\u0007")
        waitFor { re.containsMatchIn(output) }
        session.shellPid = re.find(output)!!.groupValues[1]

        val dir = File.createTempFile("sshtool", "dir").apply { delete(); mkdirs() }
        File(dir, "hello.txt").writeText("hi from server\n")
        File(dir, "sub").mkdirs()

        type("cd '${dir.absolutePath}'; echo CD_DONE\r")
        waitFor { output.lines().count { it.contains("CD_DONE") } >= 2 }
        Thread.sleep(200)
        assertEquals(dir.canonicalPath, session.remote.shellCwd())

        // a nested shell: the panel should follow the inner one
        type("bash --norc\r"); Thread.sleep(400)
        type("cd sub; echo SUB_DONE\r")
        waitFor { output.lines().count { it.contains("SUB_DONE") } >= 2 }
        Thread.sleep(200)
        assertEquals(File(dir, "sub").canonicalPath, session.remote.shellCwd())
        type("exit\r"); Thread.sleep(300)
        assertEquals(dir.canonicalPath, session.remote.shellCwd())

        // listing: folders first
        val list = session.remote.list(dir.absolutePath)
        assertEquals(listOf("sub", "hello.txt"), list.map { it.name })
        assertTrue(list[0].isDir)

        // download / upload round trip
        val out = ByteArrayOutputStream()
        session.remote.download(list[1].path, out) { true }
        assertEquals("hi from server\n", out.toString())
        session.remote.upload(ByteArrayInputStream("edited on phone\n".toByteArray()), list[1].path) { true }
        assertEquals("edited on phone\n", File(dir, "hello.txt").readText())
        assertNotNull(session.remote.stat(list[1].path))

        dir.deleteRecursively()
    }

    @Test
    fun localPortForwardCarriesBytes() {
        // a tiny echo server on the "server" side
        val echo = java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        Thread {
            runCatching {
                echo.accept().use { c -> c.getOutputStream().write(("echo:" + c.getInputStream().bufferedReader().readLine() + "\n").toByteArray()) }
            }
        }.apply { isDaemon = true; start() }
        val phonePort = java.net.ServerSocket(0).use { it.localPort }
        val fwd = PortForwarder(client, listOf(PortForward(phonePort, "127.0.0.1", echo.localPort)))
        try {
            assertTrue(fwd.status.single().ok)
            java.net.Socket("127.0.0.1", phonePort).use { s ->
                s.getOutputStream().write("hello\n".toByteArray())
                assertEquals("echo:hello", s.getInputStream().bufferedReader().readLine())
            }
            // the same port again (e.g. a duplicated session) is reported, not thrown
            val dup = PortForwarder(client, listOf(PortForward(phonePort)))
            assertTrue(!dup.status.single().ok)
            dup.close()
        } finally {
            fwd.close(); echo.close()
        }
    }
}
