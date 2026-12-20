package com.juanlu.leaptv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Reproductor del videoclub: pantalla completa, pausa, avance y retroceso, y recuerda por dónde ibas. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VodPlayerActivity : AppCompatActivity() {

    companion object {
        fun start(ctx: Context, url: String, title: String, poster: String, fromStart: Boolean = false) {
            ctx.startActivity(
                Intent(ctx, VodPlayerActivity::class.java)
                    .putExtra("url", url).putExtra("title", title)
                    .putExtra("poster", poster).putExtra("fromStart", fromStart),
            )
        }
    }

    private lateinit var player: ExoPlayer
    private lateinit var titleView: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var statsView: TextView
    /** Última velocidad de descarga medida por el reproductor, en bits por segundo. */
    private var bitrate = 0L
    private val updateStats = object : Runnable {
        override fun run() {
            val buffered = player.totalBufferedDuration
            val speed = if (bitrate > 0) getString(R.string.vod_stats_speed, bitrate / 1_000_000.0) else getString(R.string.vod_stats_measuring)
            val video = player.videoFormat?.bitrate?.takeIf { it > 0 }?.let { getString(R.string.vod_stats_needs, it / 1_000_000.0) }.orEmpty()
            statsView.text = getString(R.string.vod_stats, VodProgress.format(buffered), speed) + video
            handler.postDelayed(this, 1000)
        }
    }
    private lateinit var errorView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var url = ""
    private var title = ""
    private var poster = ""

    private val autoSave = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 15_000)
        }
    }
    /** Reintentos seguidos tras un error; vuelve a 0 cuando el vídeo arranca. */
    private var retries = 0

    /**
     * Muchos proveedores rechazan un momento la conexión nueva que se abre al saltar a otro punto
     * (403, 458, 5xx…). Por defecto el reproductor lo da por perdido: aquí lo reintenta con calma.
     */
    private class PatientPolicy : DefaultLoadErrorHandlingPolicy(6) {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (info.exception is HttpDataSource.HttpDataSourceException) (800L * info.errorCount).coerceAtMost(3000L)
            else super.getRetryDelayMsFor(info)
    }

    private val hideTitle = Runnable { topBar.animate().alpha(0f).setDuration(400).withEndAction { topBar.visibility = View.INVISIBLE }.start() }

    private fun showTopBar() {
        topBar.visibility = View.VISIBLE
        topBar.animate().alpha(1f).setDuration(200).start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        url = intent.getStringExtra("url").orEmpty()
        title = intent.getStringExtra("title").orEmpty()
        poster = intent.getStringExtra("poster").orEmpty()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val playerView = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 4000
            setShowNextButton(false)
            setShowPreviousButton(false)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            keepScreenOn = true
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        // Barra de arriba: botón Volver (en el coche no hay botón atrás) y título
        val d = resources.displayMetrics.density
        topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding((20 * d).toInt(), (20 * d).toInt(), (20 * d).toInt(), (28 * d).toInt())
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xCC000000.toInt(), 0x00000000),
            )
        }
        val back = TextView(this).apply {
            text = getString(R.string.vod_back)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.chip_text))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_prev, 0, 0, 0)
            compoundDrawablePadding = (6 * d).toInt()
            gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x99000000.toInt())
                setStroke((2 * d).toInt(), 0x66FFFFFF)
                cornerRadius = 40 * d
            }
            setPadding((18 * d).toInt(), (12 * d).toInt(), (22 * d).toInt(), (12 * d).toInt())
            isClickable = true
            setOnClickListener { finish() }
        }
        topBar.addView(back)
        titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.menu_text))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setShadowLayer(8f, 0f, 2f, Color.BLACK)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding((18 * d).toInt(), 0, 0, 0)
        }
        topBar.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
        // Colchón cargado y velocidad real: para saber si los cortes son de la conexión o del proveedor
        statsView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.small_text))
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
            gravity = Gravity.END
            setPadding((12 * d).toInt(), 0, 0, 0)
        }
        topBar.addView(statsView)
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        errorView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.menu_text))
            gravity = Gravity.CENTER
            visibility = View.GONE
            val p = (32 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        root.addView(errorView, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        setContentView(root)

        // Barras del coche según Ajustes: ocultas (se muestran deslizando) o visibles
        if (getSharedPreferences("leaptv", Context.MODE_PRIVATE).getBoolean("hide_bars", false)) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, root).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(ChannelRepository.LIST_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
        // FFmpeg primero para el audio: así suenan AC3, E-AC3, DTS… aunque el coche no los soporte
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        // Colchón grande para conexiones 4G: carga hasta 3 minutos por delante para aguantar los bajones,
        // sin pasar de un tercio de la memoria de la app (los datos se guardan en memoria)
        val maxBytes = (Runtime.getRuntime().maxMemory() / 3).coerceAtMost(160L * 1024 * 1024).toInt()
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                60_000,   // intenta tener siempre al menos 1 minuto cargado
                180_000,  // y hasta 3 minutos
                2_500,    // arranca en cuanto hay 2,5 s
                10_000,   // tras un corte, espera a 10 s para no volver a cortarse enseguida
            )
            .setTargetBufferBytes(maxBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http).setLoadErrorHandlingPolicy(PatientPolicy()))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        playerView.player = player
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onBandwidthEstimate(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long,
            ) {
                bitrate = bitrateEstimate
            }
        })
        player.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    errorView.visibility = View.GONE
                    retries = 0
                }
                if (state == Player.STATE_ENDED) {
                    VodProgress.remove(this@VodPlayerActivity, url)
                    finish()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // Si aun así falla, se vuelve a conectar en el mismo punto (hasta 3 veces)
                if (retries < 3) {
                    retries++
                    errorView.text = getString(R.string.vod_reconnecting)
                    errorView.visibility = View.VISIBLE
                    handler.postDelayed({
                        player.prepare()
                        player.play()
                    }, 1500L * retries)
                    return
                }
                errorView.text = getString(R.string.vod_play_error, describe(error))
                errorView.visibility = View.VISIBLE
            }
        })

        player.setMediaItem(MediaItem.fromUri(url))
        val saved = if (intent.getBooleanExtra("fromStart", false)) null else VodProgress.get(this, url)
        if (saved != null && saved.position > 10_000) {
            player.seekTo(saved.position)
            Toast.makeText(this, getString(R.string.vod_resumed, VodProgress.format(saved.position)), Toast.LENGTH_LONG).show()
        }
        player.prepare()
        player.playWhenReady = true

        // El título se ve al empezar y cada vez que se tocan los controles
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            handler.removeCallbacks(hideTitle)
            if (visibility == View.VISIBLE) showTopBar()
            else handler.postDelayed(hideTitle, 300)
        })
        handler.postDelayed(hideTitle, 4000)
        handler.postDelayed(autoSave, 15_000)
        handler.post(updateStats)
    }

    /** Código del error con el código HTTP si lo hay (por ejemplo "servidor 403"). */
    private fun describe(error: PlaybackException): String {
        var cause: Throwable? = error.cause
        while (cause != null) {
            if (cause is HttpDataSource.InvalidResponseCodeException) return getString(R.string.vod_http_code, cause.responseCode)
            cause = cause.cause
        }
        return error.errorCodeName
    }

    /** Guarda la posición. Si casi ha terminado, la quita de Seguir viendo. */
    private fun saveProgress() {
        val pos = player.currentPosition
        val dur = player.duration
        if (dur <= 0 || pos < 10_000) return
        if (dur - pos < 120_000) VodProgress.remove(this, url)
        else VodProgress.save(this, VodProgress.Entry(url, title, poster, pos, dur))
    }

    override fun onPause() {
        super.onPause()
        saveProgress()
        player.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        super.onDestroy()
    }
}
