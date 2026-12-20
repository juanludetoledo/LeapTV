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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accounts = Xtream.accounts(this)
        if (accounts.isEmpty()) {
            Toast.makeText(this, R.string.vod_no_account, Toast.LENGTH_LONG).show()
            finish()
            return
        }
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
        val widthDp = resources.configuration.screenWidthDp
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
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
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
                }
                result.onFailure {
                    if (forSeries == seriesTab) showEmpty(getString(R.string.vod_load_error, it.message ?: ""))
                }
            }
        }.start()
    }

    private fun showCategories() {
        chipRow.removeAllViews()
        val cats = if (seriesTab) seriesCats else movieCats
        val items = (if (seriesTab) series else movies).orEmpty()
        // Solo categorías con contenido
        val used = items.mapTo(HashSet()) { it.category }
        if (!seriesTab && VodProgress.all(this).isNotEmpty()) {
            chipRow.addView(chip(getString(R.string.vod_continue), R.drawable.ic_timer) { pickCategory(CONTINUE) }.apply { tag = CONTINUE })
        }
        chipRow.addView(chip(getString(R.string.vod_new), R.drawable.ic_star) { pickCategory(NEWEST) }.apply { tag = NEWEST })
        chipRow.addView(chip(getString(R.string.vod_all), null) { pickCategory(null) }.apply { tag = "" })
        // Las categorías de estrenos y novedades del proveedor van primero; el resto, en su orden
        val first = listOf("estreno", "novedad", "nuevo", "premiere", "new release", "cine")
        val (top, rest) = cats.filter { it.first in used }.partition { c ->
            val n = Xtream.normalize(c.second)
            first.any { n.contains(it) }
        }
        (top + rest).forEach { (id, name) ->
            chipRow.addView(chip(name, null) { pickCategory(id) }.apply { tag = id })
        }
        markChips()
    }

    private fun pickCategory(id: String?) {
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
    }

    /** Aplica pestaña, categoría y búsqueda, y pinta la cuadrícula. */
    private fun refresh() {
        if (openSeries != null) return
        val items: List<VodItem> = when {
            query.isNotEmpty() -> (if (seriesTab) series else movies).orEmpty().filter { it.search.contains(query) }
            category == CONTINUE -> VodProgress.all(this).map {
                VodItem(it.url, it.title, it.poster, CONTINUE, "", "", isSeries = false, url = it.url)
            }
            category == NEWEST -> newest((if (seriesTab) series else movies).orEmpty()).take(200)
            category == null -> newest((if (seriesTab) series else movies).orEmpty())
            else -> (if (seriesTab) series else movies).orEmpty().filter { it.category == category }
        }
        if ((if (seriesTab) series else movies) == null && category != CONTINUE) return
        heading.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
        heading.text = getString(R.string.vod_results, items.size)
        list.layoutManager = grid
        list.adapter = posterAdapter
        posterAdapter.items = items
        if (items.isEmpty()) showEmpty(getString(if (query.isNotEmpty()) R.string.vod_no_results else R.string.vod_empty))
        else emptyView.visibility = View.GONE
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

        inner class Holder(v: View, val image: ImageView, val title: TextView, val sub: TextView, val badge: TextView) : RecyclerView.ViewHolder(v)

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
            return Holder(box, image, title, sub, badge)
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
            h.itemView.setOnClickListener { openItem(item) }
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
