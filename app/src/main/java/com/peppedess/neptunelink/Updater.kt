package com.peppedess.neptunelink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import java.io.IOException

@Serializable
data class GhAsset(val name: String, @SerialName("browser_download_url") val url: String, val size: Long = 0)

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tag: String,
    @SerialName("html_url") val page: String = "",
    val assets: List<GhAsset> = emptyList(),
) {
    val version get() = tag.removePrefix("v")
    val firmware get() = assets.firstOrNull { it.name == "NeptuneLink.ino.bin" }
    val apk get() = assets.firstOrNull { it.name.endsWith(".apk") }
}

/** Aggiornamenti da GitHub Releases (firmware della XIAO e app). */
object Updater {

    suspend fun latest(): GhRelease = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        NeptuneApi.slowClient.newCall(req).execute().use {
            if (!it.isSuccessful) throw IOException("GitHub: HTTP ${it.code}")
            json.decodeFromString<GhRelease>(it.body!!.string())
        }
    }

    suspend fun download(url: String, dest: File, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        NeptuneApi.slowClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Download: HTTP ${r.code}")
            val body = r.body!!
            val total = body.contentLength().coerceAtLeast(1)
            var done = 0L
            body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(32768)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        onProgress(done.toFloat() / total)
                    }
                }
            }
        }
        dest
    }

    /** true se [remote] è più recente di [local] (versioni tipo 1.0.42). */
    fun newer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
