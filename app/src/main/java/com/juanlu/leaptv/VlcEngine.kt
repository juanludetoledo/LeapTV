package com.juanlu.leaptv

import android.content.Context
import android.net.Uri
import android.view.View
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
        attachViews(layout, null, false, false)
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

    fun play(url: String, userAgent: String, referer: String?) {
        active = true
        layout.visibility = View.VISIBLE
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

    fun stop() {
        if (!active) return
        active = false
        player.stop()
        layout.visibility = View.GONE
    }

    fun pause() { if (active) player.pause() }

    fun resume() { if (active) player.play() }

    /** 0 = Rellenar, 1 = Completa, 2 = Estirar (los mismos formatos que el reproductor normal). */
    fun setFormat(mode: Int) {
        player.videoScale = when (mode) {
            0 -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            2 -> MediaPlayer.ScaleType.SURFACE_FILL
            else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
        }
    }

    fun release() {
        active = false
        player.setEventListener(null)
        player.stop()
        player.detachViews()
        player.release()
        libVlc.release()
    }
}
