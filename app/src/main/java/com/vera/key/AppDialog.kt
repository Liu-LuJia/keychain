package com.vera.key

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView

/** App-owned dialogs use exactly the same controls as the pages. */
class AppDialog(context: Context) : Dialog(context) {
    companion object {
        private val shown = mutableSetOf<AppDialog>()
        fun dismissFor(context: Context) {
            shown.filter { it.context === context || it.ownerActivity === context }.toList().forEach { it.dismiss() }
        }
    }
    private val buttons = mutableMapOf<Int, Button>()
    init {
        if (context is android.app.Activity) setOwnerActivity(context)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    fun getButton(which: Int): Button = checkNotNull(buttons[which])
    override fun show() {
        super.show()
        shown.add(this)
        window?.setLayout(minOf(context.resources.displayMetrics.widthPixels - context.dp(32), context.dp(480)),
            ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    override fun dismiss() {
        shown.remove(this)
        super.dismiss()
    }
    class Builder(private val context: Context) {
        private var title = ""
        private var message = ""
        private var compact = false
        fun setCompact(value: Boolean = true) = apply { compact = value }
        private var view: View? = null
        private var items: Array<String>? = null
        private var itemClick: ((DialogInterface, Int) -> Unit)? = null
        private val actions = linkedMapOf<Int, Pair<String, ((DialogInterface, Int) -> Unit)?>>()
        fun setTitle(value: String) = apply { title = value }
        fun setMessage(value: String) = apply { message = value }
        fun setView(value: View) = apply { view = value }
        fun setItems(values: Array<String>, click: (DialogInterface, Int) -> Unit) = apply { items = values; itemClick = click }
        fun setNegativeButton(text: String, click: ((DialogInterface, Int) -> Unit)?) = apply {
            actions[DialogInterface.BUTTON_NEGATIVE] = text to click
        }
        fun setPositiveButton(text: String, click: ((DialogInterface, Int) -> Unit)?) = apply {
            actions[DialogInterface.BUTTON_POSITIVE] = text to click
        }
        fun setNeutralButton(text: String, click: ((DialogInterface, Int) -> Unit)?) = apply {
            actions[DialogInterface.BUTTON_NEUTRAL] = text to click
        }
        fun create(): AppDialog {
            val dialog = AppDialog(context)
            val box = context.vertical(if (compact) 12 else 16).apply { background = context.rounded(Palette.SURFACE) }
            if (title.isNotEmpty()) box.addView(context.titleText(title, if (compact) 18f else 20f).lp(bottom = if (compact) 6 else 12))
            if (message.isNotEmpty()) box.addView(context.bodyText(message, if (compact) 14f else 16f).lp(bottom = if (compact) 4 else 12))
            view?.let { box.addView(it.lp(bottom = 8)) }
            items?.forEachIndexed { index, text ->
                box.addView(context.settingsRow(text) { itemClick?.invoke(dialog, index); dialog.dismiss() })
            }
            if (actions.isNotEmpty()) {
                val row = context.horizontal()
                actions.forEach { (id, action) ->
                    val button = if (id == DialogInterface.BUTTON_POSITIVE) context.primaryButton(action.first)
                        else context.textButton(action.first)
                    dialog.buttons[id] = button
                    row.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (row.childCount > 0) leftMargin = context.dp(if (compact) 4 else 8)
                    })
                    button.setOnClickListener { action.second?.invoke(dialog, id); dialog.dismiss() }
                }
                box.addView(row.lp(top = if (compact) 4 else 8))
            }
            val scroll = object : ScrollView(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val cap = (resources.displayMetrics.heightPixels * 0.8f).toInt()
                    val available = View.MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 } ?: cap
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(minOf(cap, available), View.MeasureSpec.AT_MOST))
                }
            }.apply { addView(box); background = context.rounded(Palette.SURFACE); clipToOutline = true }
            dialog.setContentView(scroll)
            return dialog
        }
        fun show() = create().also { it.show() }
    }
}
