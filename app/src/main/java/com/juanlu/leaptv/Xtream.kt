package com.juanlu.leaptv

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer

/** Una cuenta Xtream guardada en Listas IPTV. */
data class XtreamAccount(val name: String, val server: String, val user: String, val pass: String) {
    val key: String get() = "$server|$user"

    fun api(action: String, extra: String = ""): String =
        "$server/player_api.php?username=${Uri.encode(user)}&password=${Uri.encode(pass)}&action=$action$extra"

    fun movieUrl(id: String, ext: String) = "$server/movie/${Uri.encode(user)}/${Uri.encode(pass)}/$id.${ext.ifBlank { "mp4" }}"
    fun episodeUrl(id: String, ext: String) = "$server/series/${Uri.encode(user)}/${Uri.encode(pass)}/$id.${ext.ifBlank { "mp4" }}"
}

/** Película o serie del videoclub. Si [url] no es null, se reproduce directamente (Seguir viendo). */
data class VodItem(
    val id: String,
    val name: String,
    val poster: String,
    val category: String,
    val rating: String,
    val ext: String,
    val isSeries: Boolean,
    val url: String? = null,
    /** Cuándo se añadió (segundos desde 1970); 0 si el proveedor no lo dice. */
    val added: Long = 0,
) {
    /** Nombre sin tildes y en minúsculas, para buscar rápido. */
    val search: String = Xtream.normalize(name)
}

data class Episode(val id: String, val season: Int, val number: Int, val title: String, val image: String, val duration: String, val ext: String)

data class MovieInfo(val plot: String, val genre: String, val year: String, val duration: String, val cover: String)

/** Acceso a películas y series por la API de Xtream (la misma que usan las apps IPTV habituales). */
object Xtream {
    /** Cuentas Xtream entre las listas guardadas (los enlaces get.php con usuario y contraseña). */
    fun accounts(ctx: Context): List<XtreamAccount> =
        ctx.getSharedPreferences("leaptv", Context.MODE_PRIVATE).getString("user_m3u", null).orEmpty().lines()
            .mapNotNull { line ->
                val parts = line.split("\t", limit = 2)
                val url = (if (parts.size == 2) parts[1] else parts[0]).trim()
                val x = ChannelRepository.xtreamParts(url) ?: return@mapNotNull null
                val name = (if (parts.size == 2) parts[0].trim() else "").ifBlank { Uri.parse(x.first).host ?: "IPTV" }
                XtreamAccount(name, x.first, x.second, x.third)
            }
            .distinctBy { it.key }

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    // Lo ya descargado se guarda un rato en memoria para no repetir la descarga al volver.
    private class Cached(val time: Long, val data: Any)
    private val cache = HashMap<String, Cached>()

    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String, load: () -> T): T {
        val hit = synchronized(cache) { cache[key] }
        if (hit != null && System.currentTimeMillis() - hit.time < 30 * 60_000L) return hit.data as T
        val data = load()
        // Una lista vacía suele ser un fallo de conexión: no se guarda, para volver a pedirla la próxima vez
        if (data != null && !(data is Collection<*> && data.isEmpty())) synchronized(cache) { cache[key] = Cached(System.currentTimeMillis(), data as Any) }
        return data
    }

    fun movieCategories(a: XtreamAccount) = cached("mc" + a.key) { categories(a, "get_vod_categories") }
    fun seriesCategories(a: XtreamAccount) = cached("sc" + a.key) { categories(a, "get_series_categories") }

    fun movies(a: XtreamAccount): List<VodItem> = cached("m" + a.key) {
        val arr = JSONArray(get(a.api("get_vod_streams")))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            VodItem(o.str("stream_id"), o.str("name").ifBlank { "Película" }, o.str("stream_icon"),
                o.str("category_id"), o.str("rating"), o.str("container_extension"), isSeries = false,
                added = o.str("added").toLongOrNull() ?: 0)
        }.filter { it.id.isNotBlank() }
    }

    fun series(a: XtreamAccount): List<VodItem> = cached("s" + a.key) {
        val arr = JSONArray(get(a.api("get_series")))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            VodItem(o.str("series_id"), o.str("name").ifBlank { "Serie" }, o.str("cover"),
                o.str("category_id"), o.str("rating"), "", isSeries = true,
                added = o.str("last_modified").toLongOrNull() ?: 0)
        }.filter { it.id.isNotBlank() }
    }

    /** Episodios de una serie agrupados por temporada (1, 2, 3…). */
    fun episodes(a: XtreamAccount, seriesId: String): Map<Int, List<Episode>> {
        val root = JSONObject(get(a.api("get_series_info", "&series_id=" + Uri.encode(seriesId))))
        val result = sortedMapOf<Int, MutableList<Episode>>()
        fun add(o: JSONObject, seasonKey: Int) {
            val info = o.optJSONObject("info")
            val season = o.optString("season").toIntOrNull() ?: seasonKey
            val ep = Episode(
                id = o.str("id"),
                season = season,
                number = o.optString("episode_num").toIntOrNull() ?: 0,
                title = o.str("title"),
                image = info?.str("movie_image").orEmpty(),
                duration = info?.str("duration").orEmpty(),
                ext = o.str("container_extension"),
            )
            if (ep.id.isNotBlank()) result.getOrPut(season) { mutableListOf() }.add(ep)
        }
        // Según el proveedor, "episodes" llega como objeto por temporada o como lista
        when (val eps = root.opt("episodes")) {
            is JSONObject -> eps.keys().forEach { k ->
                val list = eps.optJSONArray(k) ?: return@forEach
                for (i in 0 until list.length()) add(list.getJSONObject(i), k.toIntOrNull() ?: 1)
            }
            is JSONArray -> for (i in 0 until eps.length()) {
                when (val item = eps.get(i)) {
                    is JSONArray -> for (j in 0 until item.length()) add(item.getJSONObject(j), i + 1)
                    is JSONObject -> add(item, 1)
                }
            }
        }
        return result.mapValues { (_, v) -> v.sortedBy { it.number } }
    }

    fun movieInfo(a: XtreamAccount, id: String): MovieInfo? = runCatching {
        val info = JSONObject(get(a.api("get_vod_info", "&vod_id=" + Uri.encode(id)))).optJSONObject("info") ?: return null
        MovieInfo(
            plot = info.str("plot").ifBlank { info.str("description") },
            genre = info.str("genre"),
            year = info.str("releasedate").take(4).ifBlank { info.str("year") },
            duration = info.str("duration"),
            cover = info.str("cover_big").ifBlank { info.str("movie_image") },
        )
    }.getOrNull()

    /** Categorías del proveedor. Con 4G la petición a veces falla: se intenta hasta 3 veces. */
    private fun categories(a: XtreamAccount, action: String): List<Pair<String, String>> {
        repeat(3) { attempt ->
            val list = runCatching {
                val arr = JSONArray(get(a.api(action)))
                List(arr.length()) { i -> arr.getJSONObject(i).let { it.str("category_id") to it.str("category_name") } }
                    .filter { it.first.isNotBlank() && it.second.isNotBlank() }
            }.getOrNull()
            if (!list.isNullOrEmpty()) return list
            Thread.sleep(1000L * (attempt + 1))
        }
        return emptyList()
    }

    /** GET con identificación de reproductor estándar, siguiendo redirecciones (también http → https). */
    private fun get(start: String): String {
        var url = start
        repeat(6) {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 90000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", ChannelRepository.LIST_USER_AGENT)
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    url = URL(URL(url), conn.getHeaderField("Location")).toString()
                    return@repeat
                }
                if (code != 200) throw java.io.IOException("El servidor respondió $code")
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
        throw java.io.IOException("Demasiadas redirecciones")
    }

    /** Texto de un campo JSON: vacío si no está o es null (la API mezcla números y textos). */
    private fun JSONObject.str(k: String): String = if (!has(k) || isNull(k)) "" else optString(k).trim()
}

