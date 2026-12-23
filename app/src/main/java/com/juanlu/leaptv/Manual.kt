package com.juanlu.leaptv

import android.app.Activity
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan

/** Un apartado del manual: icono, color, título, resumen y texto. */
private class Section(val icon: Int, val color: Int, val title: String, val summary: String, val body: String)

/**
 * Manual dentro de la app (Ajustes → Manual). Las líneas que empiezan por "## " salen en negrita
 * como subtítulo; el resto es texto normal.
 */
private val sections = listOf(
    Section(R.drawable.ic_tv, R.color.accent, "Primeros pasos", "Qué es LeapTV y cómo se usa",
        """
LeapTV sirve para ver en la pantalla del coche la TDT española en directo, tus listas IPTV y su videoclub.

## La pantalla principal
• A la izquierda tienes la lista de canales y, arriba, las categorías (Generalistas, Informativos, Deportivos…).
• Toca un canal para verlo a la derecha.
• Arriba están los botones Ajustes, Videoclub y el corazón de Créditos.

## Conexión
• Comparte la wifi del móvil con el coche. Los canales públicos funcionan casi siempre.
• Las cadenas privadas (Antena 3, Telecinco, Cuatro, laSexta…) se ven en su web oficial y necesitan una conexión de España.
• Toca el título «LeapTV» para ver por dónde sales a internet (país, ciudad y compañía).
""".trimIndent()),

    Section(R.drawable.ic_fullscreen, R.color.sky, "Ver un canal", "Pantalla completa, formato, cambiar de canal",
        """
## Pantalla completa
• Doble toque sobre la imagen: pantalla completa. Otro doble toque, o el botón «Canales», vuelve a la lista.

## Botones sobre la imagen
Toca la imagen una vez y aparecen:
• Anterior y Siguiente: cambian de canal dentro de la lista.
• Formato (solo en pantalla completa): Rellenar, Completa o Estirar, para quitar las bandas negras.
• Fuente: si un canal tiene varias fuentes y una falla, pasa a la siguiente.
• Ampliar o Minimizar.

## Qué están echando (guía)
• Al cambiar de canal sale un cartel con lo que echan ahora (con su hora de inicio y fin) y lo siguiente.
• En la lista, debajo de cada canal, ves el programa actual.
• Funciona con los canales de la TDT y con los de cuentas Xtream (lo da el proveedor). Si un canal no tiene guía, solo sale su nombre.

## Información del canal
Al tocar la imagen, debajo del nombre del canal sale su formato: resolución, imágenes por segundo, tipo de audio y su frecuencia.
""".trimIndent()),

    Section(R.drawable.ic_heart, R.color.rose, "Favoritos y recientes", "Tus canales a mano",
        """
## Favoritos
• Mantén pulsado un canal para añadirlo a «★ Favoritos». Vuelve a mantenerlo pulsado para quitarlo.

## Recientes
• En «Recientes» salen los últimos 20 canales que has visto, el último primero.
""".trimIndent()),

    Section(R.drawable.ic_list, R.color.violet, "Listas IPTV", "Añadir tu lista M3U o cuenta Xtream",
        """
Ve a Ajustes → Listas IPTV → Añadir lista.

## Enlace M3U
• Elige «Enlace M3U» y pega el enlace completo que te dio tu proveedor (empieza por http).

## Cuenta Xtream
• Elige «Cuenta Xtream» y rellena por separado: servidor (http://dominio:puerto), usuario y contraseña.
• Si tienes un enlace largo con get.php, puedes pegarlo entero como «Enlace M3U».

## Después
• Los canales de la lista aparecen como categorías nuevas.
• «Actualizar todas las listas» vuelve a descargarlas.
• Toca una lista para quitarla.

Usa solo listas a las que tengas derecho: las de tu proveedor o listas públicas legales.
""".trimIndent()),

    Section(R.drawable.ic_movie, R.color.amber, "Videoclub", "Películas y series de tu cuenta Xtream",
        """
Pulsa «Videoclub» arriba. Necesita una cuenta Xtream añadida en Listas IPTV.

## Moverse
• Arriba eliges Películas o Series.
• A la izquierda (en el coche) o arriba (en el móvil) están las categorías: Seguir viendo, Novedades, Favoritas, Todas y las del proveedor (estrenos, plataformas, años…), con el número de títulos.
• El buscador encuentra títulos aunque no pongas tildes.
• «Ordenar» cambia entre Recientes, A–Z y Mejor nota.

## Ver
• Toca una película para ver su ficha y pulsa Ver, Continuar o Desde el principio.
• En las series eliges la temporada y luego el episodio.
• Mantén pulsada una carátula para añadirla a Favoritas.

## Durante la película
• Toca la pantalla para ver los controles: pausa, 30 s adelante, 10 s atrás y Volver.
• Arriba a la derecha ves lo cargado y la velocidad de tu conexión.
• Al salir, la película queda en «Seguir viendo» donde la dejaste.
""".trimIndent()),

    Section(R.drawable.ic_car, R.color.amber, "Modo conducción", "Solo audio mientras conduces",
        """
• Ajustes → Modo conducción → «Solo audio».
• Se oye el canal pero no se ve la imagen.
• Las cadenas privadas (web) y el videoclub no funcionan en este modo.
• Cada vez que abres la app empieza desactivado: lo decides tú.
""".trimIndent()),

    Section(R.drawable.ic_timer, R.color.violet, "Apagado automático", "Para dormirte viendo la tele",
        """
• Ajustes → Apagado automático y elige 15 min, 30 min, 1 h, 1 h 30 min o 2 h.
• Al acabar el tiempo se para la imagen y se cierra la app.
• Si cierras la app antes, el temporizador se borra.
""".trimIndent()),

    Section(R.drawable.ic_tune, R.color.sky, "Ajustes de pantalla", "Barras del coche e información del vídeo",
        """
## Barras del coche
• Ajustes → Barras del coche: «Visibles» u «Ocultas en pantalla completa».
• Si están ocultas, desliza desde el borde para verlas un momento.

## Canales Full HD
• Ajustes → Canales Full HD: «Ocultar si hay versión HD» (recomendado) o «Mostrar todos».
• Si un canal no tiene versión HD, su Full HD se mantiene.

## Información del vídeo
Al tocar la imagen de un canal, debajo del nombre ves la resolución, las imágenes por segundo, el tipo de vídeo y audio, quién lo decodifica (el chip o el procesador) y las imágenes perdidas. Si «Imágenes perdidas» sube sin parar, el equipo no da abasto con ese canal: usa su versión HD.
""".trimIndent()),

    Section(R.drawable.ic_download, R.color.emerald, "Actualizar la app", "Descargar la nueva versión al USB",
        """
• Al abrir la app, si hay una versión nueva, sale un aviso. También puedes ir a Ajustes → Buscar actualizaciones.
## En tablet o móvil: Instalar ahora
• Pulsa «Instalar ahora». La primera vez Android te pide permitir que LeapTV instale apps: activa «Permitir de esta fuente» y vuelve atrás.
• Se descarga y se abre el instalador: pulsa Actualizar.

## En el coche: Guardar en el USB
• Pulsa «Guardar en el USB» y elige el USB.
• Luego instálala como siempre: abre Vivaldi, entra en los archivos, elige el USB y toca el archivo.

Tus favoritos, listas y ajustes se conservan.
""".trimIndent()),

    Section(R.drawable.ic_refresh, R.color.rose, "Problemas frecuentes", "Qué hacer si algo falla",
        """
## «No se pudo cargar la lista» con el error 403
El proveedor rechaza la conexión. Desactiva la VPN, cierra la app IPTV en otros aparatos (muchas cuentas solo permiten una conexión) y vuelve a probar. Si sigue igual, consulta con tu proveedor.

## Las privadas piden cuenta o dicen «fuera de España»
Tu conexión no sale por España. Comparte la wifi del móvil con una compañía española y toca «LeapTV» para comprobarlo.

## Se corta o se queda parado
Con 4G hay bajones. En películas, pon pausa uno o dos minutos al empezar para que cargue. Si «Conexión» es menor que lo que pide la película, la conexión no da para esa calidad.

## Un canal Full HD va desfasado con el sonido
Algunos canales Full HD de emisión (50 imágenes por segundo) no se ven bien en la pantalla del coche. Usa su versión HD: es el mismo contenido. Por eso, en Ajustes → Canales Full HD, viene marcado «Ocultar si hay versión HD».

## Una película no tiene sonido
Toca el engranaje de los controles y prueba otra pista de audio.
""".trimIndent()),
)

/** Convierte las líneas "## " en subtítulos en negrita. */
private fun render(body: String): CharSequence {
    val out = SpannableStringBuilder()
    body.lines().forEachIndexed { i, line ->
        if (i > 0) out.append('\n')
        if (line.startsWith("## ")) {
            if (i > 0) out.append('\n')
            val start = out.length
            out.append(line.removePrefix("## "))
            out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            out.append(line)
        }
    }
    return out
}

/** Índice del manual: cada apartado con su icono; al tocarlo se abre y se puede volver al índice. */
fun Activity.showManual() {
    showMenu(
        title = getString(R.string.manual_title),
        rows = sections.map { s ->
            MenuRow(s.icon, getColor(s.color), s.title, s.summary) {
                showText(s.title, render(s.body), getString(R.string.manual_back)) { showManual() }
            }
        },
        footer = getString(R.string.manual_footer),
    )
}
