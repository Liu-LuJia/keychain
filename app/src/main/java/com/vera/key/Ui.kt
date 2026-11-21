package com.vera.key

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.*

object Appearance {
    private fun prefs(c: Context) = c.getSharedPreferences("appearance_settings", Context.MODE_PRIVATE)
    fun mode(c: Context) = prefs(c).getString("mode", "system") ?: "system"
    fun scale(c: Context) = prefs(c).getFloat("scale", 1f).coerceIn(0.85f, 1.5f)
    fun radius(c: Context) = prefs(c).getInt("radius", 12).coerceIn(0, 24)
    fun accent(c: Context) = prefs(c).getInt("accent", 0xFF315F8C.toInt())
    fun save(c: Context, mode: String? = null, scale: Float? = null, radius: Int? = null, accent: Int? = null) {
        prefs(c).edit().apply {
            mode?.let { putString("mode", it) }
            scale?.let { putFloat("scale", it) }
            radius?.let { putInt("radius", it) }
            accent?.let { putInt("accent", it) }
        }.apply()
    }
    fun context(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or when (mode(base)) {
            "dark" -> Configuration.UI_MODE_NIGHT_YES
            "light" -> Configuration.UI_MODE_NIGHT_NO
            else -> base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        }
        config.fontScale *= scale(base)
        return base.createConfigurationContext(config)
    }
}

object Palette {
    var dark = false; private set
    var PRIMARY = 0xFF315F8C.toInt(); private set
    var ON_PRIMARY = Color.WHITE; private set
    var BG = 0xFFF5F6F8.toInt(); private set
    var SURFACE = Color.WHITE; private set
    var TEXT = 0xFF1F2933.toInt(); private set
    var MUTED = 0xFF606975.toInt(); private set
    var LINE = 0xFFDFE3E8.toInt(); private set
    var DANGER = 0xFFB3261E.toInt(); private set
    var radius = 12; private set
    private fun luminance(color: Int): Double {
        fun channel(n: Int): Double {
            val v = n / 255.0
            return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
    }
    private fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }
    fun load(c: Context) {
        dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        BG = if (dark) Color.BLACK else 0xFFF5F6F8.toInt()
        SURFACE = if (dark) 0xFF191919.toInt() else Color.WHITE
        TEXT = if (dark) 0xFFF2F2F2.toInt() else 0xFF1F2933.toInt()
        MUTED = if (dark) 0xFFB7BCC4.toInt() else 0xFF606975.toInt()
        LINE = if (dark) 0xFF383838.toInt() else 0xFFDFE3E8.toInt()
        DANGER = if (dark) 0xFFFFA49D.toInt() else 0xFFB3261E.toInt()
        val raw = Appearance.accent(c)
        val end = if (dark) 255 else 0
        PRIMARY = raw
        for (step in 0..100) {
            val f = step / 100f
            val candidate = Color.rgb(
                (Color.red(raw) * (1-f) + end*f).toInt(),
                (Color.green(raw) * (1-f) + end*f).toInt(),
                (Color.blue(raw) * (1-f) + end*f).toInt())
            PRIMARY = candidate
            if (contrast(candidate, SURFACE) >= 4.5 && contrast(candidate, BG) >= 4.5) break
        }
        ON_PRIMARY = if (contrast(PRIMARY, Color.WHITE) >= contrast(PRIMARY, Color.BLACK)) Color.WHITE else Color.BLACK
        radius = Appearance.radius(c)
    }
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun Activity.secureWindow() {
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    window.statusBarColor = Palette.BG
    window.navigationBarColor = Palette.BG
    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Palette.BG))
    if (Build.VERSION.SDK_INT >= 30) {
        // Force DecorView creation, then wait for attachment before accessing its controller.
        // Some PhoneWindow implementations dereference an uncreated DecorView internally.
        val decor = window.decorView
        window.setDecorFitsSystemWindows(false)
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val appearance = if (Palette.dark) 0 else mask
        fun applyAppearance() {
            decor.windowInsetsController?.setSystemBarsAppearance(appearance, mask)
        }
        if (decor.isAttachedToWindow) {
            applyAppearance()
        } else {
            decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.removeOnAttachStateChangeListener(this)
                    applyAppearance()
                }
                override fun onViewDetachedFromWindow(view: View) = Unit
            })
        }
    } else {
        window.decorView.systemUiVisibility = if (Palette.dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
}

fun Context.vertical(padding: Int = 0) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    if (padding > 0) setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
}
fun Context.horizontal(padding: Int = 0) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    if (padding > 0) setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
}
// All callers, including legacy radius arguments, follow the saved app corner setting.
@Suppress("UNUSED_PARAMETER")
fun Context.rounded(color: Int, radius: Int = Palette.radius, strokeColor: Int? = null) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(Palette.radius).toFloat()
        strokeColor?.let { setStroke(dp(1), it) }
    }