/** Películas y series favoritas, por cuenta. */
object VodFavorites {
    private const val KEY = "vod_fav"
    fun load(ctx: Context): MutableSet<String> =
        HashSet(ctx.getSharedPreferences("leaptv", Context.MODE_PRIVATE).getStringSet(KEY, emptySet()) ?: emptySet())
    fun save(ctx: Context, set: Set<String>) =
        ctx.getSharedPreferences("leaptv", Context.MODE_PRIVATE).edit().putStringSet(KEY, HashSet(set)).apply()
    fun key(a: XtreamAccount, i: VodItem) = a.key + "|" + (if (i.isSeries) "s" else "m") + "|" + i.id
}

/** "Seguir viendo": por dónde se quedó cada película o episodio. */
object VodProgress {
    data class Entry(val url: String, val title: String, val poster: String, val position: Long, val duration: Long)

    private const val KEY = "vod_progress"

    fun all(ctx: Context): List<Entry> = runCatching {
        val arr = JSONArray(prefs(ctx).getString(KEY, "[]"))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Entry(o.getString("u"), o.optString("t"), o.optString("p"), o.optLong("pos"), o.optLong("dur"))
        }
    }.getOrDefault(emptyList())

    fun get(ctx: Context, url: String): Entry? = all(ctx).firstOrNull { it.url == url }

    fun save(ctx: Context, e: Entry) {
        val list = (listOf(e) + all(ctx).filter { it.url != e.url }).take(40)
        write(ctx, list)
    }

    fun remove(ctx: Context, url: String) = write(ctx, all(ctx).filter { it.url != url })

    private fun write(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("u", it.url).put("t", it.title).put("p", it.poster).put("pos", it.position).put("dur", it.duration)) }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("leaptv", Context.MODE_PRIVATE)

    fun format(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
