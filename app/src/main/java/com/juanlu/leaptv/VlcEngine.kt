package com.juanlu.leaptv

import android.content.Context
import android.net.Uri
import android.view.View
import androidx.core.view.doOnLayout
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * Segundo reproductor para la TV en directo, basado en VLC.
 *
 * Los canales de emisión Full HD (H.264 entrelazado 1080i con audio MP2, sacados de satélite o TDT)
 * se ven acelerados y desfasados con ExoPlayer. VLC está hecho para este tipo de emisiones y
 * calcula bien los tiempos de cada imagen, como hacen las apps IPTV que usan VLC.
 */
class VlcEngine(
    context: Context,
    val layout: VLCVideoLayout,
    private val onPlaying: () -> Unit,
    private val onBuffering: (Boolean) -> Unit,
    private val onError: () -> Unit,
) {
    private val libVlc = LibVLC(
        context.applicationContext,
        arrayListOf(
            "--network-caching=4000",   // 4 s de colchón para los bajones del 4G
            "--live-caching=4000",
            "--deinterlace=-1",         // quita el entrelazado cuando el vídeo lo es
            "--deinterlace-mode=blend", // ligero para el procesador del coche
            "--audio-time-stretch",
            "--http-reconnect",
        ),
    )
    private val player = MediaPlayer(libVlc).apply {
        setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> onPlaying()
                MediaPlayer.Event.Buffering -> onBuffering(event.buffering < 100f)
                MediaPlayer.Event.EncounteredError, MediaPlayer.Event.EndReached -> if (active) onError()
            }
        }
    }

    /** true mientras VLC es el reproductor del canal actual. */
    var active = false
        private set
    private var attached = false
    private var formatMode = 1

    /**
     * La imagen de VLC se conecta a la capa cuando la capa ya se ve y tiene tamaño
     * (si se conecta oculta, VLC no tiene dónde pintar y solo se oye el sonido).
     */
    private fun attach() {
        if (attached) return
        // TextureView: se dibuja con el resto de la pantalla, nada puede taparla
        player.attachViews(layout, null, false, true)
        attached = true
        applyScale()
    }

    private fun detach() {
        if (!attached) return
        player.detachViews()
        attached = false
    }

    /** Ejecuta [block] cuando la capa ya está colocada en pantalla y tiene tamaño. */
    private fun whenLaidOut(block: () -> Unit) {
        layout.doOnLayout { if (it.width > 0 && it.height > 0) block() else it.post { block() } }
    }

    fun play(url: String, userAgent: String, referer: String?) {
        active = true
        layout.visibility = View.VISIBLE
        // Se espera a que la capa visible tenga tamaño antes de conectar la imagen y arrancar
        whenLaidOut {
            if (!active) return@whenLaidOut
            attach()
            val media = Media(libVlc, Uri.parse(url)).apply {
                setHWDecoderEnabled(true, false)
                addOption(":network-caching=4000")
                addOption(":http-user-agent=$userAgent")
                if (referer != null) addOption(":http-referrer=$referer")
            }
            player.media = media
            media.release()
            player.play()
        }
    }

    fun stop() {
        if (!active) return
        active = false
        player.stop()
        detach()
        layout.visibility = View.GONE
    }

    /** Al salir de la app: se para y se suelta la imagen, como pide VLC. */
    fun pause() {
        if (!active) return
        player.pause()
        detach()
    }

    /** Al volver a la app: se vuelve a conectar la imagen y sigue. */
    fun resume() {
        if (!active) return
        layout.visibility = View.VISIBLE
        whenLaidOut {
            if (!active) return@whenLaidOut
            attach()
            player.play()
        }
    }

    /** 0 = Rellenar, 1 = Completa, 2 = Estirar (los mismos formatos que el reproductor normal). */
    fun setFormat(mode: Int) {
        formatMode = mode
        if (attached) applyScale()
    }

    private fun applyScale() {
        player.videoScale = when (formatMode) {
            0 -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            2 -> MediaPlayer.ScaleType.SURFACE_FILL
            else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
        }
    }

    fun release() {
        active = false
        player.setEventListener(null)
        player.stop()
        detach()
        player.release()
        libVlc.release()
    }
}
