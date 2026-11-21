package com.vera.key

import android.content.Context
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.roundToInt

fun Context.showAppearanceSlider(fontSize: Boolean, onSaved: () -> Unit) {
    val minimum = if (fontSize) 85 else 0
    val maximum = if (fontSize) 150 else 24
    var value = if (fontSize) (Appearance.scale(this) * 100).roundToInt() else Appearance.radius(this)
    val title = if (fontSize) "字号" else "圆角"
    val box = vertical()
    val row = horizontal(12)
    val preview = bodyText("预览")
    val number = bodyText(color = Palette.MUTED)
    row.minimumHeight = dp(56)
    row.addView(preview, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    row.addView(number)
    box.addView(row)
    fun updatePreview() {
        number.text = if (fontSize) "$value%" else value.toString()
        if (fontSize) preview.textSize = 16f * (value / 100f) / Appearance.scale(this)
        row.background = GradientDrawable().apply {
            setColor(Palette.BG)
            cornerRadius = dp(if (fontSize) Palette.radius else value).toFloat()
            setStroke(dp(1), Palette.LINE)
        }
    }
    val track = LayerDrawable(arrayOf(
        GradientDrawable().apply { setColor(Palette.LINE); cornerRadius = dp(2).toFloat() },
        ClipDrawable(GradientDrawable().apply { setColor(Palette.PRIMARY); cornerRadius = dp(2).toFloat() }, Gravity.LEFT, ClipDrawable.HORIZONTAL)
    )).apply {
        setId(0, android.R.id.background); setId(1, android.R.id.progress)
        for (index in 0..1) {
            setLayerHeight(index, dp(4))
            setLayerGravity(index, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
        }
    }
    val slider = SeekBar(this).apply {
        max = maximum - minimum
        progress = value - minimum
        keyProgressIncrement = 1
        contentDescription = title
        progressDrawable = track
        progressTintList = null
        progressBackgroundTintList = null
        thumbTintList = null
        thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Palette.PRIMARY)
            setStroke(dp(2), Palette.SURFACE)
            setSize(dp(22), dp(22))
        }
        splitTrack = false
        setPadding(dp(12), 0, dp(12), 0)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                value = progress + minimum
                updatePreview()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
    }
    box.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
    updatePreview()
    AppDialog.Builder(this).setTitle(title).setView(box).setNegativeButton("取消", null)
        .setPositiveButton("确定") { _, _ ->
            if (fontSize) Appearance.save(this, scale = value / 100f) else Appearance.save(this, radius = value)
            onSaved()
        }.show()
}
