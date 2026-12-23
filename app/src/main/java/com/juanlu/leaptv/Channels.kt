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
    /** Identificador del canal en la guía de programación (epg_id de TDTChannels o tvg-id). */
    val epg: String = "",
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
    /** Resultado de descargar una lista: el texto, o el motivo del fallo para enseñárselo al usuario. */
    class Download(val text: String?, val error: String?)

    /** Identificación de reproductor estándar: muchos proveedores IPTV rechazan clientes desconocidos. */
    const val LIST_USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"

    fun fetchM3U(url: String): String? = downloadList(url).text

    /** Respuesta HTTP simple: código y texto (si llegó con 200). */
    private class Http(val code: Int, val text: String?)

    /** GET siguiendo redirecciones, también de http a https. Lanza excepción si no hay conexión. */
    private fun httpGet(start: String): Http {
        var url = start
        repeat(6) {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", LIST_USER_AGENT)
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location") ?: return Http(code, null)
                    url = URL(URL(url), next).toString()
                    return@repeat
                }
                if (code != 200) return Http(code, null)
                return Http(200, conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }
        return Http(310, null)
    }

    private fun describe(code: Int): String = "El servidor respondió $code" + when (code) {
        401, 403 -> " (acceso denegado: cuenta caducada o bloqueada para esta conexión)"
        404 -> " (enlace no encontrado)"
        310 -> " (demasiadas redirecciones)"
        in 500..599 -> " (error del proveedor)"
        else -> ""
    }

    /**
     * Descarga una lista. Si es un enlace Xtream (get.php con usuario y contraseña) y el proveedor
     * no deja descargar la lista completa, carga los canales por la API de Xtream (player_api.php),
     * que es la que usan las apps IPTV habituales.
     */
    fun downloadList(start: String): Download {
        try {
            val first = httpGet(start)
            if (first.text != null && first.text.contains("#EXTINF")) return Download(first.text, null)
            val firstError = when {
                first.text == null -> describe(first.code)
                first.text.isBlank() -> "La lista llegó vacía"
                else -> "El enlace no devuelve una lista M3U"
            }
            val xtream = xtreamParts(start) ?: return Download(null, firstError)
            val api = xtreamM3U(xtream.first, xtream.second, xtream.third)
            return if (api.text != null) api else Download(null, "Lista: $firstError. API Xtream: ${api.error}")
        } catch (e: java.net.SocketTimeoutException) {
            return Download(null, "Tiempo de espera agotado: el servidor tarda demasiado")
        } catch (e: java.net.UnknownHostException) {
            return Download(null, "No se encuentra el servidor (revisa el enlace o la conexión)")
        } catch (e: javax.net.ssl.SSLException) {
            return Download(null, "Error de seguridad (certificado) del servidor")
        } catch (e: Exception) {
            return Download(null, "Error de conexión: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    /** Servidor, usuario y contraseña de un enlace get.php de Xtream, o null si no lo es. */
    fun xtreamParts(url: String): Triple<String, String, String>? {
        val u = runCatching { URL(url) }.getOrNull() ?: return null
        if (!u.path.endsWith("get.php")) return null
        val query = (u.query ?: return null).split('&').associate {
            val kv = it.split('=', limit = 2)
            java.net.URLDecoder.decode(kv[0], "UTF-8") to java.net.URLDecoder.decode(kv.getOrElse(1) { "" }, "UTF-8")
        }
        val user = query["username"]?.takeIf { it.isNotBlank() } ?: return null
        val pass = query["password"]?.takeIf { it.isNotBlank() } ?: return null
        val port = if (u.port > 0) ":" + u.port else ""
        val base = u.path.removeSuffix("get.php").trimEnd('/')
        return Triple("${u.protocol}://${u.host}$port$base", user, pass)
    }

    /** Carga los canales en directo por la API de Xtream y los convierte en texto M3U. */
    private fun xtreamM3U(server: String, user: String, pass: String): Download {
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        val api = "$server/player_api.php?username=${enc(user)}&password=${enc(pass)}"

        val login = httpGet(api)
        val info = login.text?.let { runCatching { JSONObject(it).optJSONObject("user_info") }.getOrNull() }
            ?: return Download(null, if (login.text == null) describe(login.code) else "respuesta no válida")
        if (info.optInt("auth", 0) != 1) return Download(null, "usuario o contraseña incorrectos")
        val status = info.optString("status", "Active")
        if (!status.equals("Active", ignoreCase = true)) return Download(null, "la cuenta está en estado \"$status\"")
        val formats = info.optJSONArray("allowed_output_formats")?.toString().orEmpty()
        val ext = if (formats.isEmpty() || formats.contains("m3u8")) "m3u8" else "ts"

        val categories = HashMap<String, String>()
        httpGet("$api&action=get_live_categories").text?.let { text ->
            runCatching {
                val arr = JSONArray(text)
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONObject(i)
                    categories[c.optString("category_id")] = c.optString("category_name")
                }
            }
        }

        val streams = httpGet("$api&action=get_live_streams")
        val arr = streams.text?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: return Download(null, if (streams.text == null) describe(streams.code) else "no se pudieron leer los canales")
        if (arr.length() == 0) return Download(null, "la cuenta no tiene canales en directo")

        val clean = { s: String -> s.replace('"', '\'').replace('\n', ' ').replace(',', ' ') }
        val sb = StringBuilder("#EXTM3U\n")
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            val id = s.opt("stream_id")?.toString() ?: continue
            val name = s.optString("name").replace('\n', ' ').replace(',', ' ').ifBlank { "Canal $id" }
            val group = categories[s.optString("category_id")]?.ifBlank { null } ?: "IPTV"
            sb.append("#EXTINF:-1 tvg-logo=\"").append(clean(s.optString("stream_icon")))
                .append("\" group-title=\"").append(clean(group)).append("\",").append(name).append('\n')
            sb.append(server).append("/live/").append(enc(user)).append('/').append(enc(pass))
                .append('/').append(id).append('.').append(ext).append('\n')
        }
        return Download(sb.toString(), null)
    }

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
            epg = o.optString("epg_id"),
        )
    }
}
