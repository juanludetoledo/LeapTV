package com.juanlu.leaptv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Un canal de TV. [streams] son las URLs m3u8 que se reproducen en nativo. */
data class Channel(
    val name: String,
    val logo: String,
    val web: String,
    val streams: List<String>,
    val referer: String?,
) {
    val isNative: Boolean get() = streams.isNotEmpty()
    val key: String get() = name.lowercase()
}

data class Category(val name: String, val channels: List<Channel>)

object ChannelRepository {

    const val ONLINE_URL = "https://www.tdtchannels.com/lists/tv.json"
    const val FAVORITES = "★ Favoritos"
    private const val CACHE_FILE = "channels_cache.json"

    /** Atresmedia no está en TDTChannels: solo se puede abrir su directo oficial. */
    private val atresmedia = listOf(
        "Antena 3" to "antena3", "laSexta" to "lasexta", "Neox" to "neox",
        "Nova" to "nova", "Mega" to "mega", "Atreseries" to "atreseries",
    )

    /** Lista guardada (la última descargada) o, si no hay, la que va dentro del APK. */
    fun loadLocal(context: Context): List<Category> {
        val cache = File(context.filesDir, CACHE_FILE)
        if (cache.exists()) {
            runCatching { parse(cache.readText()) }.getOrNull()?.let { if (it.isNotEmpty()) return it }
        }
        val bundled = context.assets.open("channels.json").bufferedReader().use { it.readText() }
        return parse(bundled)
    }

    /** Descarga la lista actualizada de TDTChannels. Devuelve null si falla. */
    fun fetchOnline(context: Context): List<Category>? = runCatching {
        val conn = (URL(ONLINE_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            setRequestProperty("User-Agent", "LeapTV/1.0 (Android)")
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val cats = parse(text)
            if (cats.sumOf { it.channels.size } < 20) return@runCatching null
            File(context.filesDir, CACHE_FILE).writeText(text)
            cats
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** Emisiones de radio públicas de RTVE. */
    fun radio(): Category = Category("Radio", listOf(
        Channel("RNE para todos", "", "", listOf("https://rtvelivestream.rtve.es/rtvesec/rne/rne_para_todos_main.m3u8"), null),
    ))

    /** Descarga una lista M3U que el usuario pega (de su propio proveedor). Devuelve null si falla. */
    fun fetchM3U(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 20000
            setRequestProperty("User-Agent", "LeapTV/1.0 (Android)")
        }
        try {
            if (conn.responseCode != 200) null else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /**
     * Lee una lista M3U estándar. Los canales con el mismo nombre y grupo se unen en uno solo:
     * cada URL pasa a ser una fuente alternativa del mismo canal.
     */
    fun parseM3U(text: String): List<Category> {
        val groups = LinkedHashMap<String, MutableList<Channel>>()
        val positions = HashMap<String, Int>()
        var pending: Triple<String, String, String>? = null
        val logoRe = Regex("tvg-logo=\"([^\"]*)\"")
        val groupRe = Regex("group-title=\"([^\"]*)\"")
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                val name = line.substringAfterLast(',').trim().ifBlank { "Canal" }
                val logo = logoRe.find(line)?.groupValues?.get(1).orEmpty()
                val group = groupRe.find(line)?.groupValues?.get(1)?.ifBlank { null } ?: "Mi lista"
                pending = Triple(name, logo, group)
                continue
            }
            val p = pending
            if (p != null && line.startsWith("http")) {
                pending = null
                val list = groups.getOrPut(p.third) { mutableListOf() }
                val key = p.third + "\u0000" + p.first.lowercase().filter { it.isLetterOrDigit() }
                val idx = positions[key]
                if (idx != null) {
                    val old = list[idx]
                    if (line !in old.streams) list[idx] = old.copy(streams = old.streams + line)
                } else {
                    positions[key] = list.size
                    list.add(Channel(p.first, p.second, "", listOf(line), null))
                }
            }
        }
        return groups.map { Category(it.key, it.value) }
    }

    fun parse(json: String): List<Category> {
        val root = JSONObject(json)
        val countries = root.optJSONArray("countries") ?: JSONArray()
        var spain: JSONObject? = null
        for (i in 0 until countries.length()) {
            val c = countries.getJSONObject(i)
            val n = c.optString("name").lowercase()
            if (n == "spain" || n == "españa" || n == "espana") { spain = c; break }
        }
        if (spain == null && countries.length() > 0) spain = countries.getJSONObject(0)
        val ambits = spain?.optJSONArray("ambits") ?: return emptyList()

        val result = mutableListOf<Category>()
        for (i in 0 until ambits.length()) {
            val a = ambits.getJSONObject(i)
            val name = a.optString("name").ifBlank { "Otros" }
            val chans = a.optJSONArray("channels") ?: continue
            val general = isGeneral(name)
            val list = mutableListOf<Channel>()
            for (j in 0 until chans.length()) {
                val ch = parseChannel(chans.getJSONObject(j)) ?: continue
                // Nativos siempre; en Generalistas también las privadas (abren su web oficial)
                if (ch.isNative || (general && ch.web.isNotBlank())) list += ch
            }
            if (general) {
                for ((n, slug) in atresmedia) {
                    if (list.none { it.key == n.lowercase() }) {
                        list += Channel(n, "", "https://www.atresplayer.com/directos/$slug/", emptyList(), null)
                    }
                }
                result += Category(name, sortGeneral(list))
            } else if (list.isNotEmpty()) {
                result += Category(name, list)
            }
        }
        return result
    }

    private fun isGeneral(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("general") || n.contains("nacional")
    }

    /** Orden del mando de la TDT; el resto de canales va detrás en su orden original. */
    private val tdtOrder = listOf(
        "la 1", "la 2", "antena 3", "cuatro", "telecinco", "lasexta", "fdf", "neox", "nova",
        "mega", "atreseries", "energy", "divinity", "be mad", "trece", "dmax", "dkiss", "ten", "veo7",
    )

    private fun sortGeneral(list: List<Channel>): List<Channel> = list.withIndex().sortedBy { (idx, ch) ->
        val i = tdtOrder.indexOf(ch.key); if (i < 0) 1000 + idx else i
    }.map { it.value }

    private fun parseChannel(o: JSONObject): Channel? {
        val name = o.optString("name").trim()
        if (name.isEmpty()) return null
        val options = o.optJSONArray("options") ?: JSONArray()
        val clean = mutableListOf<String>()
        val withPlaceholders = mutableListOf<String>()
        for (k in 0 until options.length()) {
            val op = options.optJSONObject(k) ?: continue
            val url = op.optString("url")
            val fmt = op.optString("format").lowercase()
            if (!url.startsWith("http")) continue
            if (fmt != "m3u8" && !url.contains(".m3u8")) continue
            // Enlaces con marcadores tipo [IP] los dejamos como último recurso
            if (url.contains('[')) withPlaceholders += url else clean += url
        }
        return Channel(
            name = name,
            logo = o.optString("logo"),
            web = o.optString("web"),
            streams = clean + withPlaceholders,
            referer = o.optString("referer").takeIf { it.startsWith("http") },
        )
    }
}