fun Context.clickBackground(color: Int = Color.TRANSPARENT) =
    RippleDrawable(ColorStateList.valueOf((Palette.PRIMARY and 0x00FFFFFF) or 0x33000000), rounded(color), rounded(Color.WHITE))
fun Context.titleText(text: String, size: Float = 20f) = bodyText(text, size).apply {
    setTypeface(typeface, Typeface.BOLD)
}
fun Context.bodyText(text: String = "", size: Float = 16f, color: Int = Palette.TEXT) = TextView(this).apply {
    this.text = text
    textSize = size
    setTextColor(color)
}
fun Context.field(hint: String, password: Boolean = false, multiline: Boolean = false) = EditText(this).apply {
    this.hint = hint
    textSize = 16f
    minHeight = dp(48)
    setTextColor(Palette.TEXT)
    setHintTextColor(Palette.MUTED)
    setPadding(dp(12), dp(10), dp(12), dp(10))
    background = rounded(Palette.SURFACE, strokeColor = Palette.LINE)
    backgroundTintList = null
    highlightColor = (Palette.PRIMARY and 0x00FFFFFF) or 0x55000000
    if (Build.VERSION.SDK_INT >= 29) {
        textCursorDrawable = GradientDrawable().apply { setColor(Palette.PRIMARY); setSize(dp(2), dp(24)) }
        textSelectHandle?.setTint(Palette.PRIMARY)
        textSelectHandleLeft?.setTint(Palette.PRIMARY)
        textSelectHandleRight?.setTint(Palette.PRIMARY)
    }
    inputType = when {
        password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        else -> InputType.TYPE_CLASS_TEXT
    }
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    isSaveEnabled = false
    if (multiline) { minLines = 2; gravity = Gravity.TOP } else isSingleLine = true
}
fun Context.primaryButton(text: String) = textButton(text, Palette.ON_PRIMARY).apply {
    background = clickBackground(Palette.PRIMARY)
}
fun Context.textButton(text: String, color: Int = Palette.PRIMARY) = Button(this).apply {
    this.text = text
    textSize = 15f
    setTextColor(color)
    isAllCaps = false
    minWidth = dp(48); minimumWidth = dp(48)
    minHeight = dp(48); minimumHeight = dp(48)
    setPadding(dp(12), dp(8), dp(12), dp(8))
    background = clickBackground()
    backgroundTintList = null
    stateListAnimator = null
}
fun Context.iconButton(icon: Int, label: String, color: Int = Palette.PRIMARY) = ImageButton(this).apply {
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(color)
    contentDescription = label
    tooltipText = label
    setPadding(dp(15), dp(15), dp(15), dp(15))
    background = clickBackground()
    backgroundTintList = null
    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
}
fun Context.toolbar(title: String, back: (() -> Unit)? = null, action: View? = null) = horizontal().apply {
    minimumHeight = dp(56)
    setPadding(dp(4), dp(4), dp(4), dp(4))
    if (back != null) addView(iconButton(R.drawable.ic_back, "返回").apply { setOnClickListener { back() } })
    val heading = titleText(title).apply { setPadding(dp(if (back == null) 12 else 4), 0, dp(8), 0) }
    addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    action?.let { addView(it) }
}
fun Context.settingsRow(title: String, value: String = "", icon: Int = R.drawable.ic_chevron, action: () -> Unit) = horizontal().apply {
    minimumHeight = dp(52)
    setPadding(dp(12), dp(6), dp(4), dp(6))
    background = clickBackground()
    addView(bodyText(title), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (value.isNotEmpty()) addView(bodyText(value, 14f, Palette.MUTED).apply {
        gravity = Gravity.END
        setPadding(dp(8), 0, dp(4), 0)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f))
    addView(ImageView(this@settingsRow).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(Palette.PRIMARY)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, LinearLayout.LayoutParams(dp(24), dp(24)))
    isFocusable = true
    setOnClickListener { action() }
}
fun Context.group(vararg rows: View) = vertical().apply {
    background = rounded(Palette.SURFACE)
    rows.forEachIndexed { index, row ->
        if (index > 0) addView(View(this@group).apply { setBackgroundColor(Palette.LINE) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { leftMargin = dp(12); rightMargin = dp(12) })
        addView(row)
    }
}
fun Context.scrollContent(content: View) = ScrollView(this).apply {
    isFillViewport = true
    clipToPadding = false
    addView(content)
}
fun View.lp(width: Int = ViewGroup.LayoutParams.MATCH_PARENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0, bottom: Int = 0): View {
    layoutParams = LinearLayout.LayoutParams(width, height).apply { topMargin = context.dp(top); bottomMargin = context.dp(bottom) }
    return this
}
fun LinearLayout.addSpace(height: Int) { addView(View(context), LinearLayout.LayoutParams(1, context.dp(height))) }
