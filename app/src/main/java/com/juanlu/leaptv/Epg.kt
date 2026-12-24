package com.juanlu.leaptv

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Un programa de la guía. Horas en segundos desde 1970. */
data class Programme(val start: Long, val end: Long, val title: String)

/**
 * Guía de programación (EPG): lo que echan ahora y después en cada canal.
 * - TDT: guía oficial de TDTChannels (https://www.tdtchannels.com/epg/TV.json), renovada cada 6 horas.
 * - Cuentas Xtream: lo pide al proveedor al cambiar de canal (get_short_epg), como las apps IPTV.
 */
object Epg {
    private const val TDT_URL = "https://www.tdtchannels.com/epg/TV.json"
    private const val TDT_MAX_AGE = 6 * 3600 * 1000L

    @Volatile private var tdt: Map<String, List<Programme>> = emptyMap()
    private val xtream = HashMap<String, Pair<Long, List<Programme>>>()
    /** Peticiones en marcha (para no pedir dos veces el mismo canal) y como mucho 4 a la vez. */
    private val inFlight = HashSet<String>()
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(4)

    private fun now() = System.currentTimeMillis() / 1000

    /** "La1.TV", "La 1" y "la1" se consideran el mismo canal. */
    private fun norm(s: String) = Xtream.normalize(s).removeSuffix(".tv").replace(Regex("[^a-z0-9]"), "")

    // ---------- TDT ----------

