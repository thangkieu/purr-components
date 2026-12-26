package uk.purrspective.drive

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class DesktopDriveAccessTest {
    private val access = DesktopDriveAccess(DriveApp("Notes", "notes"), File("none")) { null }

    @Test
    fun onlyTheAnswerToThisSignInCounts() {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { door ->
            fun visit(path: String) = Socket(door.inetAddress, door.localPort).use {
                it.getOutputStream().write("GET $path HTTP/1.1\r\n\r\n".toByteArray())
                it.getInputStream().readBytes().decodeToString().lineSequence().first()
            }
            val seen = mutableListOf<String>()
            val browser = thread { listOf("/favicon.ico", "/?code=bad&state=other", "/?state=mine&code=4%2Fgood").forEach { seen += visit(it) } }
            assertEquals("4/good", access.waitForAnswer(door, "mine")["code"])
            browser.join()
            assertEquals(listOf("404", "404", "200"), seen.map { it.split(' ')[1] })
        }
    }

    /** The example from the PKCE standard, RFC 7636. */
    @Test
    fun theProofMatchesTheStandard() =
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", DesktopDriveAccess.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
}
