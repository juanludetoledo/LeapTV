package com.juanlu.leaptv

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/** Una fila de menú: icono de color, título grande y subtítulo opcional. */
data class MenuRow(
    val icon: Int,
    val color: Int,
    val title: String,
    val subtitle: String? = null,
    val onClick: () -> Unit,
)

/** Una lista IPTV del usuario: nombre para mostrar y enlace M3U completo. */
data class IptvSource(val name: String, val url: String)

/** Un campo de formulario. Las contraseñas se ocultan; los enlaces usan teclado de URL. */
data class FormField(
    val hint: String,
    val password: Boolean = false,
    val url: Boolean = false,
    val value: String = "",
)

// ---------- Piezas de construcción ----------

private fun Activity.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

private fun Activity.colorOf(id: Int): Int = ContextCompat.getColor(this, id)

private fun Activity.roundedBox(fill: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
    }

/** Ventana ancha: casi toda la pantalla en vertical y dos tercios en horizontal (coche o tablet). */
private fun Activity.sizeDialog(d: AlertDialog) {
    val dm = resources.displayMetrics
    val landscape = dm.widthPixels > dm.heightPixels
    d.window?.setLayout(
        (dm.widthPixels * if (landscape) 0.7 else 0.94).toInt(),
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )
}

private fun Activity.textView(text: String, sizeRes: Int, colorId: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        setTextColor(colorOf(colorId))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(sizeRes))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.15f)
    }

private fun Activity.header(title: String): TextView =
    textView(title, R.dimen.menu_title, R.color.text, bold = true).apply {
        setPadding(dp(6), dp(4), dp(6), dp(14))
    }

private fun Activity.footerText(text: String): TextView =
    textView(text, R.dimen.menu_sub, R.color.text_dim).apply {
        setPadding(dp(6), dp(12), dp(6), dp(6))
    }

private fun Activity.column(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(18), dp(12), dp(18), dp(12))
}

private fun Activity.scrollOf(content: View): ScrollView = ScrollView(this).apply { addView(content) }

/** Fila tocable: fondo redondeado con efecto de pulsación. */
private fun Activity.rowView(
    title: String,
    subtitle: String?,
    badgeIcon: Int?,
    badgeColor: Int,
    trailingIcon: Int?,
    trailingColor: Int,
    onTap: () -> Unit,
): View {
    val rowBackground = RippleDrawable(
        ColorStateList.valueOf(0x3314B8A6),
        roundedBox(colorOf(R.color.row), 18),
        null,
    )
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(18), dp(14))
        background = rowBackground
        isClickable = true
        isFocusable = true
        setOnClickListener { onTap() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(10) }
    }

    if (badgeIcon != null) {
        val badge = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(16) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(badgeColor)
            }
        }
        badge.addView(ImageView(this).apply {
            setImageResource(badgeIcon)
            setColorFilter(Color.WHITE)
            layoutParams = FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER)
        })
        box.addView(badge)
    }

    val texts = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    texts.addView(textView(title, R.dimen.menu_text, R.color.text, bold = true))
    if (subtitle != null) texts.addView(textView(subtitle, R.dimen.menu_sub, R.color.text_dim))
    box.addView(texts)

    // Columna fija a la derecha: así las filas con y sin icono quedan alineadas
    val trailingSize = dp(30)
    if (trailingIcon != null) {
        box.addView(ImageView(this).apply {
            setImageResource(trailingIcon)
            setColorFilter(trailingColor)
            layoutParams = LinearLayout.LayoutParams(trailingSize, trailingSize)
        })
    } else {
        box.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(trailingSize, trailingSize) })
    }
    return box
}

// ---------- Menús públicos ----------

