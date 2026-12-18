package com.eldengineer.sshtool

import com.eldengineer.sshtool.data.PortForward
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortForwardTest {

    @Test
    fun parsesSshLSyntax() {
        assertEquals(PortForward(3000, "localhost", 3000), PortForward.parse("3000"))
        assertEquals(PortForward(8080, "localhost", 80), PortForward.parse("8080:80"))
        assertEquals(PortForward(8080, "10.0.0.5", 80), PortForward.parse("-L 8080:10.0.0.5:80"))
        assertEquals(PortForward(8080, "db", 5432, "0.0.0.0"), PortForward.parse("*:8080:db:5432"))
    }

    @Test
    fun specRoundTrips() {
        listOf("3000", "8080:localhost:80", "8080:10.0.0.5:80", "0.0.0.0:9000:localhost:9000").forEach {
            assertEquals(it, PortForward.parse(it).spec)
        }
    }

    @Test
    fun parseAllSkipsBlanksAndRejectsBadInput() {
        val ok = PortForward.parseAll("8080:localhost:80\n\n  3000 # dev server\n").getOrThrow()
        assertEquals(listOf(8080, 3000), ok.map { it.localPort })
        assertTrue(PortForward.parseAll("8080:localhost").isFailure) // two parts = phonePort:serverPort
        assertTrue(PortForward.parseAll("70000").isFailure)
        assertTrue(PortForward.parseAll("8080:a:80\n8080:b:81").isFailure)
    }

}
