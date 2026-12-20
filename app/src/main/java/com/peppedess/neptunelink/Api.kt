package com.peppedess.neptunelink

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

@Serializable
data class PrinterStatus(
    val state: String = "offline",
    val tn: Float = 0f, val tnt: Float = 0f,
    val tb: Float = 0f, val tbt: Float = 0f,
    val file: String = "",
    val progress: Float = 0f,
    val elapsed: Long = 0,
    /** Secondi rimanenti stimati dal firmware; -1 = stima non ancora disponibile. */
    val remaining: Long = -1,
    val layer: Int = 0,
    val lines: Long = 0,
    val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val e: Float = 0f,
    /** Ventola pezzo 0..100 %. */
    val fan: Int = 0,
    val feed: Int = 100,
    val flow: Int = 100,
    /** -1 = luce non controllabile, 0 = spenta, 1 = accesa. */
    val light: Int = -1,
    val usb: String = "",
    val msg: String = "",
    val ip: String = "",
    val rssi: Int = 0,
    val fw: String = "",
    val fwName: String = "",
) {
    val printing get() = state == "printing"
    val paused get() = state == "paused"
    val active get() = printing || paused
    val idle get() = state == "idle"
    val online get() = state != "offline"
}

@Serializable
data class TempHistory(
    val interval: Int = 2,
    val n: List<Float> = emptyList(),
    val b: List<Float> = emptyList(),
    val nt: List<Float> = emptyList(),
    val bt: List<Float> = emptyList(),
)

@Serializable
data class GcodeFile(val name: String, val size: Long, val t: Long = 0)

@Serializable
data class FileList(val files: List<GcodeFile> = emptyList(), val used: Long = 0, val total: Long = 0)

@Serializable
data class LogChunk(val next: Long = 0, val lines: List<String> = emptyList())

/** Client HTTP verso la XIAO. [base] es. "http://192.168.1.50" */
class NeptuneApi(val base: String) {

    private fun req(path: String) = Request.Builder().url(base.trimEnd('/') + path)

    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        client.newCall(req(path).get().build()).execute().use {
            if (!it.isSuccessful) throw IOException(it.body?.string()?.ifBlank { null } ?: "HTTP ${it.code}")
            it.body!!.string()
        }
    }

    private suspend fun post(path: String, body: RequestBody = FormBody.Builder().build(), slow: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val c = if (slow) slowClient else client
            c.newCall(req(path).post(body).build()).execute().use {
                if (!it.isSuccessful) throw IOException(it.body?.string()?.ifBlank { null } ?: "HTTP ${it.code}")
                it.body?.string() ?: ""
            }
        }

    suspend fun status(): PrinterStatus = json.decodeFromString(get("/api/status"))
    suspend fun files(): FileList = json.decodeFromString(get("/api/files"))
    suspend fun temps(): TempHistory = json.decodeFromString(get("/api/temps"))
    suspend fun log(since: Long): LogChunk = json.decodeFromString(get("/api/log?since=$since"))
    suspend fun print(name: String) = post("/api/print?f=" + Uri.encode(name))
    suspend fun delete(name: String) = post("/api/delete?f=" + Uri.encode(name))
    suspend fun pause() = post("/api/pause")
    suspend fun resume() = post("/api/resume")
    suspend fun cancel() = post("/api/cancel")
    suspend fun emergency() = post("/api/emergency")
    suspend fun command(g: String) = post("/api/cmd", FormBody.Builder().add("g", g).build())
    suspend fun preheat(nozzle: Int, bed: Int) = command("M104 S$nozzle\nM140 S$bed")

    /** Comprime il G-code sul telefono (gzip) e lo carica. onProgress 0..1 */
    suspend fun uploadGcode(cr: ContentResolver, cache: File, uri: Uri, name: String, onProgress: (String, Float) -> Unit) {
        val gz = File(cache, "upload.gcode.gz")
        withContext(Dispatchers.IO) {
            onProgress("Compressione…", 0f)
            val total = querySize(cr, uri)
            var done = 0L
            cr.openInputStream(uri)!!.use { input ->
                GZIPOutputStream(gz.outputStream().buffered(65536), 65536).use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) onProgress("Compressione…", done.toFloat() / total)
                    }
                }
            }
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", name, ProgressBody(gz, "application/gzip".toMediaType()) { onProgress("Invio alla stampante…", it) })
            .build()
        try { post("/api/upload", body, slow = true) } finally { gz.delete() }
    }

    /** Invia il firmware (NeptuneLink.ino.bin) alla pagina /update. */
    suspend fun uploadFirmware(bin: File, onProgress: (Float) -> Unit) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("fw", "NeptuneLink.ino.bin", ProgressBody(bin, "application/octet-stream".toMediaType(), onProgress))
            .build()
        post("/update", body, slow = true)
    }

    companion object {
        val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        val slowClient: OkHttpClient = client.newBuilder()
            .writeTimeout(5, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()

        fun displayName(cr: ContentResolver, uri: Uri): String {
            var n: String? = null
            runCatching {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) n = it.getString(0)
                }
            }
            return (n ?: uri.lastPathSegment?.substringAfterLast('/') ?: "stampa.gcode")
        }

        fun querySize(cr: ContentResolver, uri: Uri): Long {
            var s = -1L
            runCatching {
                cr.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) s = it.getLong(0)
                }
            }
            return s
        }

        /** Stesso nome "pulito" che usa il firmware, per ritrovare il file dopo l'upload. */
        fun safeName(n: String): String {
            var s = n.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".gz")
            s = s.map { if (it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' || it == '_') it else '_' }.joinToString("")
            if (s.length > 60) s = s.takeLast(60)
            return s.ifEmpty { "file.gcode" }
        }
    }
}

private class ProgressBody(val file: File, val type: MediaType, val onProgress: (Float) -> Unit) : RequestBody() {
    override fun contentType() = type
    override fun contentLength() = file.length()
    override fun writeTo(sink: BufferedSink) {
        val total = file.length().coerceAtLeast(1)
        var sent = 0L
        file.source().use { src ->
            val buf = okio.Buffer()
            while (true) {
                val r = src.read(buf, 16384)
                if (r < 0) break
                sink.write(buf, r)
                sent += r
                onProgress(sent.toFloat() / total)
            }
        }
    }
}
