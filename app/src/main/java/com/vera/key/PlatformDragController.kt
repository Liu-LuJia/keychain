package com.vera.key

import android.content.ClipData
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.DragEvent
import android.view.View
import android.widget.ListView
import android.widget.Toast

/** Preview only while dragging. Commit once on drop; cancellation leaves storage untouched. */
class PlatformDragController(
    private val context: Context,
    private val list: ListView,
    private val canDrag: () -> Boolean,
    private val onPreview: (List<VaultEntry>) -> Unit,
    private val onFinished: () -> Unit
) {
    var draggedId: String? = null
        private set
    private var entries: List<VaultEntry> = emptyList()
    private var preview: List<VaultEntry> = emptyList()
    private var lastY = Float.NaN
    private var lastX = 0f
    private val scroll = object : Runnable {
        override fun run() {
            if (draggedId == null) return
            if (!lastY.isNaN()) {
                val direction = when {
                    lastY < list.paddingTop + context.dp(48) -> -1
                    lastY > list.height - context.dp(48) -> 1
                    else -> 0
                }
                if (direction != 0 && list.canScrollVertically(direction)) {
                    list.scrollListBy(direction * context.dp(6))
                    moveAtPointer()
                }
            }
            list.postOnAnimation(this)
        }
    }

    init {
        // The row supplies its own rounded ripple. Suppress ListView's rectangular selector.
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.setOnItemLongClickListener { _, row, position, _ ->
            if (!canDrag()) {
                Toast.makeText(context, "清空搜索后可拖动排序", Toast.LENGTH_SHORT).show()
                true
            } else {
                entries.getOrNull(position)?.let { entry ->
                    draggedId = entry.id
                    preview = entries.toList()
                    lastY = Float.NaN
                    val started = row.startDragAndDrop(ClipData.newPlainText("platform-order", ""),
                        View.DragShadowBuilder(row), this, 0)
                    if (started) {
                        onPreview(preview)
                        list.postOnAnimation(scroll)
                    } else finish()
                }
                true
            }
        }
        list.setOnDragListener { _, event ->
            if (event.localState !== this) false else {
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> draggedId != null
                    DragEvent.ACTION_DRAG_LOCATION -> {
                        lastX = event.x; lastY = event.y; moveAtPointer(); true
                    }
                    DragEvent.ACTION_DRAG_EXITED -> { lastY = Float.NaN; true }
                    DragEvent.ACTION_DROP -> {
                        if (draggedId != null) {
                            runCatching {
                                check(VaultSession.isUnlocked())
                                val current = VaultRepository.data()
                                val latest = current.entries.associateBy { it.id }
                                check(preview.size == current.entries.size && preview.map { it.id }.toSet() == latest.keys)
                                val candidate = VaultData(preview.map { requireNotNull(latest[it.id]) }.toMutableList())
                                VaultStorage.save(context, candidate)
                                VaultRepository.set(candidate)
                            }.onFailure { Toast.makeText(context, "排序保存失败，请重试", Toast.LENGTH_SHORT).show() }
                            finish()
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> { if (draggedId != null) finish(); true }
                    else -> true
                }
            }
        }
    }

    fun setEntries(items: List<VaultEntry>) { entries = items.toList() }

    private fun moveAtPointer() {
        val id = draggedId ?: return
        val position = list.pointToPosition(lastX.toInt(), lastY.toInt())
        val target = preview.getOrNull(position) ?: return
        if (target.id == id) return
        preview = PlatformOrder.move(preview, id, target.id)
        onPreview(preview)
    }

    fun cancel() {
        if (draggedId != null) {
            finish()
            list.cancelDragAndDrop()
        }
    }

    private fun finish() {
        val first = list.firstVisiblePosition
        val top = list.getChildAt(0)?.top ?: list.paddingTop
        draggedId = null
        preview = emptyList()
        lastY = Float.NaN
        list.removeCallbacks(scroll)
        onFinished()
        list.setSelectionFromTop(first, top)
    }
}