    /** Carga la guía de la TDT (de la copia guardada si es reciente, si no la descarga). Llamar en segundo plano. */
    fun loadTdt(ctx: Context) {
        val file = File(ctx.filesDir, "epg_tv.json")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < TDT_MAX_AGE
        if (!fresh) {
            runCatching {
                val tmp = File(ctx.filesDir, "epg_tv.tmp")
                val conn = (URL(TDT_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 60000
                    setRequestProperty("User-Agent", "LeapTV")
                }
                try {
                    if (conn.responseCode == 200) {
                        conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                        tmp.renameTo(file)
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
        if (!file.exists()) return
        runCatching { file.bufferedReader().use { tdt = parseTdt(JsonReader(it)) } }
    }

    /** Lee la guía guardando solo lo que acaba en el futuro y empieza en las próximas 24 h. */
    private fun parseTdt(r: JsonReader): Map<String, List<Programme>> {
        val out = HashMap<String, List<Programme>>()
        val now = now()
        if (r.peek() != JsonToken.BEGIN_ARRAY) return out
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
            var name = ""
            val events = ArrayList<Programme>()
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "name" -> name = text(r)
                    "events" -> {
                        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
                        r.beginArray()
                        while (r.hasNext()) {
                            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                            var hi = 0L
                            var hf = 0L
                            var t = ""
                            r.beginObject()
                            while (r.hasNext()) {
                                when (r.nextName()) {
                                    "hi" -> hi = text(r).toLongOrNull() ?: 0
                                    "hf" -> hf = text(r).toLongOrNull() ?: 0
                                    "t" -> t = text(r)
                                    else -> r.skipValue()
                                }
                            }
                            r.endObject()
                            if (hf > now && hi < now + 86400 && t.isNotBlank()) events += Programme(hi, hf, t.trim())
                        }
                        r.endArray()
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (name.isNotBlank() && events.isNotEmpty()) out[norm(name)] = events.sortedBy { it.start }
        }
        r.endArray()
        return out
    }

    /** Texto o número de un campo JSON como texto (vacío si es null). */
    private fun text(r: JsonReader): String = when (r.peek()) {
        JsonToken.NULL -> { r.nextNull(); "" }
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
        JsonToken.BOOLEAN -> r.nextBoolean().toString()
        else -> { r.skipValue(); "" }
    }

    // ---------- Cuentas Xtream ----------

    /** Servidor, usuario, contraseña e id de un canal Xtream (…/live/usuario/contraseña/123.m3u8). */
    private fun xtreamParts(ch: Channel): List<String>? {
        val url = ch.streams.firstOrNull() ?: return null
        // Formas de Xtream: servidor/live/usuario/contraseña/id.ext o servidor:puerto/usuario/contraseña/id
        Regex("^(https?://[^/]+(?:/[^/]+)*?)/live/([^/]+)/([^/]+)/(\\d+)(?:\\.\\w+)?$").find(url)?.let { return it.groupValues.drop(1) }
        Regex("^(https?://[^/]+:\\d+)/([^/]+)/([^/]+)/(\\d+)(?:\\.\\w+)?$").find(url)?.let { return it.groupValues.drop(1) }
        return null
    }

    fun isXtream(ch: Channel) = xtreamParts(ch) != null

    /**
     * Pide al proveedor la guía del canal (en segundo plano) y avisa al terminar.
     * Con guía se guarda 15 minutos; sin guía (o si falla la conexión) se vuelve a intentar a los 2 minutos.
     */
    fun fetchXtream(ch: Channel, onReady: () -> Unit) {
        val p = xtreamParts(ch) ?: return
        val key = p[0] + "|" + p[3]
        synchronized(xtream) {
            xtream[key]?.let { (time, list) ->
                val ttl = if (list.isEmpty()) 2 * 60_000L else 15 * 60_000L
                if (System.currentTimeMillis() - time < ttl) return
            }
            if (!inFlight.add(key)) return
        }
        pool.execute {
            // Primero la guía corta; si llega vacía o desfasada, la guía del día del canal
            val list = listOf("get_short_epg&stream_id=${p[3]}&limit=4", "get_simple_data_table&stream_id=${p[3]}")
                .asSequence()
                .map { action -> runCatching { download("${p[0]}/player_api.php?username=${p[1]}&password=${p[2]}&action=$action") }.getOrDefault(emptyList()) }
                .firstOrNull { it.isNotEmpty() } ?: emptyList()
            synchronized(xtream) {
                xtream[key] = System.currentTimeMillis() to list
                inFlight.remove(key)
            }
            if (list.isNotEmpty()) onReady()
        }
    }

    /** Descarga una guía de Xtream y deja los programas que aún no han terminado. */
    private fun download(api: String): List<Programme> {
        val conn = (URL(api).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 20000
            setRequestProperty("User-Agent", ChannelRepository.LIST_USER_AGENT)
        }
        val body = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
        val arr = org.json.JSONObject(body).optJSONArray("epg_listings") ?: org.json.JSONArray()
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Programme(
                o.optString("start_timestamp").toLongOrNull() ?: 0,
                o.optString("stop_timestamp").toLongOrNull() ?: 0,
                decode(o.optString("title")),
            )
        }.filter { it.end > now() && it.title.isNotBlank() }.sortedBy { it.start }
    }

    /** Los títulos de Xtream llegan en base64; si no lo son, se dejan tal cual. */
    private fun decode(s: String): String = runCatching {
        String(android.util.Base64.decode(s, android.util.Base64.DEFAULT), Charsets.UTF_8)
    }.getOrDefault(s).ifBlank { s }

    // ---------- Consulta ----------

    private fun programmes(ch: Channel): List<Programme> {
        xtreamParts(ch)?.let { p -> return synchronized(xtream) { xtream[p[0] + "|" + p[3]] }?.second.orEmpty() }
        val map = tdt
        return map[norm(ch.epg)].takeIf { ch.epg.isNotBlank() } ?: map[norm(ch.name)].orEmpty()
    }

    /** Lo que echan ahora y lo siguiente. */
    fun nowNext(ch: Channel): Pair<Programme?, Programme?> {
        val now = now()
        val list = programmes(ch)
        val i = list.indexOfFirst { it.start <= now && it.end > now }
        if (i < 0) return null to list.firstOrNull { it.start > now }
        return list[i] to list.getOrNull(i + 1)
    }

    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    fun time(s: Long): String = clock.format(Date(s * 1000))
}