/** Menú a pantalla casi completa: filas grandes con icono de color y flecha. */
fun Activity.showMenu(title: String, rows: List<MenuRow>, footer: String? = null) {
    lateinit var dialog: AlertDialog
    val list = column()
    list.addView(header(title))
    rows.forEach { row ->
        list.addView(
            rowView(
                title = row.title,
                subtitle = row.subtitle,
                badgeIcon = row.icon,
                badgeColor = row.color,
                trailingIcon = R.drawable.ic_next,
                trailingColor = colorOf(R.color.text_dim),
            ) {
                dialog.dismiss()
                row.onClick()
            },
        )
    }
    if (footer != null) list.addView(footerText(footer))
    dialog = AlertDialog.Builder(this)
        .setView(scrollOf(list))
        .setNegativeButton(R.string.close, null)
        .show()
    sizeDialog(dialog)
}

/** Lista de opciones: la elegida se marca con un check y se aplica al tocarla. */
fun Activity.showChoice(
    title: String,
    message: String?,
    options: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    lateinit var dialog: AlertDialog
    val list = column()
    list.addView(header(title))
    if (message != null) list.addView(footerText(message))
    options.forEachIndexed { index, label ->
        val isSelected = index == selected
        list.addView(
            rowView(
                title = label,
                subtitle = null,
                badgeIcon = null,
                badgeColor = 0,
                trailingIcon = if (isSelected) R.drawable.ic_check else null,
                trailingColor = colorOf(R.color.accent),
            ) {
                dialog.dismiss()
                onPick(index)
            },
        )
    }
    dialog = AlertDialog.Builder(this)
        .setView(scrollOf(list))
        .setNegativeButton(R.string.close, null)
        .show()
    sizeDialog(dialog)
}

/**
 * Formulario con campos grandes. onOk devuelve true si los datos son válidos
 * (entonces se cierra); si no, el formulario sigue abierto.
 */
fun Activity.showForm(title: String, fields: List<FormField>, onOk: (List<String>) -> Boolean) {
    val list = column()
    list.addView(header(title))
    val inputs = fields.map { field ->
        EditText(this).apply {
            hint = field.hint
            setText(field.value)
            setTextColor(colorOf(R.color.text))
            setHintTextColor(colorOf(R.color.text_dim))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.menu_text))
            inputType = when {
                field.password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                field.url -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                else -> InputType.TYPE_CLASS_TEXT
            }
            background = roundedBox(colorOf(R.color.row), 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
    }
    inputs.forEach { list.addView(it) }

    val dialog = AlertDialog.Builder(this)
        .setView(scrollOf(list))
        .setPositiveButton(R.string.my_list_save, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    dialog.show()
    sizeDialog(dialog)
    dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.dialog_button))
        setTextColor(colorOf(R.color.accent))
        isAllCaps = false
        setOnClickListener {
            if (onOk(inputs.map { it.text.toString().trim() })) dialog.dismiss()
        }
    }
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.dialog_button))
        setTextColor(colorOf(R.color.text_dim))
        isAllCaps = false
    }
}

/** Texto largo con letra grande (apartados del manual). [onBack] añade un botón para volver al índice. */
fun Activity.showText(title: String, body: CharSequence, backLabel: String? = null, onBack: (() -> Unit)? = null) {
    val list = column()
    list.addView(header(title))
    list.addView(textView("", R.dimen.menu_text, R.color.text).apply {
        text = body
        setLineSpacing(0f, 1.3f)
        setPadding(dp(6), 0, dp(6), dp(8))
    })
    val builder = AlertDialog.Builder(this)
        .setView(scrollOf(list))
        .setNegativeButton(R.string.close, null)
    if (backLabel != null && onBack != null) builder.setPositiveButton(backLabel) { _, _ -> onBack() }
    val dialog = builder.show()
    sizeDialog(dialog)
    listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE).forEach { which ->
        dialog.getButton(which)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.dialog_button))
            isAllCaps = false
            setTextColor(colorOf(if (which == AlertDialog.BUTTON_POSITIVE) R.color.accent else R.color.text_dim))
        }
    }
}
