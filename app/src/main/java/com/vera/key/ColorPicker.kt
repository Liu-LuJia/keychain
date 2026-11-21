package com.vera.key

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.util.Locale

object ColorValue {
    fun hex(color: Int): String = String.format(Locale.US, "%06X", color and 0xFFFFFF)
    fun parse(text: String): Int? {
        val hex = text.trim().removePrefix("#")
        return if (hex.matches(Regex("[0-9a-fA-F]{6}"))) (0xFF000000L or hex.toLong(16)).toInt() else null
    }
}

private val themePresets = intArrayOf(0xFFD0D0D0.toInt(), Color.WHITE, 0xFFEB8A91.toInt(),
    0xFF7ACB82.toInt(), 0xFF65B6E0.toInt(), 0xFFAC9BD4.toInt())
private val extraPresets = intArrayOf(0xFF642B86.toInt(), 0xFF527D76.toInt(), 0xFF888888.toInt(),
    0xFF839A80.toInt(), 0xFF505050.toInt(), 0xFF206610.toInt(), 0xFF27851C.toInt(),
    0xFF785415.toInt(), 0xFF9486AD.toInt(), 0xFFB19C7C.toInt(), 0xFF708F9E.toInt(), 0xFFA77E96.toInt())
private val rainbow = intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)

private class ColorSwatch(context: Context, private val color: Int?, selected: Boolean = false, private val square: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init {
        isClickable = true; isFocusable = true; isSelected = selected
        minimumWidth = context.dp(48); minimumHeight = context.dp(48)
        background = context.clickBackground()
        contentDescription = if (color == null) "自定义主题色" else "主题色 #${ColorValue.hex(color)}"
        if (selected) contentDescription = "$contentDescription，已选中"
        tooltipText = contentDescription
    }
    override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val radius = context.dp(15).toFloat()
        paint.style = Paint.Style.FILL
        paint.color = color ?: Color.WHITE
        paint.shader = if (color == null) SweepGradient(cx, cy, rainbow, null) else null
        fun drawSwatch() {
            if (square) {
                val corner = context.dp(Palette.radius.coerceAtMost(12)).toFloat()
                canvas.drawRoundRect(cx - radius, cy - radius, cx + radius, cy + radius, corner, corner, paint)
            } else canvas.drawCircle(cx, cy, radius, paint)
        }
        drawSwatch()
        paint.shader = null; paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1).toFloat(); paint.color = Palette.LINE
        drawSwatch()
        if (isSelected) {
            paint.color = Palette.PRIMARY; paint.strokeWidth = context.dp(2).toFloat()
            canvas.drawCircle(cx, cy, radius + context.dp(4), paint)
        }
    }
}

fun Context.themeColorGroup(onChoose: (Int) -> Unit, onCustom: () -> Unit): LinearLayout = vertical(12).apply {
    background = rounded(Palette.SURFACE)
    addView(bodyText("主题色"))
    val current = Appearance.accent(this@themeColorGroup)
    val strip = object : LinearLayout(this@themeColorGroup) {
        private var shownCount = -1
        init { orientation = HORIZONTAL }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val available = View.MeasureSpec.getSize(widthMeasureSpec)
            val count = (available / dp(48) - 1).coerceIn(1, themePresets.size)
            if (count != shownCount) {
                shownCount = count
                removeAllViews()
                // Keep the custom picker reachable; omit the redundant white preset first.
                val colors = if (count == themePresets.size) themePresets.toList()
                    else themePresets.filter { it != Color.WHITE }.take(count)
                colors.forEach { color ->
                    addView(ColorSwatch(context, color, current == color).apply {
                        setOnClickListener { onChoose(color) }
                    }, LayoutParams(0, dp(48), 1f))
                }
                addView(ColorSwatch(context, null, current !in colors).apply {
                    setOnClickListener { onCustom() }
                }, LayoutParams(0, dp(48), 1f))
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
    addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
}

private class ColorPlane(context: Context, private val hsv: FloatArray, private val changed: () -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = "饱和度和亮度色板，也可在下方输入 HEX 颜色值"; isClickable = true }
    private fun area() = RectF(context.dp(4).toFloat(), context.dp(4).toFloat(), width - context.dp(4).toFloat(), height - context.dp(4).toFloat())
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(context.dp(260), widthMeasureSpec)
        setMeasuredDimension(w, minOf(w, context.dp(280)))
    }
    override fun onDraw(canvas: Canvas) {
        val area = area()
        val radius = context.dp(Palette.radius).toFloat()
        val path = Path().apply { addRoundRect(area, radius, radius, Path.Direction.CW) }
        val saved = canvas.save()
        canvas.clipPath(path)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(area.left, area.top, area.right, area.top, Color.WHITE,
            Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)), Shader.TileMode.CLAMP)
        canvas.drawRect(area, paint)
        paint.shader = LinearGradient(area.left, area.top, area.left, area.bottom, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        canvas.drawRect(area, paint)
        paint.shader = null
        canvas.restoreToCount(saved)
        val x = area.left + hsv[1] * area.width(); val y = area.top + (1f - hsv[2]) * area.height()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dp(3).toFloat(); paint.color = Color.BLACK
        canvas.drawCircle(x, y, context.dp(7).toFloat(), paint)
        paint.strokeWidth = context.dp(2).toFloat(); paint.color = Color.WHITE
        canvas.drawCircle(x, y, context.dp(7).toFloat(), paint)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val area = area()
                hsv[1] = ((event.x - area.left) / area.width()).coerceIn(0f, 1f)
                hsv[2] = (1f - (event.y - area.top) / area.height()).coerceIn(0f, 1f)
                changed(); invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) { parent?.requestDisallowInterceptTouchEvent(false); performClick() }
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

