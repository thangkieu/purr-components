package uk.purrspective.drive

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** One backup in Drive. [device] is null for one from before backups had that label. [here] means this device made it. */
data class DriveFile(
    val id: String, val name: String, val createdAt: Long,
    /** What the app put on it, such as "tasks" to "12". */
    val labels: Map<String, String> = emptyMap(),
    val device: String? = null, val here: Boolean = false, val locked: Boolean = false,
)

/** One device's sync file. [md5] changes whenever that device sends something new. */
internal class SyncFile(val id: String, val name: String, val device: String, val md5: String?)

/** Drive said no. [reason] is Google's own word for why, when it gave one. */
class DriveError(val code: Int, val reason: String? = null) : Exception("Drive answered $code" + (reason?.let { " ($it)" } ?: ""))

/**
 * The requests to Google Drive. Everything goes straight from the device to Google; there is no server in between.
 * These wait for the network, so call them away from the main thread.
 */
internal class DriveClient(private val app: DriveApp, private val open: (URL) -> HttpURLConnection) {
    /** The email of the Google account, to show in Settings. Null if Google doesn't say. */
    fun email(token: String): String? =
        runCatching { JSONObject(call("GET", "$API/about?fields=user(emailAddress)", token)).getJSONObject("user").optString("emailAddress").ifBlank { null } }.getOrNull()

    /** Finds the app's folder from before, or makes it. */
    fun folder(token: String): String {
        val name = app.folder.replace("\\", "\\\\").replace("'", "\\'")
        val q = "name = '$name' and mimeType = '$FOLDER_TYPE' and trashed = false"
        val found = JSONObject(call("GET", "$API/files?q=${enc(q)}&fields=files(id)&orderBy=createdTime&spaces=drive", token)).getJSONArray("files")
        if (found.length() > 0) return found.getJSONObject(0).getString("id")
        val body = JSONObject().put("name", app.folder).put("mimeType", FOLDER_TYPE).toString().toByteArray()
        return JSONObject(call("POST", "$API/files?fields=id", token, body, "application/json; charset=UTF-8")).getString("id")
    }

    /** Saves a backup, then removes the oldest from [device] so only its last few stay. Returns how many it has there. */
    fun upload(token: String, note: BackupNote, file: File, locked: Boolean, device: String, deviceName: String): Int {
        val folder = folder(token)
        val type = if (locked) "application/octet-stream" else note.type
        val labels = JSONObject()
        note.labels.forEach { (k, v) -> labels.put(k, v) }
        labels.put(APP, app.id).put(DEVICE, device).put(DEVICE_NAME, labelFor(deviceName))
        if (locked) labels.put(LOCKED, "true")
        val meta = JSONObject().put("name", note.name).put("mimeType", type).put("parents", JSONArray().put(folder)).put("appProperties", labels)
        // The first call says what is coming and gets an address for it; the second sends the file there.
        val start = meta.toString().toByteArray()
        val address = exchange(
            "POST", LARGE, token, "application/json; charset=UTF-8", start.size.toLong(), { it.write(start) },
            mapOf("X-Upload-Content-Type" to type, "X-Upload-Content-Length" to file.length().toString()),
        ) { it.getHeaderField("Location") ?: throw DriveError(it.responseCode, "no address for the file") }
        exchange("PUT", address, token, type, file.length(), { out -> file.inputStream().use { it.copyTo(out) } }, wait = 120_000) { }
        // Only this device's own: another one's, or one from before the label, may be the copy the person needs.
        val all = backups(token, device, folder).filter { it.here }
        all.drop(PurrDrive.KEEP).forEach { runCatching { call("DELETE", "$API/files/${it.id}", token) } }
        return minOf(all.size, PurrDrive.KEEP)
    }

    /** The backups in the folder from all the person's devices, newest first. [device] is this one. */
    fun backups(token: String, device: String, folder: String = folder(token)): List<DriveFile> {
        val q = "'$folder' in parents and trashed = false and mimeType != '$FOLDER_TYPE'"
        return search(token, q, "createdTime desc", "id,name,createdTime,appProperties").map { o ->
            val labels = o.optJSONObject("appProperties")?.let { p -> p.keys().asSequence().associateWith { p.optString(it) } }.orEmpty()
            DriveFile(
                id = o.getString("id"),
                name = o.optString("name"),
                createdAt = timeOf(o.optString("createdTime")),
                labels = labels - setOf(APP, DEVICE, DEVICE_NAME, LOCKED),
                device = labels[DEVICE_NAME]?.ifBlank { null },
                here = labels[DEVICE] == device,
                locked = labels[LOCKED] == "true",
            )
        }.filter { app.isBackup(it.name) }
    }

