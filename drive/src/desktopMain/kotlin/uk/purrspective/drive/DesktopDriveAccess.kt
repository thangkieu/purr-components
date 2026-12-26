package uk.purrspective.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Nothing to carry on a computer: call [DesktopDriveAccess.ask]. */
actual class DriveConsent internal constructor()

/** The app's own name at Google, from a "Desktop app" client. Its secret ships inside every copy, so it isn't one. */
class GoogleClient(val id: String, val secret: String)

/** Google's sign-in for apps on a computer: the browser asks the person, then hands the answer to the app on this same computer. */
class DesktopDriveAccess(
    private val app: DriveApp,
    /** Where Google's lasting permission is kept. Only this user of the computer can read it. */
    private val kept: File,
    /** Null in a copy that was built without one: it then says that Drive isn't set up. */
    private val client: () -> GoogleClient?,
) : DriveAccess {
    private class Fresh(val token: String, val until: Long)

    @Volatile private var fresh: Fresh? = null

    override suspend fun authorize(pick: Boolean): DriveAuth = withContext(Dispatchers.IO) {
        if (client() == null) return@withContext DriveAuth.Failed("Google Drive isn't set up in this copy of ${app.name} yet.")
        val lasting = kept.takeIf { it.exists() }?.readText()
        if (pick || lasting == null) return@withContext DriveAuth.NeedsYou(DriveConsent())
        fresh?.takeIf { it.until > System.currentTimeMillis() }?.let { return@withContext DriveAuth.Token(it.token) }
        try {
            DriveAuth.Token(remember(token(mapOf("grant_type" to "refresh_token", "refresh_token" to lasting))))
        } catch (e: GoogleRefused) {
            // The person took the permission back, or it ran out.
            if (e.reason == "invalid_grant") {
                kept.delete()
                DriveAuth.NeedsYou(DriveConsent())
            } else DriveAuth.Failed("${app.name} couldn't connect to Google Drive (${e.reason}).")
        } catch (e: IOException) {
            DriveAuth.Failed("${app.name} couldn't reach Google. Check your connection and try again.")
        }
    }

    override suspend fun forget(token: String) {
        if (fresh?.token == token) fresh = null
    }

    override suspend fun disconnect() {
        fresh = null
        withContext(Dispatchers.IO) { kept.delete() }
    }

    /** Keeps what Google sent and answers with the token to use now. */
    private fun remember(answer: JSONObject): String {
        val token = answer.getString("access_token")
        fresh = Fresh(token, System.currentTimeMillis() + (answer.optLong("expires_in", 3600) - 60) * 1000)
        answer.optString("refresh_token").ifBlank { null }?.let { save(it) }
        return token
    }

    private fun save(text: String) {
        kept.delete()
        Files.createFile(kept.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        kept.writeText(text)
    }

    private class GoogleRefused(val reason: String) : IOException(reason)

    /** Opens Google's page in the browser and waits for the answer. */
    suspend fun ask(): DriveAuth = runInterruptible(Dispatchers.IO) {
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { door ->
                val back = "http://127.0.0.1:${door.localPort}"
                val proof = random()
                val state = random()
                val page = "https://accounts.google.com/o/oauth2/v2/auth?" + form(
                    mapOf(
                        "client_id" to client()!!.id, "redirect_uri" to back, "response_type" to "code", "scope" to DriveApp.SCOPE,
                        "code_challenge" to challenge(proof), "code_challenge_method" to "S256", "state" to state,
                        "access_type" to "offline", "prompt" to "select_account consent",
                    ),
                )
                Desktop.getDesktop().browse(URI(page))
                val answer = waitForAnswer(door, state)
                val code = answer["code"] ?: return@runInterruptible DriveAuth.Failed("Google Drive isn't connected.")
                val got = token(mapOf("grant_type" to "authorization_code", "code" to code, "code_verifier" to proof, "redirect_uri" to back))
                // Google lets you untick Drive on its page.
                if (DriveApp.SCOPE !in got.optString("scope").split(' ')) return@runInterruptible DriveAuth.Failed("Google didn't give ${app.name} access to Drive. Try again.")
                DriveAuth.Token(remember(got))
            }
        } catch (e: SocketTimeoutException) {
            DriveAuth.Failed("Google Drive isn't connected.")
        } catch (e: GoogleRefused) {
            DriveAuth.Failed("${app.name} couldn't connect to Google Drive (${e.reason}).")
        } catch (e: IOException) {
            DriveAuth.Failed("${app.name} couldn't reach Google. Check your connection and try again.")
        }
    }

    /** Waits for the browser to come back with [state], so nothing else on this computer can answer in its place. */
    internal fun waitForAnswer(door: ServerSocket, state: String): Map<String, String> {
        val end = System.currentTimeMillis() + 180_000
        while (true) {
            door.soTimeout = (end - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            door.accept().use { visitor ->
                visitor.soTimeout = 5000
                val line = runCatching { visitor.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
                val answer = queryOf(line.split(' ').getOrElse(1) { "" })
                val ours = answer["state"] == state
                val text = when {
                    !ours -> "Nothing here."
                    "code" in answer -> "${app.name} has its answer. You can close this page and go back to ${app.name}."
                    else -> "${app.name} isn't connected. You can close this page."
                }
                val body = "<!doctype html><meta charset=utf-8><title>${app.name}</title><p style=\"font:18px system-ui;margin:4em;text-align:center\">$text</p>".toByteArray()
                runCatching {
                    visitor.getOutputStream().apply {
                        write("HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body)
                        flush()
                    }
                }
                if (ours) return answer
            }
        }
    }

    private fun queryOf(path: String): Map<String, String> = path.substringAfter('?', "").split('&').filter { '=' in it }
        .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun token(ask: Map<String, String>): JSONObject {
        val c = URI("https://oauth2.googleapis.com/token").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(form(ask + mapOf("client_id" to client()!!.id, "client_secret" to client()!!.secret)).toByteArray()) }
            val ok = c.responseCode in 200..299
            val text = (if (ok) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            val answer = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            if (!ok) throw GoogleRefused(answer.optString("error").ifBlank { "code ${c.responseCode}" })
            return answer
        } finally {
            c.disconnect()
        }
    }

    private fun form(values: Map<String, String>) = values.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }

    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })

    internal companion object {
        fun challenge(proof: String) = encode(MessageDigest.getInstance("SHA-256").digest(proof.toByteArray()))

        private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