private class HueBar(context: Context, private val hsv: FloatArray, private val changed: () -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true; isFocusable = true; contentDescription = "色相" }
    override fun onDraw(canvas: Canvas) {
        val left = context.dp(8).toFloat(); val right = width - left; val center = height / 2f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(left, 0f, right, 0f, rainbow, null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(left, center - context.dp(6), right, center + context.dp(6), context.dp(6).toFloat(), context.dp(6).toFloat(), paint)
        paint.shader = null
        val x = left + (right - left) * hsv[0] / 360f
        paint.color = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        canvas.drawRoundRect(x - context.dp(3), center - context.dp(15), x + context.dp(3), center + context.dp(15), context.dp(3).toFloat(), context.dp(3).toFloat(), paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dp(1).toFloat(); paint.color = Palette.TEXT
        canvas.drawRoundRect(x - context.dp(3), center - context.dp(15), x + context.dp(3), center + context.dp(15), context.dp(3).toFloat(), context.dp(3).toFloat(), paint)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                hsv[0] = ((event.x - context.dp(8)) / (width - context.dp(16)) * 360f).coerceIn(0f, 360f)
                changed(); invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) { parent?.requestDisallowInterceptTouchEvent(false); performClick() }
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, 0f, 360f, hsv[0])
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }
    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val change = when (action) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 10f; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -10f; else -> return super.performAccessibilityAction(action, arguments) }
        hsv[0] = (hsv[0] + change).coerceIn(0f, 360f); changed(); invalidate(); return true
    }
}

fun Context.showThemeColorPicker(onChoose: (Int) -> Unit) {
    val hsv = FloatArray(3)
    Color.colorToHSV(Appearance.accent(this), hsv)
    val box = vertical()
    val hex = field("HEX").apply {
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        contentDescription = "HEX 颜色值"
    }
    val preview = View(this)
    lateinit var plane: ColorPlane
    lateinit var hue: HueBar
    var syncing = false
    fun refresh(writeHex: Boolean) {
        val color = Color.HSVToColor(hsv)
        preview.background = rounded(color, strokeColor = Palette.LINE)
        preview.contentDescription = "预览 #${ColorValue.hex(color)}"
        if (writeHex) {
            syncing = true; hex.setText(ColorValue.hex(color)); hex.error = null; syncing = false
        }
        plane.invalidate(); hue.invalidate()
    }
    plane = ColorPlane(this, hsv) { refresh(true) }
    hue = HueBar(this, hsv) { refresh(true) }
    box.addView(plane)
    box.addView(hue, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
    val input = horizontal()
    input.addView(preview, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
    input.addView(hex, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    box.addView(input.lp(bottom = 8))
    for (row in 0..1) {
        val colors = horizontal()
        extraPresets.slice(row * 6 until row * 6 + 6).forEach { color ->
            colors.addView(ColorSwatch(this, color, square = true).apply {
                setOnClickListener { Color.colorToHSV(color, hsv); refresh(true) }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(colors) })
    }
    hex.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (!syncing) ColorValue.parse(s.toString())?.let { Color.colorToHSV(it, hsv); refresh(false); hex.error = null }
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })
    refresh(true)
    val dialog = AppDialog.Builder(this).setTitle("选择颜色").setView(box)
        .setNegativeButton("取消", null).setPositiveButton("确定", null).create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val color = ColorValue.parse(hex.text.toString())
            if (color == null) { hex.error = "请输入六位颜色值"; hex.requestFocus() }
            else { dialog.dismiss(); onChoose(color) }
        }
    }
    dialog.show()
}
