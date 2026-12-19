package com.juanlu.leaptv

import org.json.JSONObject
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Una versión publicada en GitHub Releases. */
data class Release(val version: String, val apkName: String, val apkUrl: String, val pageUrl: String)

/** Busca y descarga actualizaciones desde las releases públicas de GitHub. */
object Updates {
    private const val LATEST = "https://api.github.com/repos/juanludetoledo/LeapTV/releases/latest"
    const val RELEASES_PAGE = "https://github.com/juanludetoledo/LeapTV/releases/latest"

    /** Última release publicada, o null si no hay conexión o no tiene APK. */
    fun latest(): Release? = runCatching {
        val conn = (URL(LATEST).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "LeapTV")
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            // La etiqueta es "v1.2.1-16": la versión es lo que va entre la v y el guion
            val version = json.getString("tag_name").removePrefix("v").substringBefore('-')
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.getString("name")
                if (name.endsWith(".apk")) {
                    return@runCatching Release(version, name, a.getString("browser_download_url"), json.optString("html_url", RELEASES_PAGE))
                }
            }
            null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** true si [remote] es más nueva que [local] (compara 1.2.1 con 1.2.10 por números, no por texto). */
    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val l = local.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Descarga el APK y lo escribe en [out] (el archivo que el usuario eligió, por ejemplo en el USB). */
    fun download(url: String, out: OutputStream, onProgress: (Int) -> Unit) {
        var current = url
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "LeapTV")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    current = URL(URL(current), conn.getHeaderField("Location")).toString()
                    return@repeat
                }
                if (code != 200) throw java.io.IOException("El servidor respondió $code")
                val total = conn.contentLengthLong
                var done = 0L
                var lastPercent = -1
                conn.inputStream.use { input ->
                    out.use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val p = (done * 100 / total).toInt()
                                if (p != lastPercent) { lastPercent = p; onProgress(p) }
                            }
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        throw java.io.IOException("Demasiadas redirecciones")
    }
}
