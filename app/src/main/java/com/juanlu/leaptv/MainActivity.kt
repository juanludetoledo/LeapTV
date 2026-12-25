package com.juanlu.leaptv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private lateinit var root: View
    private lateinit var sidePanel: View
    private lateinit var status: TextView
    private lateinit var categoryList: RecyclerView
    private lateinit var channelList: RecyclerView
    private lateinit var playerArea: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var webContainer: FrameLayout
    private lateinit var loading: ProgressBar
    private lateinit var message: TextView
    private lateinit var overlay: View
    private lateinit var overlayName: TextView
    private lateinit var overlayHint: TextView
    private lateinit var fullscreenButton: TextView
    private lateinit var formatButton: TextView
    private lateinit var sourceButton: TextView
    private lateinit var backToList: TextView

    private lateinit var player: ExoPlayer
    private var webView: WebView? = null
    private var chromeClient: WebChromeClient? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    private val categoryAdapter = CategoryAdapter { selectCategory(it) }
    private lateinit var channelAdapter: ChannelAdapter

    private var categories: List<Category> = emptyList()
    private var shownChannels: List<Channel> = emptyList()
    private var playingList: List<Channel> = emptyList()
    private var current: Channel? = null
    private var streamIndex = 0
    private var fullscreen = false

    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    private val prefs by lazy { getSharedPreferences("leaptv", Context.MODE_PRIVATE) }
    /** Modo conducción: solo audio. Lo decide el usuario en Ajustes; por defecto desactivado. */
    private val drivingMode: Boolean get() = prefs.getBoolean("driving_mode", false)
    private val favorites: MutableSet<String> by lazy {
        prefs.getStringSet("favorites", emptySet())!!.toMutableSet()
    }

    private val gestures by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { toggleFullscreen(); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { showOverlay(); return true }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Siempre se arranca con vídeo; el modo conducción lo activa el usuario cuando quiera
        prefs.edit().putBoolean("driving_mode", false).apply()
        setContentView(R.layout.activity_main)
        bindViews()
        setupSystemBars()
        setupPlayer()
        setupLists()
        setupBack()

        userCategories = readUserCache()
        applyCategories(ChannelRepository.loadLocal(this))
        showCategories(restore = true)
        status.text = getString(R.string.channels_count, totalChannels())
        refreshOnline()
        loadUserList(notify = false)
        checkCountry()
        // Guía de programación: se carga al abrir y la lista se refresca cada 2 minutos
        Thread {
            Epg.loadTdt(this)
            runOnUiThread { if (!isFinishing) { channelAdapter.notifyDataSetChanged(); updateFormatInfo() } }
        }.start()
        handler.postDelayed(epgRefresh, 120_000)
        showStartNotice()
        // Unos segundos después del aviso de inicio, mira si hay versión nueva en GitHub
        handler.postDelayed({ checkForUpdate(manual = false) }, 8000)

        val last = prefs.getString("last", null)
        val startList = shownChannels.ifEmpty { categories.firstOrNull()?.channels ?: emptyList() }
        val start = allChannels().firstOrNull { it.key == last && it.isNative }
            ?: startList.firstOrNull { it.isNative }
        if (start != null) play(start, startList.takeIf { it.contains(start) } ?: listOf(start))
    }

    private fun bindViews() {
        root = findViewById(R.id.root)
        sidePanel = findViewById(R.id.sidePanel)
        status = findViewById(R.id.status)
        categoryList = findViewById(R.id.categoryList)
        channelList = findViewById(R.id.channelList)
        playerArea = findViewById(R.id.playerArea)
        playerView = findViewById(R.id.playerView)
        webContainer = findViewById(R.id.webContainer)
        loading = findViewById(R.id.loading)
        message = findViewById(R.id.message)
        overlay = findViewById(R.id.overlay)
        overlayName = findViewById(R.id.overlayName)
        overlayHint = findViewById(R.id.overlayHint)
        fullscreenButton = findViewById(R.id.fullscreenButton)
        formatButton = findViewById(R.id.formatButton)
        sourceButton = findViewById(R.id.sourceButton)
        backToList = findViewById(R.id.backToList)

        findViewById<View>(R.id.prevButton).setOnClickListener { zap(-1) }
        findViewById<View>(R.id.nextButton).setOnClickListener { zap(+1) }
        fullscreenButton.setOnClickListener { toggleFullscreen() }
        formatButton.setOnClickListener { cycleFormat() }
        sourceButton.setOnClickListener { nextSource() }
        backToList.setOnClickListener { setFullscreen(false) }
        findViewById<View>(R.id.appTitle).setOnClickListener { showConnectionInfo() }
        findViewById<View>(R.id.settingsButton).setOnClickListener { showSettingsDialog() }
        findViewById<View>(R.id.creditsButton).setOnClickListener { showCredits() }
        findViewById<View>(R.id.vodButton).setOnClickListener { openVod() }
    }

    /** Barras del coche (arriba y abajo) siempre visibles; la app se coloca entre ellas. */
    private fun setupSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.parseColor("#07090D")
            window.navigationBarColor = Color.parseColor("#07090D")
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setupPlayer() {
        // Cambio de canal rápido: arranca con 1,5 s cargados. Tras un parón (4G) espera a 8 s para no cortarse otra vez
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 50_000, 1_500, 8_000)
            .build()
        // Audio siempre en estéreo de 16 bits: con 5.1 o paso directo algunas pantallas desincronizan
        // la imagen (canales Full HD acelerados). FFmpeg solo si el coche no sabe con ese audio.
        val renderers = StereoAudio.renderers(this, ffmpegFirst = false, ffmpeg = !compatCarAudio())
        // Modo túnel (Ajustes, de prueba): el chip sincroniza imagen y sonido. Desactivado por defecto.
        trackSelector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this).apply {
            // El modo túnel no mejoraba nada: queda apagado para todos (también quien lo hubiera activado)
            prefs.edit().remove("tunneling").apply()
        }
        player = ExoPlayer.Builder(this, renderers).setLoadControl(loadControl).setTrackSelector(trackSelector).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    loading.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                    if (state == Player.STATE_READY) { liveRetries = 0; updateFormatInfo() }
                    if (state == Player.STATE_READY && !drivingMode) message.visibility = View.GONE
                }

                override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = updateFormatInfo()

                override fun onPlayerError(error: PlaybackException) {
                    if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                        player.seekToDefaultPosition(); player.prepare(); return
                    }
                    val ch = current ?: return
                    if (!ch.isNative) return
                    // Fallo de red momentáneo (habitual en 4G): reintenta el mismo canal antes de cambiar de fuente.
                    // En IPTV cualquier fallo de red; en la TDT solo conexión caída o tiempo agotado,
                    // para que una fuente muerta pase enseguida a la siguiente como antes.
                    val iptv = userCategories.any { cat -> cat.channels.contains(ch) }
                    val retryable = if (iptv) error.errorCode in 2000..2999 && !deadLink(error)
                        else error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    if (retryable && liveRetries < (if (iptv) 3 else 1)) {
                        liveRetries++
                        val index = streamIndex
                        loading.visibility = View.VISIBLE
                        handler.postDelayed({
                            if (current == ch && streamIndex == index) {
                                player.prepare()
                                player.play()
                            }
                        }, 1500L * liveRetries)
                        return
                    }
                    playStream(ch, streamIndex + 1)
                }
            })
        }
        playerView.player = player
        // Qué decodificador de vídeo se usa y cuántas imágenes se pierden (se ve al tocar la imagen)
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                videoDecoder = decoderName
                updateFormatInfo()
            }

            override fun onDroppedVideoFrames(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long,
            ) {
                droppedTotal += droppedFrames
                updateFormatInfo()
            }
        })
        playerView.useController = false
        playerView.keepScreenOn = true
        applyFormat()
    }

    private fun setupLists() {
        channelAdapter = ChannelAdapter(
            onClick = { ch -> play(ch, shownChannels) },
            onLongClick = { ch -> toggleFavorite(ch) },
            isFavorite = { favorites.contains(it.key) },
        )
        // Debajo de cada canal, lo que echan ahora (guía). Los canales IPTV la piden al proveedor al aparecer en la lista.
        channelAdapter.nowPlaying = { ch ->
            Epg.fetchXtream(ch) { runOnUiThread { refreshListSoon() } }
            Epg.nowNext(ch).first?.title
        }
        categoryList.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        categoryList.adapter = categoryAdapter
        channelList.layoutManager = LinearLayoutManager(this)
        channelList.adapter = channelAdapter
    }

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> chromeClient?.onHideCustomView()
                    fullscreen -> setFullscreen(false)
                    else -> finish()
                }
            }
        })
    }

    // ---------- Lista de canales ----------

    private fun allChannels() = categories.flatMap { it.channels }
    private fun totalChannels() = allChannels().distinctBy { it.key }.size

    /** Orden de las categorías: 0 = Favoritos, 1 = Recientes, desde 2 las de la lista. */
    private val firstCategory = 2

    private fun categoryNames() =
        listOf(ChannelRepository.FAVORITES, getString(R.string.recent_name)) + categories.map { it.name }

    private fun showCategories(restore: Boolean) {
        val names = categoryNames()
        categoryAdapter.items = names
        val saved = prefs.getString("category", null)
        var idx = if (restore && saved != null) names.indexOf(saved) else categoryAdapter.selected
        if (idx < 0 || idx >= names.size) idx = firstCategory.coerceAtMost(names.size - 1)
        if (idx == 0 && favorites.isEmpty() && names.size > firstCategory) idx = firstCategory
        selectCategory(idx)
    }

    private fun selectCategory(index: Int) {
        if (index < 0) return
        val names = categoryAdapter.items
        categoryAdapter.selected = index
        categoryList.scrollToPosition(index)
        prefs.edit().putString("category", names.getOrNull(index)).apply()
        shownChannels = when (index) {
            0 -> allChannels().distinctBy { it.key }.filter { favorites.contains(it.key) }
            1 -> recentKeys().mapNotNull { key -> allChannels().firstOrNull { it.key == key } }
            else -> categories.getOrNull(index - firstCategory)?.channels ?: emptyList()
        }
        channelAdapter.items = shownChannels
        channelAdapter.playingKey = current?.key
        if (index == 0 && shownChannels.isEmpty()) {
            Toast.makeText(this, R.string.favorites_empty, Toast.LENGTH_LONG).show()
        }
        if (index == 1 && shownChannels.isEmpty()) {
            Toast.makeText(this, R.string.recent_empty, Toast.LENGTH_LONG).show()
        }
    }

    /** Últimos canales vistos, el más reciente primero (máximo 20). */
    private fun recentKeys(): List<String> =
        (prefs.getString("recent", "") ?: "").split("\n").filter { it.isNotBlank() }

    private fun addRecent(key: String) {
        val list = (listOf(key) + recentKeys().filter { it != key }).take(20)
        prefs.edit().putString("recent", list.joinToString("\n")).apply()
    }

    private fun toggleFavorite(ch: Channel) {
        if (!favorites.remove(ch.key)) favorites.add(ch.key)
        prefs.edit().putStringSet("favorites", favorites.toSet()).apply()
        val msg = if (favorites.contains(ch.key)) R.string.fav_added else R.string.fav_removed
        Toast.makeText(this, getString(msg, ch.name), Toast.LENGTH_SHORT).show()
        if (categoryAdapter.selected == 0) selectCategory(0) else channelAdapter.notifyDataSetChanged()
    }

    private fun refreshOnline() {
        Thread {
            val fresh = ChannelRepository.fetchOnline(this) ?: return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                applyCategories(fresh)
                showCategories(restore = true)
                status.text = getString(R.string.channels_updated, totalChannels())
            }
        }.start()
    }

    // ---------- Reproducción ----------

    private fun play(ch: Channel, list: List<Channel>) {
        current = ch
        liveRetries = 0
        playingList = list
        prefs.edit().putString("last", ch.key).apply()
        addRecent(ch.key)
        channelAdapter.playingKey = ch.key
        val pos = shownChannels.indexOfFirst { it.key == ch.key }
        if (pos >= 0) channelList.scrollToPosition(pos)
        overlayName.text = ch.name
        updateFormatInfo()
        // Canales Xtream: se pide su guía al proveedor y se actualiza el cartel al llegar
        Epg.fetchXtream(ch) { runOnUiThread { if (current == ch) { updateFormatInfo(); showOverlay() }; refreshListSoon() } }
        message.visibility = View.GONE
        showOverlay()
        if (ch.isNative) {
            closeWeb()
            playStream(ch, 0)
            if (drivingMode) showMessage(getString(R.string.driving_on_text))
        } else if (drivingMode) {
            // Las web oficiales solo se ven con imagen: no se abren en modo conducción
            player.stop()
            closeWeb()
            showMessage(getString(R.string.driving_web_text))
        } else {
            player.stop()
            warnIfAbroad()
            openWeb(ch.web)
        }
    }

    // ---------- Compatibilidad de vídeo (se guarda y se queda puesta) ----------

    /** 0 Normal · 1 Canales entrelazados · 2 Audio solo del coche · 3 Entrelazados + audio del coche */
    // Los modos de compatibilidad no arreglaban los Full HD y confundían: queda siempre el Normal
    private fun compatMode() = 0
    private fun compatInterlaced() = compatMode() == 1 || compatMode() == 3
    private fun compatCarAudio() = compatMode() == 2 || compatMode() == 3

    private fun compatLabels() = listOf(
        getString(R.string.compat_normal),
        getString(R.string.compat_interlaced),
        getString(R.string.compat_car_audio),
        getString(R.string.compat_both),
    )

    private fun showCompatChoice() {
        showChoice(
            title = getString(R.string.compat_title),
            message = getString(R.string.compat_message),
            options = compatLabels(),
            selected = compatMode(),
        ) { choice ->
            if (choice == compatMode()) return@showChoice
            prefs.edit().putInt("compat_mode", choice).apply()
            // Se rehace el reproductor con el modo nuevo y se vuelve a poner el canal que se estaba viendo
            player.release()
            setupPlayer()
            current?.let { ch -> if (ch.isNative) playStream(ch, streamIndex) }
            Toast.makeText(this, getString(R.string.compat_saved, compatLabels()[choice]), Toast.LENGTH_LONG).show()
        }
    }

    /** Nombre del canal y, debajo en pequeño, el formato real (resolución, fps, códecs). */
    private lateinit var trackSelector: androidx.media3.exoplayer.trackselection.DefaultTrackSelector

    /** Imágenes por segundo medidas: las que trae el canal y las que se llegan a mostrar. */
    private var fpsShown = 0
    private var fpsSource = 0
    private var lastRendered = -1
    private var lastDropped = 0
    private val measureFps: Runnable = object : Runnable {
        override fun run() {
            val c = player.videoDecoderCounters
            if (c != null && current?.isNative == true) {
                c.ensureUpdated()
                val rendered = c.renderedOutputBufferCount
                val dropped = c.droppedBufferCount + c.skippedOutputBufferCount
                if (lastRendered >= 0) {
                    fpsShown = rendered - lastRendered
                    fpsSource = fpsShown + (dropped - lastDropped)
                    if (overlay.visibility == View.VISIBLE) updateFormatInfo()
                }
                lastRendered = rendered
                lastDropped = dropped
            }
            handler.postDelayed(this, 1000)
        }
    }

    /** Decodificador de vídeo en uso y las imágenes perdidas desde que empezó el canal. */
    private var videoDecoder = ""
    private var droppedTotal = 0

    private fun decoderText(): String {
        if (videoDecoder.isEmpty()) return ""
        val n = videoDecoder.lowercase()
        val software = n.startsWith("c2.android.") || n.startsWith("omx.google.") || "ffmpeg" in n || "sw" in n.split('.')
        val kind = getString(if (software) R.string.decoder_software else R.string.decoder_hardware)
        val fps = if (fpsSource > 0) " · " + getString(R.string.fps_measured, fpsSource, fpsShown) else ""
        return " · $kind ($videoDecoder) · " + getString(R.string.decoder_dropped, droppedTotal) + fps
    }

    /** Repinta la lista una sola vez aunque lleguen muchas guías seguidas. */
    private val refreshList = Runnable { if (!isFinishing) channelAdapter.notifyDataSetChanged() }
    private fun refreshListSoon() {
        handler.removeCallbacks(refreshList)
        handler.postDelayed(refreshList, 600)
    }

    /** Cada 2 minutos: el programa actual de cada canal; cada 30 minutos mira si hay guía nueva (dura 6 h). */
    private var epgTicks = 0
    private val epgRefresh: Runnable = object : Runnable {
        override fun run() {
            if (++epgTicks % 15 == 0) Thread {
                Epg.loadTdt(this@MainActivity)
                runOnUiThread { if (!isFinishing) channelAdapter.notifyDataSetChanged() }
            }.start()
            channelAdapter.notifyDataSetChanged()
            updateFormatInfo()
            handler.postDelayed(this, 120_000)
        }
    }

    private fun updateFormatInfo() {
        val ch = current ?: return
        val info = if (ch.isNative) StereoAudio.describe(player.videoFormat, player.audioFormat) + decoderText() else ""
        // Cartel: nombre, lo que echan ahora y después (guía) y, en pequeño, el formato del vídeo
        val text = android.text.SpannableStringBuilder(ch.name)
        val (now, next) = Epg.nowNext(ch)
        if (now != null || next != null) {
            val from = text.length
            if (now != null) text.append("\n").append(getString(R.string.epg_now, Epg.time(now.start), Epg.time(now.end), now.title))
            if (next != null) text.append("\n").append(getString(R.string.epg_next, Epg.time(next.start), next.title))
            text.setSpan(android.text.style.RelativeSizeSpan(0.78f), from, text.length, 0)
        }
        if (info.isNotEmpty()) {
            val from = text.length
            text.append("\n").append(info)
            text.setSpan(android.text.style.RelativeSizeSpan(0.55f), from, text.length, 0)
        }
        overlayName.text = text
    }

    /** Reintentos seguidos del canal actual tras un fallo de red; vuelve a 0 cuando arranca o se cambia de canal. */
    private var liveRetries = 0

    /** Enlace que no existe (404/410): no tiene sentido reintentarlo, se pasa a la siguiente fuente. */
    private fun deadLink(error: Throwable?): Boolean {
        var e = error
        while (e != null) {
            if (e is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return e.responseCode == 404 || e.responseCode == 410
            e = e.cause
        }
        return false
    }

    /**
     * Canales IPTV: los proveedores a veces rechazan un momento una petición (403, 5xx…).
     * Por defecto el reproductor lo da por perdido: aquí lo reintenta con calma, salvo enlaces que no existen.
     */
    private inner class PatientLivePolicy : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(6) {
        override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (info.exception is androidx.media3.datasource.HttpDataSource.HttpDataSourceException && !deadLink(info.exception))
                (700L * info.errorCount).coerceAtMost(3000L)
            else super.getRetryDelayMsFor(info)
    }

    private fun playStream(ch: Channel, index: Int) {
        if (index != streamIndex || current != ch) liveRetries = 0
        videoDecoder = ""
        droppedTotal = 0
        fpsShown = 0
        fpsSource = 0
        handler.removeCallbacks(measureFps)
        lastRendered = -1
        handler.postDelayed(measureFps, 2000)
        streamIndex = index
        if (index >= ch.streams.size) {
            player.stop()
            if (ch.web.isNotBlank() && !drivingMode) {
                Toast.makeText(this, getString(R.string.fallback_web, ch.name), Toast.LENGTH_LONG).show()
                openWeb(ch.web)
            } else {
                showMessage(getString(R.string.no_signal, ch.name))
            }
            return
        }
        // En modo conducción el vídeo se oculta pero el audio sigue sonando
        playerView.visibility = if (drivingMode) View.INVISIBLE else View.VISIBLE
        updateSourceButton()
        val headers = mutableMapOf<String, String>()
        ch.referer?.let { headers["Referer"] = it; headers["Origin"] = it.trimEnd('/') }
        val dataSource = DefaultHttpDataSource.Factory()
            // Los canales de listas IPTV del usuario usan la misma identificación que al descargar la lista
            .setUserAgent(if (userCategories.any { cat -> cat.channels.contains(ch) }) ChannelRepository.LIST_USER_AGENT else USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setDefaultRequestProperties(headers)
        // Sirve tanto HLS (m3u8) como streams directos (ts, mp4) de listas propias
        val iptv = userCategories.any { cat -> cat.channels.contains(ch) }
        val item = MediaItem.Builder().setUri(ch.streams[index]).setLiveConfiguration(
            MediaItem.LiveConfiguration.Builder()
                // Canales IPTV: unos 20 s por detrás del directo, así hay colchón para los bajones del 4G
                .apply { if (iptv) setTargetOffsetMs(20_000) }
                // Velocidad siempre normal: nunca se acelera para alcanzar el directo
                .setMinPlaybackSpeed(1f)
                .setMaxPlaybackSpeed(1f)
                .build(),
        ).build()
        // La política paciente solo para IPTV; la TDT mantiene el comportamiento de siempre
        val source = if (compatInterlaced()) {
            // Modo canales entrelazados: el lector de TS analiza el vídeo con más cuidado para calcular bien
            // los tiempos de cada imagen (vídeo 1080i que algunos coches muestran acelerado)
            val flags = androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
                androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
            if (ch.streams[index].contains(".m3u8", ignoreCase = true)) {
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource)
                    .setExtractorFactory(androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(flags, true))
                    .apply { if (iptv) setLoadErrorHandlingPolicy(PatientLivePolicy()) }
                    .createMediaSource(item)
            } else {
                DefaultMediaSourceFactory(dataSource, androidx.media3.extractor.DefaultExtractorsFactory().setTsExtractorFlags(flags))
                    .apply { if (iptv) setLoadErrorHandlingPolicy(PatientLivePolicy()) }
                    .createMediaSource(item)
            }
        } else {
            val factory = DefaultMediaSourceFactory(dataSource)
            if (iptv) factory.setLoadErrorHandlingPolicy(PatientLivePolicy())
            factory.createMediaSource(item)
        }
        player.setMediaSource(source)
        player.setPlaybackSpeed(1f)
        player.prepare()
        player.playWhenReady = true
    }

    /** Pasa a la siguiente fuente del mismo canal (útil si una URL deja de funcionar). */
    private fun nextSource() {
        val ch = current ?: return
        if (!ch.isNative || ch.streams.size < 2) return
        val n = (streamIndex + 1) % ch.streams.size
        Toast.makeText(this, getString(R.string.source_changed, n + 1, ch.streams.size), Toast.LENGTH_SHORT).show()
        playStream(ch, n)
    }

    private fun updateSourceButton() {
        val ch = current
        val show = ch != null && ch.isNative && ch.streams.size > 1
        sourceButton.visibility = if (show && fullscreen) View.VISIBLE else View.GONE
        if (show && ch != null) sourceButton.text = getString(R.string.source_button, streamIndex + 1, ch.streams.size)
    }

    /** Cambia al canal anterior/siguiente de la lista desde la que se eligió. */
    private fun zap(step: Int) {
        val list = playingList.ifEmpty { shownChannels }
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.key == current?.key }
        val next = list[((if (i < 0) 0 else i + step) % list.size + list.size) % list.size]
        play(next, list)
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
        loading.visibility = View.GONE
    }

    // ---------- Ajustes ----------

    /** Minutos del apagado automático elegido en Ajustes (0 = desactivado). No se guarda: vuelve a 0 al cerrar la app. */
    private var sleepMinutes = 0
    private val sleepStop = Runnable {
        player.stop()
        closeWeb()
        finish()
    }

    /** Ajustes: un menú grande con modo conducción, apagado automático, listas IPTV y créditos. */
    private fun showSettingsDialog() {
        val sleepText = if (sleepMinutes == 0) getString(R.string.sleep_off) else getString(R.string.sleep_minutes_fmt, sleepMinutes)
        val sources = savedSources().size
        showMenu(
            title = getString(R.string.settings_title),
            rows = listOf(
                MenuRow(R.drawable.ic_list, getColor(R.color.emerald), getString(R.string.manual_title), getString(R.string.manual_sub)) { showManual() },
                MenuRow(R.drawable.ic_car, getColor(R.color.amber), getString(R.string.settings_driving_title),
                    getString(if (drivingMode) R.string.driving_sub_on else R.string.driving_sub_off)) { showDrivingChoice() },
                MenuRow(R.drawable.ic_timer, getColor(R.color.violet), getString(R.string.sleep_title), sleepText) { showSleepChoice() },
                MenuRow(R.drawable.ic_tv, getColor(R.color.rose), getString(R.string.fhd_title),
                    getString(if (prefs.getBoolean("show_fhd", false)) R.string.fhd_show else R.string.fhd_hide)) { showFhdChoice() },
                MenuRow(R.drawable.ic_fullscreen, getColor(R.color.sky), getString(R.string.bars_title),
                    getString(if (prefs.getBoolean("hide_bars", false)) R.string.bars_sub_hide else R.string.bars_sub_show)) { showBarsChoice() },
                MenuRow(R.drawable.ic_tv, getColor(R.color.accent), getString(R.string.iptv_title),
                    if (sources == 0) getString(R.string.iptv_count_none) else getString(R.string.iptv_count, sources)) { showIptvDialog() },
                MenuRow(R.drawable.ic_download, getColor(R.color.emerald), getString(R.string.update_row),
                    getString(R.string.update_row_sub, appVersion())) { checkForUpdate(manual = true) },
                MenuRow(R.drawable.ic_list, getColor(R.color.sky), getString(R.string.install_file_row),
                    getString(R.string.install_file_row_sub)) { installFromFile() },
                MenuRow(R.drawable.ic_heart, getColor(R.color.rose), getString(R.string.credits_row), getString(R.string.credits_row_sub)) { showCredits() },
            ),
            footer = getString(R.string.settings_footer),
        )
    }

    /** Modo conducción: vídeo completo o solo audio. Se aplica al elegir. */
    private fun showDrivingChoice() {
        showChoice(
            title = getString(R.string.settings_driving_title),
            message = getString(R.string.settings_message),
            options = listOf(getString(R.string.settings_driving_off), getString(R.string.settings_driving_on)),
            selected = if (drivingMode) 1 else 0,
        ) { choice ->
            val on = choice == 1
            val changed = on != drivingMode
            prefs.edit().putBoolean("driving_mode", on).apply()
            if (changed) applyDrivingMode()
        }
    }

    /** Apagado automático: al terminar el tiempo se para la reproducción y se cierra la app. */
    private fun showSleepChoice() {
        val values = intArrayOf(0, 15, 30, 60, 90, 120)
        val labels = listOf(
            getString(R.string.sleep_off),
            getString(R.string.sleep_minutes_fmt, 15),
            getString(R.string.sleep_minutes_fmt, 30),
            getString(R.string.sleep_hour_fmt, 1),
            getString(R.string.sleep_hour_min_fmt, 1, 30),
            getString(R.string.sleep_hour_fmt, 2),
        )
        showChoice(
            title = getString(R.string.sleep_title),
            message = getString(R.string.sleep_message),
            options = labels,
            selected = values.indexOf(sleepMinutes).coerceAtLeast(0),
        ) { index -> setSleepTimer(values[index]) }
    }

    private fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepStop)
        sleepMinutes = minutes
        if (minutes == 0) {
            Toast.makeText(this, R.string.sleep_cancelled, Toast.LENGTH_SHORT).show()
            return
        }
        handler.postDelayed(sleepStop, minutes * 60_000L)
        Toast.makeText(this, getString(R.string.sleep_set, minutes), Toast.LENGTH_LONG).show()
    }

    /** Aplica el modo conducción al canal que se está viendo ahora mismo. */
    private fun applyDrivingMode() {
        val ch = current ?: return
        if (!ch.isNative) {
            // Una web oficial no puede pasar a solo audio: si se activa, se cierra
            if (drivingMode) {
                player.stop(); closeWeb()
                showMessage(getString(R.string.driving_web_text))
            } else {
                // Al desactivarlo, la web oficial que estaba parada vuelve a abrirse
                play(ch, playingList.ifEmpty { listOf(ch) })
            }
            return
        }
        playerView.visibility = if (drivingMode) View.INVISIBLE else View.VISIBLE
        if (drivingMode) showMessage(getString(R.string.driving_on_text))
        else message.visibility = View.GONE
    }

    // ---------- Web oficial (privadas) ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(this)
        wv.setBackgroundColor(Color.parseColor("#07090D"))
        // Misma configuración que LeapMedia: navegador móvil normal (sin cambiar el user agent).
        // Con aspecto de ordenador, atresplayer y Mediaset piden cuenta para ver el directo.
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return !(url.startsWith("http://") || url.startsWith("https://"))
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                loading.visibility = View.GONE
                CookieManager.getInstance().flush()
            }
        }
        val chrome = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                // Necesario para el DRM (Widevine) de los directos oficiales
                val wanted = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                if (wanted.isNotEmpty()) request.grant(wanted.toTypedArray()) else request.deny()
            }
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                val extra = view?.hitTestResult?.extra
                if (!extra.isNullOrBlank()) { wv.loadUrl(extra); return true }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popup = WebView(this@MainActivity)
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString()
                        if (!target.isNullOrBlank()) wv.loadUrl(target)
                        v?.destroy()
                        return true
                    }
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customCallback = callback
                wv.visibility = View.GONE
                webContainer.addView(view, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            override fun onHideCustomView() {
                val v = customView ?: return
                webContainer.removeView(v)
                customView = null
                wv.visibility = View.VISIBLE
                customCallback?.onCustomViewHidden()
                customCallback = null
            }
        }
        wv.webChromeClient = chrome
        chromeClient = chrome
        webContainer.addView(wv, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        webView = wv
        return wv
    }

    private fun openWeb(url: String) {
        playerView.visibility = View.INVISIBLE
        webContainer.visibility = View.VISIBLE
        loading.visibility = View.VISIBLE
        val wv = ensureWebView()
        wv.onResume()
        wv.loadUrl(url, mapOf("Accept-Language" to "es-ES,es;q=0.9"))
    }

    private fun closeWeb() {
        chromeClient?.onHideCustomView()
        webView?.loadUrl("about:blank")
        webView?.onPause()
        webContainer.visibility = View.GONE
    }

    // ---------- Pantalla completa / gestos ----------

    private fun toggleFullscreen() = setFullscreen(!fullscreen)

    /** Barras del coche: se ocultan solo en pantalla completa y si el usuario lo eligió en Ajustes. */
    private fun applySystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            if (fullscreen && prefs.getBoolean("hide_bars", false)) {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    private fun showBarsChoice() {
        showChoice(
            title = getString(R.string.bars_title),
            message = getString(R.string.bars_message),
            options = listOf(getString(R.string.bars_show), getString(R.string.bars_hide)),
            selected = if (prefs.getBoolean("hide_bars", false)) 1 else 0,
        ) { choice ->
            prefs.edit().putBoolean("hide_bars", choice == 1).apply()
            applySystemBars()
        }
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        sidePanel.visibility = if (on) View.GONE else View.VISIBLE
        backToList.visibility = if (on) View.VISIBLE else View.GONE
        fullscreenButton.setText(if (on) R.string.minimize else R.string.maximize)
        fullscreenButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (on) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen, 0, 0, 0)
        applyFormat()
        applySystemBars()
        showOverlay()
        if (!on) {
            val pos = shownChannels.indexOfFirst { it.key == current?.key }
            if (pos >= 0) channelList.scrollToPosition(pos)
        }
    }

    // ---------- Aviso de datos al abrir ----------

    /** País desde el que sale la conexión ("ES", "NL"...), o null si aún no se sabe. */
    @Volatile private var countryCode: String? = null

    private fun checkCountry() {
        Thread {
            countryCode = runCatching {
                val conn = java.net.URL("https://ipwho.is/").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    .optString("country_code").ifBlank { null }
            }.getOrNull()
        }.start()
    }

    private fun showStartNotice() {
        if (prefs.getBoolean("hide_notice", false)) return
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.notice_title)
            .setMessage(androidx.core.text.HtmlCompat.fromHtml(getString(R.string.notice_text), androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY))
            .setPositiveButton(R.string.notice_ok, null)
            .setNegativeButton(R.string.notice_never) { _, _ -> prefs.edit().putBoolean("hide_notice", true).apply() }
            .show()
            .also { bigDialog(it) }
    }

    /** Letra grande y ventana ancha para que los avisos se lean de un vistazo en el coche. */
    private fun bigDialog(d: androidx.appcompat.app.AlertDialog) {
        val r = resources
        d.findViewById<TextView>(android.R.id.message)?.apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, r.getDimension(R.dimen.dialog_text))
            setLineSpacing(0f, 1.25f)
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        d.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, r.getDimension(R.dimen.dialog_title))
        }
        listOf(android.content.DialogInterface.BUTTON_POSITIVE, android.content.DialogInterface.BUTTON_NEGATIVE,
            android.content.DialogInterface.BUTTON_NEUTRAL).forEach { which ->
            d.getButton(which)?.apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, r.getDimension(R.dimen.dialog_button))
                setTextColor(getColor(R.color.accent))
                isAllCaps = false
                minHeight = r.getDimensionPixelSize(R.dimen.button_height)
            }
        }
        val dm = r.displayMetrics
        val landscape = dm.widthPixels > dm.heightPixels
        d.window?.setLayout((dm.widthPixels * if (landscape) 0.62 else 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun warnIfAbroad() {
        val code = countryCode ?: return
        if (!code.equals("ES", true)) {
            Toast.makeText(this, getString(R.string.abroad_warning, code), Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Mi lista M3U (la del propio usuario) ----------

    private var baseCategories: List<Category> = emptyList()
    private var userCategories: List<Category> = emptyList()
    private val userCacheFile by lazy { File(filesDir, "user_m3u.m3u") }

    /** Lo que se ve en la app: canales oficiales, Radio y Mi lista (si la hay). */
    private fun applyCategories(base: List<Category>) {
        baseCategories = base
        categories = base + ChannelRepository.radio() + hideFhdTwins(userCategories)
    }

    /**
     * Los Full HD de emisión van desfasados en el coche: si un canal "X FHD" tiene su "X HD" (o sin calidad)
     * en la misma categoría, se oculta el FHD. Un FHD sin versión HD se queda. Se cambia en Ajustes.
     */
    private fun hideFhdTwins(cats: List<Category>): List<Category> {
        if (prefs.getBoolean("show_fhd", false)) return cats
        val quality = Regex("(?i)(^|[\\s|\\-_.(\\[])(fhd|uhd|4k|hd|sd|1080p?|720p?)(?=$|[\\s|\\-_.)\\]])")
        val fhd = Regex("(?i)(^|[\\s|\\-_.(\\[])(fhd|1080p?)(?=$|[\\s|\\-_.)\\]])")
        fun base(n: String) = quality.replace(n, " ").replace(Regex("\\s+"), " ").trim().lowercase()
        return cats.map { cat ->
            val others = cat.channels.filterNot { fhd.containsMatchIn(it.name) }.mapTo(HashSet()) { base(it.name) }
            val kept = cat.channels.filter { ch -> !(fhd.containsMatchIn(ch.name) && base(ch.name) in others) }
            if (kept.size == cat.channels.size) cat else Category(cat.name, kept)
        }
    }

    private fun showFhdChoice() {
        val show = prefs.getBoolean("show_fhd", false)
        showChoice(
            title = getString(R.string.fhd_title),
            message = getString(R.string.fhd_message),
            options = listOf(getString(R.string.fhd_hide), getString(R.string.fhd_show)),
            selected = if (show) 1 else 0,
        ) { choice ->
            if ((choice == 1) == show) return@showChoice
            prefs.edit().putBoolean("show_fhd", choice == 1).apply()
            applyCategories(baseCategories)
            showCategories(false)
        }
    }

    private fun readUserCache(): List<Category> = runCatching {
        if (userCacheFile.exists()) ChannelRepository.parseM3U(userCacheFile.readText()) else emptyList()
    }.getOrDefault(emptyList())

    private fun loadUserList(notify: Boolean) {
        val urls = savedSources().map { it.url }
        if (urls.isEmpty()) {
            if (userCategories.isNotEmpty()) removeUserList()
            return
        }
        Thread {
            val results = urls.map { ChannelRepository.downloadList(it) }
            val texts = results.mapNotNull { it.text }
            // Motivo real de cada lista que falla, con el dominio (nunca usuario ni contraseña)
            val errors = urls.zip(results).filter { it.second.text == null }
                .joinToString("\n") { (u, r) -> hostOf(u) + ": " + r.error }
            if (texts.isEmpty()) {
                runOnUiThread {
                    if (notify && !isFinishing) showListError(errors)
                }
                return@Thread
            }
            val joined = texts.joinToString("\n")
            runCatching { userCacheFile.writeText(joined) }
            val parsed = ChannelRepository.parseM3U(joined)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                userCategories = parsed
                applyCategories(baseCategories)
                showCategories(restore = true)
                if (notify) {
                    val n = parsed.sumOf { it.channels.size }
                    Toast.makeText(this, getString(R.string.my_list_saved, n), Toast.LENGTH_LONG).show()
                    if (errors.isNotEmpty()) showListError(errors)
                }
            }
        }.start()
    }

    private fun removeUserList() {
        prefs.edit().remove("user_m3u").apply()
        userCacheFile.delete()
        userCategories = emptyList()
        applyCategories(baseCategories)
        showCategories(restore = true)
    }

    /** Listas IPTV: añadir (enlace M3U o cuenta Xtream), quitar y actualizar. Todas se unen en una sola. */
    private fun showIptvDialog() {
        val sources = savedSources()
        val palette = listOf(R.color.violet, R.color.amber, R.color.sky, R.color.rose, R.color.emerald)
        val rows = mutableListOf<MenuRow>()
        sources.forEachIndexed { index, source ->
            rows += MenuRow(R.drawable.ic_tv, getColor(palette[index % palette.size]), source.name, hostOf(source.url)) {
                showSourceActions(index)
            }
        }
        rows += MenuRow(R.drawable.ic_add, getColor(R.color.accent), getString(R.string.iptv_add), getString(R.string.iptv_add_sub)) {
            showAddSourceChoice()
        }
        if (sources.isNotEmpty()) {
            rows += MenuRow(R.drawable.ic_refresh, getColor(R.color.sky), getString(R.string.iptv_refresh), getString(R.string.iptv_refresh_sub)) {
                loadUserList(notify = true)
            }
        }
        showMenu(title = getString(R.string.iptv_title), rows = rows, footer = getString(R.string.iptv_legal))
    }

    private fun showSourceActions(index: Int) {
        val source = savedSources().getOrNull(index) ?: return
        showMenu(
            title = source.name,
            rows = listOf(
                MenuRow(R.drawable.ic_trash, getColor(R.color.rose), getString(R.string.iptv_remove), hostOf(source.url)) {
                    val rest = savedSources().filterIndexed { i, _ -> i != index }
                    saveSources(rest)
                    if (rest.isEmpty()) removeUserList() else loadUserList(notify = false)
                    Toast.makeText(this, R.string.iptv_removed, Toast.LENGTH_SHORT).show()
                },
            ),
        )
    }

    private fun showAddSourceChoice() {
        showChoice(
            title = getString(R.string.iptv_type_title),
            message = getString(R.string.iptv_legal),
            options = listOf(getString(R.string.iptv_type_m3u), getString(R.string.iptv_type_xtream)),
            selected = -1,
        ) { type -> if (type == 0) showAddM3u() else showAddXtream() }
    }

    private fun showAddM3u() {
        showForm(
            title = getString(R.string.iptv_m3u_title),
            fields = listOf(
                FormField(getString(R.string.field_name)),
                FormField(getString(R.string.field_url), url = true),
            ),
        ) { v ->
            val url = v[1]
            if (!url.startsWith("http")) {
                Toast.makeText(this, R.string.iptv_invalid, Toast.LENGTH_LONG).show()
                return@showForm false
            }
            addSource(IptvSource(v[0].ifBlank { hostOf(url) }, url))
            true
        }
    }

    /** Cuenta Xtream: se convierte en el enlace M3U estándar del proveedor (get.php). */
    private fun showAddXtream() {
        showForm(
            title = getString(R.string.iptv_xtream_title),
            fields = listOf(
                FormField(getString(R.string.field_name)),
                FormField(getString(R.string.field_server), url = true),
                FormField(getString(R.string.field_user)),
                FormField(getString(R.string.field_password), password = true),
            ),
        ) { v ->
            val server = v[1].trimEnd('/')
            if (!server.startsWith("http") || v[2].isBlank() || v[3].isBlank()) {
                Toast.makeText(this, R.string.iptv_invalid, Toast.LENGTH_LONG).show()
                return@showForm false
            }
            val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
            val url = "$server/get.php?username=${enc(v[2])}&password=${enc(v[3])}&type=m3u_plus&output=ts"
            addSource(IptvSource(v[0].ifBlank { hostOf(server) }, url))
            true
        }
    }

    private fun addSource(source: IptvSource) {
        saveSources(savedSources() + source)
        loadUserList(notify = true)
    }

    /** Una lista por línea: nombre, tabulador y enlace. Las guardadas antes (solo enlace) también valen. */
    private fun savedSources(): List<IptvSource> =
        prefs.getString("user_m3u", null).orEmpty().lines().mapNotNull { line ->
            val parts = line.split("\t", limit = 2)
            val url = (if (parts.size == 2) parts[1] else parts[0]).trim()
            if (!url.startsWith("http")) return@mapNotNull null
            val name = if (parts.size == 2) parts[0].trim() else ""
            IptvSource(name.ifBlank { hostOf(url) }, url)
        }

    private fun saveSources(list: List<IptvSource>) {
        val text = list.joinToString("\n") { source ->
            source.name.replace('\t', ' ').replace('\n', ' ') + "\t" + source.url
        }
        prefs.edit().putString("user_m3u", text).apply()
    }

    /** Aviso grande con el motivo exacto por el que no se pudo cargar la lista. */
    private fun showListError(details: String) {
        val d = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.my_list_error_title)
            .setMessage(details.ifBlank { getString(R.string.my_list_error) })
            .setPositiveButton(R.string.close, null)
            .show()
        bigDialog(d)
    }

    // ---------- Videoclub ----------

    /** Abre películas y series de las cuentas Xtream. La TV en directo se pausa sola y sigue al volver. */
    private fun openVod() {
        if (drivingMode) {
            Toast.makeText(this, R.string.vod_driving, Toast.LENGTH_LONG).show()
            return
        }
        if (Xtream.accounts(this).isEmpty()) {
            Toast.makeText(this, R.string.vod_no_account, Toast.LENGTH_LONG).show()
            showIptvDialog()
            return
        }
        startActivity(android.content.Intent(this, VodActivity::class.java))
    }

    // ---------- Actualizaciones ----------

    /** Release pendiente de guardar mientras el usuario elige dónde (por ejemplo, el USB). */
    private var pendingRelease: Release? = null

    /** Selector de archivos del sistema: el usuario elige la carpeta y el nombre del APK. */
    private val saveApk = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
    ) { uri -> val r = pendingRelease; if (uri != null && r != null) downloadTo(r, uri) }

    /** Selector para elegir un APK ya descargado (por ejemplo en el USB) e instalarlo desde la propia app. */
    private val pickApk = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) instalarDesdeArchivo(uri) }

    /** Abre el selector de ficheros para elegir un APK. Pide antes el permiso de instalar si hace falta. */
    private fun installFromFile() {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.update_allow_install, Toast.LENGTH_LONG).show()
            val opened = runCatching {
                startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:$packageName"),
                    ),
                )
            }.isSuccess
            if (!opened) Toast.makeText(this, R.string.update_install_blocked, Toast.LENGTH_LONG).show()
            return
        }
        try {
            pickApk.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
        } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.install_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    /** Copia el APK elegido a la caché (el instalador no puede leer directamente de algunos USB) y lo instala. */
    private fun instalarDesdeArchivo(uri: android.net.Uri) {
        Toast.makeText(this, R.string.install_preparing, Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                val dir = java.io.File(cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val file = java.io.File(dir, "LeapTV-archivo.apk")
                contentResolver.openInputStream(uri).use { inp ->
                    if (inp == null) throw java.io.IOException("No se puede leer el archivo")
                    file.outputStream().use { out -> inp.copyTo(out, 65536) }
                }
                file
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { openInstaller(it) }
                    .onFailure { showMessageToast(getString(R.string.install_error, it.message ?: "?")) }
            }
        }.start()
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

    /** Consulta GitHub. Al arrancar solo avisa si hay versión nueva y no se descartó; desde Ajustes informa siempre. */
    private fun checkForUpdate(manual: Boolean) {
        if (manual) Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show()
        Thread {
            val release = Updates.latest()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    release == null -> if (manual) Toast.makeText(this, R.string.update_error, Toast.LENGTH_LONG).show()
                    !Updates.isNewer(release.version, appVersion()) ->
                        if (manual) Toast.makeText(this, getString(R.string.update_none, appVersion()), Toast.LENGTH_LONG).show()
                    !manual && prefs.getString("skip_version", null) == release.version -> Unit
                    else -> showUpdateDialog(release)
                }
            }
        }.start()
    }

    private fun showUpdateDialog(release: Release) {
        showMenu(
            title = getString(R.string.update_title, release.version),
            rows = listOf(
                MenuRow(R.drawable.ic_download, getColor(R.color.emerald), getString(R.string.update_install),
                    getString(R.string.update_install_sub)) { installNow(release) },
                MenuRow(R.drawable.ic_list, getColor(R.color.sky), getString(R.string.update_download),
                    getString(R.string.update_download_sub)) { pickWhereToSave(release) },
                MenuRow(R.drawable.ic_list, getColor(R.color.amber), getString(R.string.install_file_btn),
                    getString(R.string.install_file_row_sub)) { installFromFile() },
                MenuRow(R.drawable.ic_timer, getColor(R.color.violet), getString(R.string.update_later), null) { },
                MenuRow(R.drawable.ic_trash, getColor(R.color.rose), getString(R.string.update_skip), null) {
                    prefs.edit().putString("skip_version", release.version).apply()
                },
            ),
            footer = getString(R.string.update_footer, appVersion()),
        )
    }

    /** Actualización que espera a que el usuario dé permiso para instalar apps. */
    private var pendingInstall: Release? = null

    /** Instalar ahora: descarga y abre el instalador de Android (tablet o móvil). */
    private fun installNow(release: Release) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            // Android pide permiso una vez: al volver a la app se sigue solo (ver onResume)
            pendingInstall = release
            Toast.makeText(this, R.string.update_allow_install, Toast.LENGTH_LONG).show()
            val opened = runCatching {
                startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:$packageName"),
                    ),
                )
            }.isSuccess
            if (!opened) {
                pendingInstall = null
                Toast.makeText(this, R.string.update_install_blocked, Toast.LENGTH_LONG).show()
            }
            return
        }
        val dir = java.io.File(cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }   // borra descargas anteriores
        val file = java.io.File(dir, release.apkName)
        Toast.makeText(this, getString(R.string.update_downloading, 0), Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                var shown = 0
                Updates.download(release.apkUrl, java.io.FileOutputStream(file)) { p ->
                    if (p >= shown + 25) { shown = p - p % 25; runOnUiThread { showMessageToast(getString(R.string.update_downloading, shown)) } }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onFailure {
                    file.delete()
                    Toast.makeText(this, getString(R.string.update_failed, it.message ?: ""), Toast.LENGTH_LONG).show()
                }
                result.onSuccess { openInstaller(file) }
            }
        }.start()
    }

    private fun openInstaller(file: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.updates", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            // El sistema (por ejemplo el del coche) no deja instalar desde apps: queda la opción del USB
            Toast.makeText(this, R.string.update_install_blocked, Toast.LENGTH_LONG).show()
        }
    }

    private fun pickWhereToSave(release: Release) {
        pendingRelease = release
        try {
            saveApk.launch(release.apkName)
        } catch (e: android.content.ActivityNotFoundException) {
            // El coche no tiene selector de archivos: queda la página de descargas en el navegador
            Toast.makeText(this, R.string.update_no_picker, Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(release.pageUrl)))
            }
        }
    }

    private fun downloadTo(release: Release, uri: android.net.Uri) {
        val progress = Toast.makeText(this, getString(R.string.update_downloading, 0), Toast.LENGTH_SHORT)
        progress.show()
        Thread {
            val result = runCatching {
                val out = contentResolver.openOutputStream(uri) ?: throw java.io.IOException("No se puede escribir ahí")
                var shown = 0
                Updates.download(release.apkUrl, out) { p ->
                    // Avisa cada 25 % para no llenar la pantalla de mensajes
                    if (p >= shown + 25) { shown = p - p % 25; runOnUiThread { showMessageToast(getString(R.string.update_downloading, shown)) } }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { showUpdateDone(release) }
                result.onFailure {
                    runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
                    Toast.makeText(this, getString(R.string.update_failed, it.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun showMessageToast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun showUpdateDone(release: Release) {
        val d = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.update_done_title)
            .setMessage(getString(R.string.update_done_text, release.apkName))
            .setPositiveButton(R.string.close, null)
            .show()
        bigDialog(d)
    }

    /** Solo el dominio, para mostrarlo sin enseñar usuario ni contraseña de Xtream. */
    private fun hostOf(url: String): String =
        runCatching { android.net.Uri.parse(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "enlace M3U"

    // ---------- Créditos y apoyo ----------

    private fun showCredits() {
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.credits_title)
            .setMessage(androidx.core.text.HtmlCompat.fromHtml(getString(R.string.credits_text), androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY))
            .setPositiveButton(R.string.notice_ok, null)
            .show()
        bigDialog(dialog)
        dialog.findViewById<TextView>(android.R.id.message)?.movementMethod =
            android.text.method.LinkMovementMethod.getInstance()
    }

    // ---------- Diagnóstico de conexión ----------

    /** Muestra desde qué país ve internet la conexión (las privadas bloquean fuera de España). */
    private fun showConnectionInfo() {
        Toast.makeText(this, R.string.checking_connection, Toast.LENGTH_SHORT).show()
        Thread {
            val info = runCatching {
                val conn = java.net.URL("https://ipwho.is/").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                val o = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val isp = o.optJSONObject("connection")?.optString("isp").orEmpty()
                val code = o.optString("country_code")
                getString(R.string.connection_info, o.optString("country"), code, o.optString("city"), isp, o.optString("ip")) +
                    if (code.equals("ES", true)) getString(R.string.connection_ok) else getString(R.string.connection_abroad)
            }.getOrElse { getString(R.string.connection_error) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle(R.string.connection_title)
                    .setMessage(info)
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.clear_web) { _, _ -> clearWebData() }
                    .show()
                    .also { bigDialog(it) }
            }
        }.start()
    }

    /** Borra cookies y datos guardados de las webs (por si guardaron una región equivocada). */
    private fun clearWebData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        android.webkit.WebStorage.getInstance().deleteAllData()
        webView?.clearCache(true)
        webView?.clearHistory()
        Toast.makeText(this, R.string.web_cleared, Toast.LENGTH_LONG).show()
        current?.let { if (!it.isNative) openWeb(it.web) }
    }

    // ---------- Formato de imagen ----------
    // 0 = Rellenar (ocupa todo el ancho, recorta un poco arriba/abajo), 1 = Completa (con bordes), 2 = Estirar

    private var format: Int
        get() = prefs.getInt("format", 0)
        set(value) { prefs.edit().putInt("format", value).apply() }

    private fun applyFormat() {
        // En la vista con lista la imagen se ve completa; el formato elegido se aplica a pantalla completa
        val mode = if (!fullscreen) 1 else format
        playerView.resizeMode = when (mode) {
            0 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        formatButton.setText(when (format) { 0 -> R.string.format_zoom; 2 -> R.string.format_fill; else -> R.string.format_fit })
        formatButton.visibility = if (fullscreen) View.VISIBLE else View.GONE
        updateSourceButton()
    }

    private fun cycleFormat() {
        format = (format + 1) % 3
        applyFormat()
        showOverlay()
    }

    private fun showOverlay() {
        overlayHint.setText(if (fullscreen) R.string.hint_fullscreen else R.string.hint_normal)
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 6000)
    }

    private val playerRect = Rect()
    private val buttonRect = Rect()

    private fun touches(v: View, x: Int, y: Int): Boolean =
        v.visibility == View.VISIBLE && v.getGlobalVisibleRect(buttonRect) && buttonRect.contains(x, y)

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val x = ev.rawX.toInt(); val y = ev.rawY.toInt()
        playerArea.getGlobalVisibleRect(playerRect)
        // Los botones (canal +/-, minimizar) no cuentan como doble toque
        if (playerRect.contains(x, y) && !touches(overlay, x, y) && !touches(backToList, x, y)) {
            gestures.onTouchEvent(ev)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> { zap(+1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { zap(-1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- Ciclo de vida ----------

    override fun onResume() {
        super.onResume()
        applySystemBars()
        // Vuelve de dar (o no) el permiso de instalar apps
        pendingInstall?.let { release ->
            pendingInstall = null
            if (android.os.Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) installNow(release)
            else Toast.makeText(this, R.string.update_install_blocked, Toast.LENGTH_LONG).show()
        }
        if (current?.isNative == true) player.play() else webView?.onResume()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        player.pause()
        webView?.onPause()
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        webView?.destroy()
        super.onDestroy()
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    }
}