    /** Every device's sync file, wherever in Drive it is now. */
    fun syncFiles(token: String): List<SyncFile> {
        val q = "appProperties has { key='kind' and value='${app.syncKind}' } and trashed = false"
        return search(token, q, "createdTime", "id,name,md5Checksum,appProperties").mapNotNull { o ->
            val labels = o.getJSONObject("appProperties")
            // Apps that share a project at Google may see each other's files.
            if (labels.optString(APP) != app.id) return@mapNotNull null
            SyncFile(o.getString("id"), o.optString("name"), labels.optString(DEVICE), o.optString("md5Checksum").ifBlank { null })
        }
    }

    /** Writes this device's sync file: over [id], or a new one when it has none yet. */
    fun saveSyncFile(token: String, id: String?, device: String, content: ByteArray) {
        if (id != null) {
            // Not every HTTP stack lets PATCH through, so say it in a header, as Google allows.
            call("POST", UPDATE.format(id), token, content, "application/json", mapOf("X-HTTP-Method-Override" to "PATCH"))
            return
        }
        val meta = JSONObject()
            .put("name", "${app.id}-sync-${device.take(8)}.json")
            .put("mimeType", "application/json")
            .put("parents", JSONArray().put(folder(token)))
            .put("appProperties", JSONObject().put(APP, app.id).put("kind", app.syncKind).put(DEVICE, device))
        val edge = app.id + UUID.randomUUID()
        val body = "--$edge\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$edge\r\nContent-Type: application/json\r\n\r\n".toByteArray() +
            content + "\r\n--$edge--\r\n".toByteArray()
        call("POST", UPLOAD, token, body, "multipart/related; boundary=$edge")
    }

    fun bytes(token: String, id: String): ByteArray = exchange("GET", "$API/files/$id?alt=media", token) { c -> c.inputStream.use { it.readBytes() } }

    fun download(token: String, id: String, to: File) =
        exchange("GET", "$API/files/$id?alt=media", token) { c -> c.inputStream.use { from -> to.outputStream().use { from.copyTo(it) } }; Unit }

    /** Every file that fits [q], also when Drive needs several answers for them. */
    private fun search(token: String, q: String, order: String, fields: String): List<JSONObject> {
        val found = mutableListOf<JSONObject>()
        var page = ""
        do {
            val o = JSONObject(call("GET", "$API/files?q=${enc(q)}&orderBy=${enc(order)}&pageSize=100&spaces=drive&fields=nextPageToken,files($fields)$page", token))
            found += o.getJSONArray("files").objects()
            val next = o.optString("nextPageToken")
            page = "&pageToken=" + enc(next)
        } while (next.isNotBlank())
        return found
    }

    /** "2026-12-16T09:12:00.000Z". Android 7 has no java.time for this. */
    private fun timeOf(text: String): Long = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(text)!!.time
    }.getOrDefault(0)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun call(method: String, url: String, token: String, body: ByteArray? = null, type: String? = null, headers: Map<String, String> = emptyMap()): String =
        exchange(method, url, token, type, body?.size?.toLong() ?: 0, body?.let { b -> { it.write(b) } }, headers) { c ->
            c.inputStream.use { it.readBytes().decodeToString() }
        }

    /** One request. [send] writes its [length] bytes; [read] gets the answer once Drive has said yes. */
    private fun <T> exchange(
        method: String,
        url: String,
        token: String,
        type: String? = null,
        length: Long = 0,
        send: ((OutputStream) -> Unit)? = null,
        headers: Map<String, String> = emptyMap(),
        wait: Int = 30_000,
        read: (HttpURLConnection) -> T,
    ): T {
        val c = open(URL(url))
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = wait
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Authorization", "Bearer $token")
            if (send != null) {
                c.doOutput = true
                if (type != null) c.setRequestProperty("Content-Type", type)
                c.setFixedLengthStreamingMode(length)
                c.outputStream.use(send)
            }
            val code = c.responseCode
            if (code !in 200..299) throw DriveError(code, runCatching { reasonIn(c.errorStream.use { it.readBytes().decodeToString() }) }.getOrNull())
            return read(c)
        } finally {
            c.disconnect()
        }
    }

    private fun reasonIn(answer: String): String? =
        JSONObject(answer).getJSONObject("error").getJSONArray("errors").getJSONObject(0).optString("reason").ifBlank { null }

    internal companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id"
        // For backups: Google takes at most 5 MB the other way, and photos and videos go past that.
        const val LARGE = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id"
        const val UPDATE = "https://www.googleapis.com/upload/drive/v3/files/%s?uploadType=media&fields=id"
        const val FOLDER_TYPE = "application/vnd.google-apps.folder"

        // The labels this library puts on files itself.
        const val APP = "app"
        const val DEVICE = "device"
        const val DEVICE_NAME = "deviceName"
        const val LOCKED = "locked"

        /**
         * Drive takes at most 124 bytes for a label and its value together. This leaves room for the label, without
         * cutting a letter in two.
         */
        fun labelFor(name: String): String {
            var end = name.length
            while (name.substring(0, end).toByteArray().size > 100) end = name.offsetByCodePoints(end, -1)
            return name.substring(0, end)
        }
    }
}
