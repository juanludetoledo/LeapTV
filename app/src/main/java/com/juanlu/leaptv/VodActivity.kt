package com.juanlu.leaptv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load

/** Imagen con forma de carátula (alto = ancho × 1,5). */
class PosterImageView(ctx: Context) : AppCompatImageView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w * 3 / 2)
    }
}

/** Videoclub: películas y series de las cuentas Xtream del usuario. */
class VodActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var accounts: List<XtreamAccount>
    private var accountIndex = 0
    private val account get() = accounts[accountIndex]

    private var seriesTab = false
    private var category: String? = null          // null = Todas
    private var query = ""
    private var movies: List<VodItem>? = null
    private var series: List<VodItem>? = null
    private var movieCats: List<Pair<String, String>> = emptyList()
    private var seriesCats: List<Pair<String, String>> = emptyList()

    // Serie abierta: sus temporadas y episodios
    private var openSeries: VodItem? = null
    private var seasons: Map<Int, List<Episode>> = emptyMap()
    private var season = 0

    private lateinit var tabMovies: TextView
    private lateinit var tabSeries: TextView
    private lateinit var accountChip: TextView
    private lateinit var searchBox: EditText
    private lateinit var chipRow: LinearLayout
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var heading: TextView
    private lateinit var list: RecyclerView
    private lateinit var loading: ProgressBar
    private lateinit var emptyView: TextView
    private lateinit var grid: GridLayoutManager
    private val posterAdapter = PosterAdapter()
    private val episodeAdapter = EpisodeAdapter()

    private val searchLater = Runnable { refresh() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun px(res: Int) = resources.getDimension(res)
    private fun color(id: Int) = ContextCompat.getColor(this, id)

    private val CONTINUE = "\u0000continuar"
    private val NEWEST = "\u0000novedades"
    private val FAVS = "\u0000favoritas"

    /** Orden de la cuadrícula: 0 = más recientes, 1 = A–Z, 2 = mejor nota. */
    private var sortMode = 0
    private lateinit var sortChip: TextView
    private lateinit var sidebar: RecyclerView
    private val sideAdapter = SideAdapter()
    /** Pantalla ancha (coche o tablet en horizontal): categorías en columna a la izquierda. */
    private var wide = false
    private var favs: MutableSet<String> = HashSet()

    /** Una entrada de la lista de categorías. tag null = Todas. count < 0 = sin contador. */
    private class Entry(val tag: String?, val label: String, val icon: Int?, val count: Int)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accounts = Xtream.accounts(this)
        if (accounts.isEmpty()) {
            Toast.makeText(this, R.string.vod_no_account, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        favs = VodFavorites.load(this)
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    openSeries != null -> closeSeries()
                    query.isNotEmpty() -> searchBox.setText("")
                    else -> finish()
                }
            }
        })
        selectTab(series = false)
    }

    override fun onResume() {
        super.onResume()
        // Al volver del reproductor, Seguir viendo puede haber cambiado
        if (::list.isInitialized && openSeries == null) refresh()
    }

    // Al girar la pantalla se rehace (las listas siguen en memoria, así que es rápido)
    // Solo se rehace la pantalla al girarla o cambiar de tamaño; el teclado del buscador u otros avisos no la tocan
    private var lastShape = ""

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val shape = "${newConfig.screenWidthDp}x${newConfig.screenHeightDp}"
        if (shape != lastShape) recreate()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- Interfaz ----------

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.bg))
            fitsSystemWindows = true
            setPadding(dp(14), dp(10), dp(14), 0)
        }

        // Fila 1: volver a la TV, título y cuenta
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(chip(getString(R.string.vod_back_tv), R.drawable.ic_prev) { finish() })
        top.addView(TextView(this).apply {
            text = getString(R.string.vod_title)
            setTextColor(color(R.color.accent))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.app_title))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), 0, dp(14), 0)
        })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        accountChip = chip(account.name, R.drawable.ic_tv) { switchAccount() }
        accountChip.visibility = if (accounts.size > 1) View.VISIBLE else View.GONE
        top.addView(accountChip)
        root.addView(top)

        // Fila 2: pestañas y buscador
        val second = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }
        tabMovies = chip(getString(R.string.vod_movies), R.drawable.ic_movie) { selectTab(series = false) }
        tabSeries = chip(getString(R.string.vod_series), R.drawable.ic_tv) { selectTab(series = true) }
        second.addView(tabMovies)
        second.addView(tabSeries)
        searchBox = EditText(this).apply {
            hint = getString(R.string.vod_search)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(color(R.color.text))
            setHintTextColor(color(R.color.text_dim))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.chip_text))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            compoundDrawableTintList = ColorStateList.valueOf(color(R.color.text_dim))
            background = GradientDrawable().apply { setColor(color(R.color.row)); cornerRadius = dp(28).toFloat() }
            setPadding(dp(18), dp(10), dp(18), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = Xtream.normalize(s?.toString().orEmpty().trim())
                    handler.removeCallbacks(searchLater)
                    handler.postDelayed(searchLater, 300)
                }
            })
            setOnEditorActionListener { v, _, _ ->
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                true
            }
        }
        second.addView(searchBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        sortChip = chip(sortLabel(), R.drawable.ic_tune) { cycleSort() }
        second.addView(sortChip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        root.addView(second)

        // Fila 3: categorías (o temporadas, con una serie abierta)
        chipRow = LinearLayout(this).apply { setPadding(0, dp(4), 0, dp(8)) }
        chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        root.addView(chipScroll)

        heading = TextView(this).apply {
            setTextColor(color(R.color.text))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_title))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(2), dp(4), dp(8))
            visibility = View.GONE
        }
        root.addView(heading)

        // Contenido: cuadrícula de carátulas o lista de episodios
        val content = FrameLayout(this)
        val cfg = resources.configuration
        lastShape = "${cfg.screenWidthDp}x${cfg.screenHeightDp}"
        wide = cfg.screenWidthDp > cfg.screenHeightDp && cfg.screenWidthDp >= 600
        val sideDp = if (cfg.smallestScreenWidthDp >= 720) 330 else 250
        val widthDp = cfg.screenWidthDp - (if (wide) sideDp + 12 else 0)
        val posterDp = if (resources.configuration.smallestScreenWidthDp >= 720) 190 else 120
        grid = GridLayoutManager(this, (widthDp / posterDp).coerceIn(2, 9))
        list = RecyclerView(this).apply {
            layoutManager = grid
            adapter = posterAdapter
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
            setHasFixedSize(true)
        }
        content.addView(list, FrameLayout.LayoutParams(-1, -1))
        loading = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(color(R.color.accent))
        }
        content.addView(loading, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        emptyView = TextView(this).apply {
            setTextColor(color(R.color.text_dim))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_text))
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        content.addView(emptyView, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val body = LinearLayout(this)
        sidebar = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@VodActivity)
            adapter = sideAdapter
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(24))
            visibility = if (wide) View.VISIBLE else View.GONE
        }
        body.addView(sidebar, LinearLayout.LayoutParams(dp(sideDp), -1).apply { marginEnd = dp(12) })
        body.addView(content, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    /** Pastilla tocable con icono, igual que en la pantalla principal. */
    private fun chip(text: String, icon: Int?, onTap: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColorStateList(this@VodActivity, R.color.chip_text))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.chip_text))
        setTypeface(typeface, Typeface.BOLD)
        background = ContextCompat.getDrawable(this@VodActivity, R.drawable.bg_chip)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(10))
        if (icon != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = dp(8)
            compoundDrawableTintList = ContextCompat.getColorStateList(this@VodActivity, R.color.chip_text)
        }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }
        setOnClickListener { onTap() }
    }

    // ---------- Pestañas, cuentas y categorías ----------

    private fun selectTab(series: Boolean) {
        seriesTab = series
        tabMovies.isSelected = !series
        tabSeries.isSelected = series
        if (openSeries != null) closeSeries(refreshList = false)
        // Se abre en Seguir viendo si hay algo a medias; si no, en Novedades
        category = if (!series && VodProgress.all(this).isNotEmpty()) CONTINUE else NEWEST
        load()
    }

    private fun switchAccount() {
        accountIndex = (accountIndex + 1) % accounts.size
        accountChip.text = account.name
        movies = null
        series = null
        if (openSeries != null) closeSeries(refreshList = false)
        load()
    }

    /** Descarga la lista de la pestaña actual (solo la primera vez) y la muestra. */
    private fun load() {
        val alreadyLoaded = if (seriesTab) series != null else movies != null
        if (alreadyLoaded) { showCategories(); refresh(); return }
        val acc = account
        val forSeries = seriesTab
        showLoading(true)
        Thread {
            val result = runCatching {
                if (forSeries) Xtream.seriesCategories(acc) to Xtream.series(acc)
                else Xtream.movieCategories(acc) to Xtream.movies(acc)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || acc != account) return@runOnUiThread
                showLoading(false)
                result.onSuccess { (cats, items) ->
                    if (forSeries) { seriesCats = cats; series = items } else { movieCats = cats; movies = items }
                    if (forSeries == seriesTab) { showCategories(); refresh() }
                    if (cats.isEmpty()) retryCategories(acc, forSeries)
                }
                result.onFailure {
                    if (forSeries == seriesTab) showEmpty(getString(R.string.vod_load_error, it.message ?: ""))
                }
            }
        }.start()
    }

    /** Seguir viendo, Novedades, Favoritas, Todas y después las del proveedor (estrenos primero), con su número. */
    private fun categoryEntries(): List<Entry> {
        val cats = if (seriesTab) seriesCats else movieCats
        val items = (if (seriesTab) series else movies).orEmpty()
        val counts = items.groupingBy { it.category }.eachCount()
        val out = mutableListOf<Entry>()
        val progress = VodProgress.all(this).size
        if (!seriesTab && progress > 0) out += Entry(CONTINUE, getString(R.string.vod_continue), R.drawable.ic_timer, progress)
        out += Entry(NEWEST, getString(R.string.vod_new), R.drawable.ic_star, -1)
        out += Entry(FAVS, getString(R.string.vod_favs), R.drawable.ic_heart, items.count { favs.contains(VodFavorites.key(account, it)) })
        out += Entry(null, getString(R.string.vod_all), null, items.size)
        val first = listOf("estreno", "novedad", "nuevo", "premiere", "new release", "cine")
        val (top, rest) = cats.filter { (counts[it.first] ?: 0) > 0 }.partition { c ->
            val n = Xtream.normalize(c.second)
            first.any { n.contains(it) }
        }
        (top + rest).forEach { (id, name) -> out += Entry(id, name, null, counts[id] ?: 0) }
        return out
    }

    /** Si las categorías no llegaron, se vuelven a pedir a los pocos segundos sin molestar. */
    private fun retryCategories(acc: XtreamAccount, forSeries: Boolean) {
        handler.postDelayed({
            Thread {
                val cats = if (forSeries) Xtream.seriesCategories(acc) else Xtream.movieCategories(acc)
                runOnUiThread {
                    if (isFinishing || isDestroyed || acc != account || cats.isEmpty()) return@runOnUiThread
                    if (forSeries) seriesCats = cats else movieCats = cats
                    if (forSeries == seriesTab && openSeries == null) showCategories()
                }
            }.start()
        }, 5000)
    }

    private fun showCategories() {
        val entries = categoryEntries()
        if (wide) {
            chipScroll.visibility = View.GONE
            sideAdapter.items = entries
        } else {
            chipScroll.visibility = View.VISIBLE
            chipRow.removeAllViews()
            entries.forEach { e ->
                chipRow.addView(chip(e.label, e.icon) { pickCategory(e.tag) }.apply { tag = e.tag ?: "" })
            }
        }
        markChips()
    }

    private fun pickCategory(id: String?) {
        if (openSeries != null) closeSeries(refreshList = false)
        if (query.isNotEmpty()) searchBox.setText("")
        category = id
        markChips()
        refresh()
        list.scrollToPosition(0)
    }

    private fun markChips() {
        for (i in 0 until chipRow.childCount) {
            val v = chipRow.getChildAt(i)
            v.isSelected = (v.tag as? String).let { if (it.isNullOrEmpty()) category == null else it == category }
        }
        sideAdapter.notifyDataSetChanged()
    }

    private fun sortLabel() = getString(
        when (sortMode) { 1 -> R.string.vod_sort_az; 2 -> R.string.vod_sort_rating; else -> R.string.vod_sort_recent },
    )

    private fun cycleSort() {
        sortMode = (sortMode + 1) % 3
        sortChip.text = sortLabel()
        refresh()
        list.scrollToPosition(0)
    }

    private fun sorted(items: List<VodItem>): List<VodItem> = when (sortMode) {
        1 -> items.sortedBy { it.search }
        2 -> items.sortedByDescending { it.rating.replace(',', '.').toDoubleOrNull() ?: 0.0 }
        else -> newest(items)
    }

    /** Aplica pestaña, categoría, búsqueda y orden, y pinta la cuadrícula. */
    private fun refresh() {
        if (openSeries != null) return
        val base = (if (seriesTab) series else movies).orEmpty()
        val items: List<VodItem> = when {
            query.isNotEmpty() -> sorted(base.filter { it.search.contains(query) })
            category == CONTINUE -> VodProgress.all(this).map {
                VodItem(it.url, it.title, it.poster, CONTINUE, "", "", isSeries = false, url = it.url)
            }
            category == NEWEST -> newest(base).take(200)
            category == FAVS -> sorted(base.filter { favs.contains(VodFavorites.key(account, it)) })
            category == null -> sorted(base)
            else -> sorted(base.filter { it.category == category })
        }
        if ((if (seriesTab) series else movies) == null && category != CONTINUE) return
        heading.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
        heading.text = getString(R.string.vod_results, items.size)
        list.layoutManager = grid
        list.adapter = posterAdapter
        posterAdapter.items = items
        if (items.isEmpty()) showEmpty(getString(when {
            query.isNotEmpty() -> R.string.vod_no_results
            category == FAVS -> R.string.vod_favs_empty
            else -> R.string.vod_empty
        }))
        else emptyView.visibility = View.GONE
    }

    /** Mantener pulsada una carátula: añadir o quitar de Favoritas. */
    private fun toggleFavorite(item: VodItem) {
        val key = VodFavorites.key(account, item)
        val added = favs.add(key)
        if (!added) favs.remove(key)
        VodFavorites.save(this, favs)
        Toast.makeText(this, if (added) R.string.vod_fav_added else R.string.vod_fav_removed, Toast.LENGTH_SHORT).show()
        if (category == FAVS) refresh() else posterAdapter.notifyDataSetChanged()
        showCategories()
    }

    /** De más reciente a más antigua. Si el proveedor no da fechas, se deja su orden (lo último añadido suele ir al final). */
    private fun newest(items: List<VodItem>): List<VodItem> =
        if (items.any { it.added > 0 }) items.sortedByDescending { it.added } else items.asReversed()

    private fun showLoading(on: Boolean) {
        loading.visibility = if (on) View.VISIBLE else View.GONE
        if (on) { emptyView.visibility = View.GONE; posterAdapter.items = emptyList() }
    }

    private fun showEmpty(text: String) {
        emptyView.text = text
        emptyView.visibility = View.VISIBLE
    }

    // ---------- Película: ficha ----------

    private fun openItem(item: VodItem) {
        when {
            item.url != null -> VodPlayerActivity.start(this, item.url, item.name, item.poster)
            item.isSeries -> openSeries(item)
            else -> showMovie(item)
        }
    }

    private fun showMovie(item: VodItem) {
        val url = account.movieUrl(item.id, item.ext)
        val saved = VodProgress.get(this, url)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(20), dp(20), dp(20), dp(12))
        }
        val cover = PosterImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { setColor(color(R.color.row)); cornerRadius = dp(12).toFloat() }
            clipToOutline = true
            load(item.poster) { crossfade(true) }
        }
        box.addView(cover, LinearLayout.LayoutParams(dp(if (resources.configuration.smallestScreenWidthDp >= 720) 200 else 120), -2))

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, 0, 0)
        }
        texts.addView(TextView(this).apply {
            text = item.name
            setTextColor(color(R.color.text))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_title))
            setTypeface(typeface, Typeface.BOLD)
        })
        val meta = TextView(this).apply {
            setTextColor(color(R.color.star))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_sub))
            setPadding(0, dp(6), 0, dp(10))
            text = ratingText(item.rating)
        }
        texts.addView(meta)
        val plot = TextView(this).apply {
            setTextColor(color(R.color.text_dim))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_sub))
            setLineSpacing(0f, 1.15f)
            text = getString(R.string.vod_loading_info)
        }
        texts.addView(plot)
        box.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

        val dialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(
                if (saved != null) getString(R.string.vod_resume, VodProgress.format(saved.position)) else getString(R.string.vod_play),
            ) { _, _ -> VodPlayerActivity.start(this, url, item.name, item.poster) }
            .setNegativeButton(R.string.close, null)
            .apply { if (saved != null) setNeutralButton(R.string.vod_from_start) { _, _ -> VodPlayerActivity.start(this@VodActivity, url, item.name, item.poster, fromStart = true) } }
            .show()
        styleDialog(dialog)

        val acc = account
        Thread {
            val info = Xtream.movieInfo(acc, item.id)
            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                plot.text = info?.plot?.ifBlank { null } ?: getString(R.string.vod_no_plot)
                val extra = listOfNotNull(info?.year?.ifBlank { null }, info?.genre?.ifBlank { null }, info?.duration?.ifBlank { null })
                meta.text = (listOf(ratingText(item.rating)).filter { it.isNotEmpty() } + extra).joinToString("  ·  ")
                if (item.poster.isBlank() && !info?.cover.isNullOrBlank()) cover.load(info?.cover)
            }
        }.start()
    }

    private fun styleDialog(d: AlertDialog) {
        val dm = resources.displayMetrics
        d.window?.setLayout((dm.widthPixels * if (dm.widthPixels > dm.heightPixels) 0.7 else 0.94).toInt(), -2)
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE).forEach { which ->
            d.getButton(which)?.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.dialog_button))
                isAllCaps = false
                setTextColor(color(if (which == AlertDialog.BUTTON_POSITIVE) R.color.accent else R.color.text_dim))
            }
        }
    }

    private fun ratingText(r: String): String {
        val v = r.replace(',', '.').toDoubleOrNull() ?: return ""
        return if (v > 0) "★ %.1f".format(v) else ""
    }

    // ---------- Series: temporadas y episodios ----------

    private fun openSeries(item: VodItem) {
        openSeries = item
        heading.text = item.name
        heading.visibility = View.VISIBLE
        chipScroll.visibility = View.VISIBLE
        chipRow.removeAllViews()
        chipRow.addView(chip(getString(R.string.vod_back_series), R.drawable.ic_prev) { closeSeries() })
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = episodeAdapter
        episodeAdapter.items = emptyList()
        loading.visibility = View.VISIBLE
        emptyView.visibility = View.GONE
        val acc = account
        Thread {
            val result = runCatching { Xtream.episodes(acc, item.id) }
            runOnUiThread {
                if (isFinishing || isDestroyed || openSeries != item) return@runOnUiThread
                loading.visibility = View.GONE
                result.onSuccess { s ->
                    seasons = s
                    if (s.isEmpty()) { showEmpty(getString(R.string.vod_no_episodes)); return@onSuccess }
                    s.keys.forEach { n ->
                        chipRow.addView(chip(getString(R.string.vod_season, n), null) { showSeason(n) }.apply { tag = "s$n" })
                    }
                    showSeason(s.keys.first())
                }
                result.onFailure { showEmpty(getString(R.string.vod_load_error, it.message ?: "")) }
            }
        }.start()
    }

    private fun showSeason(n: Int) {
        season = n
        for (i in 0 until chipRow.childCount) chipRow.getChildAt(i).let { it.isSelected = it.tag == "s$n" }
        episodeAdapter.items = seasons[n].orEmpty()
        list.scrollToPosition(0)
    }

    private fun closeSeries(refreshList: Boolean = true) {
        openSeries = null
        seasons = emptyMap()
        heading.visibility = View.GONE
        if (wide) chipScroll.visibility = View.GONE
        if (refreshList) { showCategories(); refresh() }
    }

    private fun playEpisode(e: Episode) {
        val s = openSeries ?: return
        val url = account.episodeUrl(e.id, e.ext)
        val title = s.name + " · " + getString(R.string.vod_episode_short, e.season, e.number)
        VodPlayerActivity.start(this, url, title, s.poster)
    }

    // ---------- Adaptadores ----------

    private inner class PosterAdapter : RecyclerView.Adapter<PosterAdapter.Holder>() {
        var items: List<VodItem> = emptyList()
            set(value) { field = value; notifyDataSetChanged() }

        inner class Holder(v: View, val image: ImageView, val title: TextView, val sub: TextView, val badge: TextView, val fav: ImageView) : RecyclerView.ViewHolder(v)

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val box = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(12))
                isClickable = true
                isFocusable = true
                background = ContextCompat.getDrawable(context, android.R.drawable.list_selector_background)
            }
            val frame = FrameLayout(parent.context)
            val image = PosterImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(color(R.color.row)); cornerRadius = dp(12).toFloat() }
                clipToOutline = true
            }
            frame.addView(image, FrameLayout.LayoutParams(-1, -2))
            val badge = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.small_text))
                setTypeface(typeface, Typeface.BOLD)
                background = GradientDrawable().apply { setColor(0xCC000000.toInt()); cornerRadius = dp(8).toFloat() }
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            frame.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            val fav = ImageView(parent.context).apply {
                setImageResource(R.drawable.ic_heart)
                setColorFilter(color(R.color.rose))
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC000000.toInt()) }
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            frame.addView(fav, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            box.addView(frame)
            val title = TextView(parent.context).apply {
                setTextColor(color(R.color.text))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.body_text))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(2), dp(8), dp(2), 0)
            }
            box.addView(title)
            val sub = TextView(parent.context).apply {
                setTextColor(color(R.color.text_dim))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.small_text))
                maxLines = 1
                setPadding(dp(2), dp(2), dp(2), 0)
            }
            box.addView(sub)
            box.layoutParams = RecyclerView.LayoutParams(-1, -2)
            return Holder(box, image, title, sub, badge, fav)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val item = items[position]
            h.title.text = item.name
            val rating = ratingText(item.rating)
            h.badge.text = rating
            h.badge.visibility = if (rating.isEmpty()) View.GONE else View.VISIBLE
            h.sub.text = when {
                item.url != null -> VodProgress.get(this@VodActivity, item.url)?.let { getString(R.string.vod_left_at, VodProgress.format(it.position)) }.orEmpty()
                item.isSeries -> getString(R.string.vod_series_label)
                else -> ""
            }
            h.sub.visibility = if (h.sub.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            h.image.dispose()
            h.image.setImageDrawable(null)
            if (item.poster.isNotBlank()) h.image.load(item.poster) { crossfade(true) }
            h.fav.visibility = if (item.url == null && favs.contains(VodFavorites.key(account, item))) View.VISIBLE else View.GONE
            h.itemView.setOnClickListener { openItem(item) }
            h.itemView.setOnLongClickListener {
                if (item.url == null) toggleFavorite(item)
                true
            }
        }
    }

    /** Columna de categorías (pantalla ancha): nombre a la izquierda y número de títulos a la derecha. */
    private inner class SideAdapter : RecyclerView.Adapter<SideAdapter.Holder>() {
        var items: List<Entry> = emptyList()
            set(value) { field = value; notifyDataSetChanged() }

        inner class Holder(v: View, val icon: ImageView, val label: TextView, val count: TextView) : RecyclerView.ViewHolder(v)

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = LinearLayout(parent.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }
            }
            val icon = ImageView(parent.context)
            row.addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(12) })
            val label = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.body_text))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            val count = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.small_text))
                setPadding(dp(10), 0, 0, 0)
            }
            row.addView(count)
            return Holder(row, icon, label, count)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val e = items[position]
            val selected = if (e.tag == null) category == null else e.tag == category
            h.label.text = e.label
            h.label.setTextColor(color(if (selected) R.color.accent else R.color.text))
            h.label.setTypeface(null, if (selected || e.icon != null) Typeface.BOLD else Typeface.NORMAL)
            h.count.text = if (e.count >= 0) e.count.toString() else ""
            h.count.setTextColor(color(if (selected) R.color.accent else R.color.text_dim))
            if (e.icon != null) {
                h.icon.visibility = View.VISIBLE
                h.icon.setImageResource(e.icon)
                h.icon.setColorFilter(color(when (e.tag) {
                    FAVS -> R.color.rose
                    NEWEST -> R.color.amber
                    CONTINUE -> R.color.violet
                    else -> R.color.accent
                }))
            } else {
                h.icon.visibility = View.GONE
            }
            h.itemView.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (selected) 0x3314B8A6 else color(R.color.row))
                if (selected) setStroke(dp(2), color(R.color.accent))
            }
            h.itemView.setOnClickListener { pickCategory(e.tag) }
        }
    }

    private inner class EpisodeAdapter : RecyclerView.Adapter<EpisodeAdapter.Holder>() {
        var items: List<Episode> = emptyList()
            set(value) { field = value; notifyDataSetChanged() }

        inner class Holder(v: View, val image: ImageView, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(v)

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(18), dp(12))
                background = GradientDrawable().apply { setColor(color(R.color.row)); cornerRadius = dp(16).toFloat() }
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            }
            val big = resources.configuration.smallestScreenWidthDp >= 720
            val image = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(color(R.color.badge)); cornerRadius = dp(10).toFloat() }
                clipToOutline = true
            }
            row.addView(image, LinearLayout.LayoutParams(dp(if (big) 200 else 128), dp(if (big) 112 else 72)).apply { marginEnd = dp(16) })
            val texts = LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(parent.context).apply {
                setTextColor(color(R.color.text))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_text))
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val sub = TextView(parent.context).apply {
                setTextColor(color(R.color.text_dim))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, px(R.dimen.menu_sub))
            }
            texts.addView(title)
            texts.addView(sub)
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ImageView(parent.context).apply {
                setImageResource(R.drawable.ic_play)
                setColorFilter(color(R.color.accent))
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            return Holder(row, image, title, sub)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val e = items[position]
            val s = openSeries
            h.title.text = getString(R.string.vod_episode_title, e.number, e.title.ifBlank { getString(R.string.vod_episode_short, e.season, e.number) })
            val url = s?.let { account.episodeUrl(e.id, e.ext) }
            val left = url?.let { VodProgress.get(this@VodActivity, it) }
            h.sub.text = listOfNotNull(
                e.duration.ifBlank { null },
                left?.let { getString(R.string.vod_left_at, VodProgress.format(it.position)) },
            ).joinToString("  ·  ")
            h.sub.visibility = if (h.sub.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            h.image.dispose()
            h.image.setImageDrawable(null)
            val img = e.image.ifBlank { s?.poster.orEmpty() }
            if (img.isNotBlank()) h.image.load(img) { crossfade(true) }
            h.itemView.setOnClickListener { playEpisode(e) }
        }
    }
}
