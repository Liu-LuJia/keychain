package com.vera.key

import android.content.ClipData
import android.content.Context
import android.graphics.Rect
import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** Preview by moving views, commit once on drop. Drag data never contains vault content. */
class DragOrderController(
    private val context: Context,
    private val scroller: ViewGroup,
    private val container: LinearLayout,
    private val horizontal: Boolean,
    private val readOrder: () -> List<String>,
    private val commitOrder: (List<String>) -> Unit,
    private val onFinished: () -> Unit = {},
    attachListener: Boolean = true
) {
    private val views = mutableMapOf<String, View>()
    private val hitViews = mutableMapOf<String, View>()
    private var original = emptyList<String>()
    private var preview = emptyList<String>()
    private var dragging: String? = null
    private var pointer = Float.NaN
    private val scrollTask = object : Runnable {
        override fun run() {
            if (dragging == null) return
            val length = if (horizontal) scroller.width else scroller.height
            val direction = when {
                pointer.isNaN() -> 0
                pointer < context.dp(36) -> -1
                pointer > length - context.dp(36) -> 1
                else -> 0
            }
            val canScroll = if (horizontal) scroller.canScrollHorizontally(direction) else scroller.canScrollVertically(direction)
            if (direction != 0 && canScroll) {
                if (horizontal) scroller.scrollBy(direction * context.dp(5), 0)
                else scroller.scrollBy(0, direction * context.dp(5))
                move()
            }
            scroller.postOnAnimation(this)
        }
    }

    init {
        if (attachListener) scroller.setOnDragListener { _, event -> handleDrag(event) }
    }

    // Multiple independent sibling lists can share one vertical scroller.
    // Only the controller that started the local drag accepts its events.
    fun handleDrag(event: DragEvent): Boolean {
        if (event.localState !== this) return false
        return when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> dragging != null
                    DragEvent.ACTION_DRAG_LOCATION -> { pointer = if (horizontal) event.x else event.y; move(); true }
                    DragEvent.ACTION_DRAG_EXITED -> { pointer = Float.NaN; true }
                    DragEvent.ACTION_DROP -> {
                        if (dragging != null) {
                            val saved = runCatching {
                                check(VaultSession.isUnlocked())
                                if (preview != original) commitOrder(preview)
                            }.isSuccess
                            if (!saved) Toast.makeText(context, "排序保存失败，请重试", Toast.LENGTH_SHORT).show()
                            finish(saved)
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> { if (dragging != null) finish(false); true }
                    else -> true
        }
    }

    fun bind(view: View, id: String, handle: View = view, hitView: View = view) {
        views[id] = view
        hitViews[id] = hitView
        val listener = View.OnLongClickListener {
            if (VaultSession.isUnlocked() && dragging == null) {
                original = readOrder().toList()
                if (original.size > 1 && original.all { views.containsKey(it) }) {
                    preview = original
                    dragging = id
                    val started = handle.startDragAndDrop(ClipData.newPlainText("local-order", ""),
                        View.DragShadowBuilder(handle), this, 0)
                    if (started) {
                        view.alpha = 0.45f
                        scroller.postOnAnimation(scrollTask)
                    } else finish(false)
                }
            }
            true
        }
        view.setOnLongClickListener(listener)
        if (handle !== view) handle.setOnLongClickListener(listener)
    }

    private fun move() {
        val id = dragging ?: return
        if (pointer.isNaN()) return
        val positions = preview.mapNotNull { item ->
            val view = hitViews[item] ?: return@mapNotNull null
            val rect = Rect(0, 0, view.width, view.height)
            scroller.offsetDescendantRectToMyCoords(view, rect)
            val start = if (horizontal) rect.left - scroller.scrollX else rect.top - scroller.scrollY
            val end = if (horizontal) rect.right - scroller.scrollX else rect.bottom - scroller.scrollY
            Triple(item, start, end)
        }
        val target = positions.firstOrNull { pointer >= it.second && pointer < it.third } ?: return
        if (target.first == id) return
        val from = preview.indexOf(id)
        val to = preview.indexOf(target.first)
        val midpoint = (target.second + target.third) / 2f
        if ((to > from && pointer < midpoint) || (to < from && pointer > midpoint)) return
        preview = OrderIds.move(preview, id, target.first)
        arrange(preview)
    }

    private fun arrange(ids: List<String>) {
        val x = scroller.scrollX
        val y = scroller.scrollY
        ids.forEachIndexed { index, id ->
            val view = views[id] ?: return@forEachIndexed
            if (container.indexOfChild(view) != index) {
                container.removeView(view)
                container.addView(view, index)
            }
        }
        scroller.scrollTo(x, y)
    }

    fun cancel() {
        if (dragging != null) { finish(false); scroller.cancelDragAndDrop() }
    }

    private fun finish(saved: Boolean) {
        dragging = null
        pointer = Float.NaN
        scroller.removeCallbacks(scrollTask)
        views.values.forEach { it.alpha = 1f }
        if (!saved) arrange(original)
        onFinished()
    }
}
