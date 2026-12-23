package com.juanlu.leaptv

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Audio pensado para la pantalla del coche.
 *
 * Los canales Full HD suelen llevar sonido AC3/E-AC3 5.1. Algunas pantallas de coche informan mal de
 * por dónde va el audio cuando reciben 6 canales (o audio "en paso directo"), y como la imagen se
 * sincroniza con ese reloj, se ve acelerada y desfasada. Aquí el audio siempre se decodifica y se
 * entrega en estéreo de 16 bits, que es lo que estas pantallas manejan bien.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object StereoAudio {

    /**
     * [ffmpegFirst]: FFmpeg antes que el decodificador del coche (videoclub) o solo como respaldo (TV).
     * [ffmpeg] = false: sin FFmpeg, solo el decodificador del coche (modo de compatibilidad).
     */
    fun renderers(context: Context, ffmpegFirst: Boolean, ffmpeg: Boolean = true): DefaultRenderersFactory =
        object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink =
                // Sin contexto: no se usa el paso directo de AC3/DTS aunque el coche diga que lo admite
                @Suppress("DEPRECATION")
                DefaultAudioSink.Builder()
                    .setEnableFloatOutput(false)
                    .setAudioProcessors(arrayOf<AudioProcessor>(downmix()))
                    .build()
        }
            .setExtensionRendererMode(
                when {
                    !ffmpeg -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                    ffmpegFirst -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                    else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                },
            )
            .setEnableDecoderFallback(true)

    /** Mezcla de 1 a 8 canales a estéreo (orden de canales de Android). */
    private fun downmix(): ChannelMixingAudioProcessor {
        val c = 0.707f
        // Peso de cada canal de entrada en (izquierda, derecha)
        val FL = floatArrayOf(1f, 0f)
        val FR = floatArrayOf(0f, 1f)
        val FC = floatArrayOf(c, c)
        val LFE = floatArrayOf(0f, 0f)
        val L = floatArrayOf(c, 0f)   // trasero o lateral izquierdo
        val R = floatArrayOf(0f, c)   // trasero o lateral derecho
        val BC = floatArrayOf(0.5f, 0.5f)
        val layouts = mapOf(
            1 to listOf(floatArrayOf(1f, 1f)),
            2 to listOf(FL, FR),
            3 to listOf(FL, FR, FC),
            4 to listOf(FL, FR, L, R),
            5 to listOf(FL, FR, FC, L, R),
            6 to listOf(FL, FR, FC, LFE, L, R),
            7 to listOf(FL, FR, FC, LFE, BC, L, R),
            8 to listOf(FL, FR, FC, LFE, L, R, L, R),
        )
        val processor = ChannelMixingAudioProcessor()
        for ((inputs, rows) in layouts) {
            // Se baja el volumen lo justo para que la suma de delanteros y central no sature
            val scale = when {
                inputs <= 2 -> 1f
                else -> 1f / (1f + c)
            }
            val coefficients = FloatArray(inputs * 2)
            rows.forEachIndexed { i, w ->
                coefficients[i * 2] = w[0] * scale
                coefficients[i * 2 + 1] = w[1] * scale
            }
            processor.putChannelMixingMatrix(ChannelMixingMatrix(inputs, 2, coefficients))
        }
        return processor
    }

    /** Texto corto con el formato de vídeo y audio, por ejemplo "1920×1080 · 50 fps · H.264 · Audio E-AC3 5.1". */
    fun describe(video: Format?, audio: Format?): String {
        val parts = mutableListOf<String>()
        if (video != null) {
            if (video.width > 0) parts += "${video.width}×${video.height}"
            if (video.frameRate > 0) parts += "%.0f fps".format(video.frameRate)
            parts += when (video.sampleMimeType) {
                MimeTypes.VIDEO_H264 -> "H.264"
                MimeTypes.VIDEO_H265 -> "HEVC"
                MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
                else -> video.sampleMimeType?.substringAfter('/')?.uppercase() ?: "?"
            }
        }
        if (audio != null) {
            val codec = when (audio.sampleMimeType) {
                MimeTypes.AUDIO_AC3 -> "AC3"
                MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC3"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MP2"
                MimeTypes.AUDIO_DTS -> "DTS"
                else -> audio.sampleMimeType?.substringAfter('/')?.uppercase() ?: "?"
            }
            val ch = when (audio.channelCount) {
                1 -> "mono"; 2 -> "estéreo"; 6 -> "5.1"; 8 -> "7.1"
                Format.NO_VALUE -> ""
                else -> "${audio.channelCount} canales"
            }
            val khz = if (audio.sampleRate > 0) " " + "%.1f kHz".format(audio.sampleRate / 1000.0) else ""
            parts += ("Audio $codec $ch".trim() + khz)
        }
        return parts.joinToString(" · ")
    }
}
