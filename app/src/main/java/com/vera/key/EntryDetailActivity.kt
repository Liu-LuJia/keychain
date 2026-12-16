package com.vera.key

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import android.widget.TextView

class EntryDetailActivity : SecureActivity() {
    private lateinit var entryId: String
    private var selectedAccountId: String? = null
    private var accountDrag: DragOrderController? = null
    private var bindingDrag: DragOrderController? = null
    private var sorting = false
    private val sortDrags = mutableListOf<DragOrderController>()

    private data class SortRow(val block: LinearLayout, val header: LinearLayout,
        val title: TextView, val handle: View, val children: LinearLayout?)

    override fun onPause() {
        accountDrag?.cancel()
        bindingDrag?.cancel()
        sortDrags.forEach { it.cancel() }
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!VaultSession.isUnlocked()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish(); return
        }
        entryId = intent.getStringExtra("entry_id").orEmpty()
        selectedAccountId = savedInstanceState?.getString("selected_account")
        sorting = savedInstanceState?.getBoolean("sorting", false) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selected_account", selectedAccountId)
        outState.putBoolean("sorting", sorting)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing && VaultSession.isUnlocked() && ::entryId.isInitialized) {
            runCatching { VaultRepository.reload(this) }
            if (sorting) renderSort() else render()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 10 && resultCode == RESULT_OK) {
            data?.getStringExtra("account_id")?.let { selectedAccountId = it }
        }
    }

    @Suppress("DEPRECATION")
    private fun editAccount(account: AccountItem? = null) {
        val edit = Intent(this, EntryEditActivity::class.java).putExtra("entry_id", entryId)
        if (account == null) edit.putExtra("new_account", true) else edit.putExtra("account_id", account.id)
        startActivityForResult(edit, 10)
    }

    private fun render() {
        sorting = false
        cancelSortDrags()
        accountDrag?.cancel()
        bindingDrag?.cancel()
        val entry = VaultRepository.entry(entryId) ?: run { finish(); return }
        if (entry.accounts.none { it.id == selectedAccountId }) selectedAccountId = entry.accounts.firstOrNull()?.id
        val root = vertical().apply { setBackgroundColor(Palette.BG) }
        val edit = iconButton(R.drawable.ic_edit, "编辑平台").apply {
            setOnClickListener {
                startActivity(Intent(this@EntryDetailActivity, EntryEditActivity::class.java).putExtra("entry_id", entryId))
            }
        }
        val actions = horizontal().apply {
            addView(edit)
            addView(iconButton(R.drawable.ic_sort, "排序").apply {
                setOnClickListener { renderSort() }
            })
            addView(iconButton(R.drawable.ic_delete, "删除平台", Palette.DANGER).apply {
                setOnClickListener { confirmDelete(entry) }
            })
        }
        root.addView(toolbar(entry.name, { finish() }, actions))
        val tabs = horizontal().apply { setPadding(dp(12), 0, dp(12), dp(4)) }
        val strip = horizontal()
        val scroller = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }
        val drag = DragOrderController(this, scroller, strip, true,
            readOrder = { VaultRepository.entry(entryId)?.accounts?.map { it.id }.orEmpty() },
            commitOrder = { ids -> saveOrder { AccountActions.reorder(it, ids) } })
        accountDrag = drag
        var selectedTab: View? = null
        entry.accounts.forEachIndexed { index, account ->
            val selected = account.id == selectedAccountId
            val name = account.label.ifBlank { "账号 ${index + 1}" }
            val color = if (selected) Palette.ON_PRIMARY else Palette.TEXT
            val button = textButton(name, color).apply {
                textSize = 14f
                background = android.graphics.drawable.InsetDrawable(
                    clickBackground(if (selected) Palette.PRIMARY else Palette.SURFACE), 0, dp(7), 0, dp(7))
                // Apply after the background: drawable padding can otherwise override it.
                setPadding(dp(16), dp(7), dp(16), dp(7))
                isSingleLine = true
                isSelected = selected
                contentDescription = if (selected) "$name，已选中" else name
                setOnClickListener { selectedAccountId = account.id; render() }
            }
            strip.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })
            if (selected) selectedTab = button
            drag.bind(button, account.id)
        }
        tabs.addView(scroller, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabs)
        scroller.post { selectedTab?.let { scroller.scrollTo(it.left, 0) } }

        val content = vertical(12).apply { setPadding(dp(12), dp(4), dp(12), dp(12)) }
        val account = entry.accounts.firstOrNull { it.id == selectedAccountId }
        val groups = vertical()
        content.addView(groups)
        val contentScroll = ScrollView(this).apply { addView(content) }
        if (account != null) {
            val cards = mutableMapOf<String, LinearLayout>()
            val groupDrag = DragOrderController(this, contentScroll, groups, false,
                readOrder = { VaultRepository.entry(entryId)?.accounts?.firstOrNull { it.id == account.id }
                    ?.groups?.map { it.id }.orEmpty() },
                commitOrder = { ids -> saveOrder { AccountActions.reorderGroups(it, account.id, ids) } },
                onFinished = {
                    VaultRepository.entry(entryId)?.accounts?.firstOrNull { it.id == account.id }?.groups
                        ?.forEachIndexed { index, group ->
                            (cards[group.id]?.getChildAt(0) as? android.widget.TextView)?.text =
                                group.name.ifBlank { "绑定信息 ${index + 1}" }
                        }
                })
            bindingDrag = groupDrag
            account.groups.forEachIndexed { index, group ->
                val card = groupCard(group, index)
                cards[group.id] = card
                groups.addView(card)
                groupDrag.bind(card, group.id, card.getChildAt(0))
            }
        }
        val accountActions = horizontal().apply {
            background = rounded(Palette.SURFACE)
            clipToOutline = true
            addView(iconButton(R.drawable.ic_delete, "删除账号", Palette.DANGER).apply {
                isEnabled = account != null
                alpha = if (isEnabled) 1f else 0.35f
                setOnClickListener { account?.let { confirmDeleteAccount(entry, it) } }
            })
            addView(iconButton(R.drawable.ic_edit, "编辑绑定信息").apply {
                isEnabled = account != null
                alpha = if (isEnabled) 1f else 0.35f
                setOnClickListener { account?.let { editAccount(it) } }
            })
            addView(iconButton(R.drawable.ic_add, "添加账号").apply { setOnClickListener { editAccount() } })
        }
        for (index in 0 until accountActions.childCount) {
            accountActions.getChildAt(index).layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            // Equal-width touch areas with a fixed, centered 18dp icon.
            (accountActions.getChildAt(index) as android.widget.ImageButton).scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        }
        content.addView(accountActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            bottomMargin = dp(12)
        })
        root.addView(contentScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (sorting) render() else super.onBackPressed()
    }

    private fun cancelSortDrags() {
        sortDrags.forEach { it.cancel() }
        sortDrags.clear()
    }

    private fun sortRow(name: String, expandable: Boolean): SortRow {
        val block = vertical()
        val header = horizontal().apply {
            minimumHeight = dp(48)
            background = clickBackground(Palette.SURFACE)
        }
        val children = if (expandable) vertical().apply { setPadding(dp(12), 0, 0, 0) } else null
        if (children != null) {
            val arrow = iconButton(R.drawable.ic_chevron, "折叠").apply { rotation = 90f }
            fun toggle() {
                val expanded = children.visibility != View.VISIBLE
                children.visibility = if (expanded) View.VISIBLE else View.GONE
                arrow.rotation = if (expanded) 90f else 0f
                arrow.contentDescription = if (expanded) "折叠" else "展开"
                arrow.tooltipText = arrow.contentDescription
            }
            arrow.setOnClickListener { toggle() }
            header.setOnClickListener { toggle() }
            header.addView(arrow)
        }
        val title = bodyText(name).apply { setPadding(dp(12), dp(6), dp(4), dp(6)) }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val handle = iconButton(R.drawable.ic_reorder_handle, "长按拖动排序", Palette.MUTED)
        header.addView(handle)
        block.addView(header)
        children?.let { block.addView(it) }
        return SortRow(block, header, title, handle, children)
    }

    private fun sortController(scroller: ScrollView, container: LinearLayout,
        names: () -> List<Pair<String, String>>, labels: Map<String, TextView>,
        update: (VaultEntry, List<String>) -> VaultEntry): DragOrderController {
        val controller = DragOrderController(this, scroller, container, false,
            readOrder = { names().map { it.first } },
            commitOrder = { ids -> saveOrder { current -> update(current, ids) } },
            onFinished = { names().forEach { (id, name) -> labels[id]?.text = name } },
            attachListener = false)
        sortDrags += controller
        return controller
    }

    private fun renderSort() {
        if (!VaultSession.isUnlocked()) { finish(); return }
        accountDrag?.cancel()
        bindingDrag?.cancel()
        cancelSortDrags()
        sorting = true
        val entry = VaultRepository.entry(entryId) ?: run { finish(); return }
        val root = vertical().apply { setBackgroundColor(Palette.BG) }
        root.addView(toolbar("排序", { render() }, textButton("完成").apply {
            setOnClickListener { render() }
        }))
        val content = vertical(8)
        val scroller = ScrollView(this).apply { addView(content) }
        val accounts = mutableMapOf<String, TextView>()
        val accountController = sortController(scroller, content, {
            VaultRepository.entry(entryId)?.accounts.orEmpty().mapIndexed { i, account ->
                account.id to account.label.ifBlank { "账号 ${i + 1}" }
            }
        }, accounts) { current, ids -> AccountActions.reorder(current, ids) }
        if (entry.accounts.isEmpty()) content.addView(bodyText("暂无账号", 14f, Palette.MUTED))
        for ((accountIndex, account) in entry.accounts.withIndex()) {
            val accountNode = sortRow(account.label.ifBlank { "账号 ${accountIndex + 1}" }, account.groups.isNotEmpty())
            content.addView(accountNode.block.lp(bottom = 4))
            accounts[account.id] = accountNode.title
            accountController.bind(accountNode.block, account.id, accountNode.handle, accountNode.header)
            val groups = accountNode.children ?: continue
            val groupLabels = mutableMapOf<String, TextView>()
            val groupController = sortController(scroller, groups, {
                VaultRepository.entry(entryId)?.accounts?.firstOrNull { it.id == account.id }?.groups.orEmpty()
                    .mapIndexed { i, group -> group.id to group.name.ifBlank { "绑定信息 ${i + 1}" } }
            }, groupLabels) { current, ids -> AccountActions.reorderGroups(current, account.id, ids) }
            for ((groupIndex, group) in account.groups.withIndex()) {
                val groupNode = sortRow(group.name.ifBlank { "绑定信息 ${groupIndex + 1}" }, group.items.isNotEmpty())
                groups.addView(groupNode.block.lp(top = 4))
                groupLabels[group.id] = groupNode.title
                groupController.bind(groupNode.block, group.id, groupNode.handle, groupNode.header)
                val items = groupNode.children ?: continue
                val itemLabels = mutableMapOf<String, TextView>()
                val itemController = sortController(scroller, items, {
                    VaultRepository.entry(entryId)?.accounts?.firstOrNull { it.id == account.id }
                        ?.groups?.firstOrNull { it.id == group.id }?.items.orEmpty()
                        .mapIndexed { i, item -> item.id to item.type.ifBlank { "条目 ${i + 1}" } }
                }, itemLabels) { current, ids -> AccountActions.reorderItems(current, account.id, group.id, ids) }
                for ((itemIndex, item) in group.items.withIndex()) {
                    val itemNode = sortRow(item.type.ifBlank { "条目 ${itemIndex + 1}" }, false)
                    items.addView(itemNode.block.lp(top = 4))
                    itemLabels[item.id] = itemNode.title
                    itemController.bind(itemNode.block, item.id, itemNode.handle, itemNode.header)
                }
            }
        }
        scroller.setOnDragListener { _, event ->
            val controller = event.localState as? DragOrderController
            if (controller != null && controller in sortDrags) controller.handleDrag(event) else false
        }
        root.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun saveOrder(update: (VaultEntry) -> VaultEntry) {
        check(VaultSession.isUnlocked())
        val current = VaultRepository.data()
        val updated = update(requireNotNull(VaultRepository.entry(entryId)))
        val candidate = VaultData(current.entries.map { if (it.id == entryId) updated else it }.toMutableList())
        VaultStorage.save(this, candidate)
        VaultRepository.set(candidate)
    }

    private fun groupCard(group: BindingGroup, index: Int): LinearLayout {
        val card = vertical(10).apply { background = clickBackground(Palette.SURFACE); clipToOutline = true }
        card.addView(titleText(group.name.ifBlank { "绑定信息 ${index + 1}" }, 16f))
        group.items.filterNot { it.isEmpty() }.forEachIndexed { itemIndex, item ->
            if (itemIndex > 0) card.addView(View(this).apply { setBackgroundColor(Palette.LINE) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(6); bottomMargin = dp(6)
                })
            if (item.type.isNotBlank()) card.addView(valueRow("类型", item.type))
            if (item.value.isNotBlank()) card.addView(valueRow("内容", item.value))
            if (item.password.isNotEmpty()) card.addView(valueRow("密码", item.password, true))
            item.notes.filterNot { it.isEmpty() }.forEach { note ->
                card.addView(valueRow(note.name.ifBlank { "备注" }, note.value))
            }
        }
        card.lp(bottom = 8)
        return card
    }

    private fun valueRow(label: String, value: String, canHide: Boolean = false): LinearLayout {
        val row = horizontal().apply { minimumHeight = dp(48) }
        row.addView(bodyText(label, 14f, Palette.MUTED).apply { setPadding(0, 0, dp(8), 0) })
        val display = bodyText(if (canHide) masked() else value, 16f)
        display.setTextIsSelectable(!canHide)
        row.addView(display, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (canHide) {
            var visible = false
            val toggle = iconButton(R.drawable.ic_eye, "显示密码")
            toggle.setOnClickListener {
                visible = !visible
                display.text = if (visible) value else masked()
                toggle.setImageResource(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye)
                toggle.contentDescription = if (visible) "隐藏密码" else "显示密码"
                toggle.tooltipText = toggle.contentDescription
            }
            row.addView(toggle)
        }
        row.addView(iconButton(R.drawable.ic_copy, "复制$label").apply {
            setOnClickListener { copySecret(label, value) }
        })
        return row
    }

    private fun masked(): String = "\u2022".repeat(8)

    private fun copySecret(label: String, value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, "已复制，30 秒后自动清除", Toast.LENGTH_SHORT).show()
        Handler(Looper.getMainLooper()).postDelayed({
            val current = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
            if (current == value) clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }, 30_000L)
    }

    private fun confirmDelete(entry: VaultEntry) {
        AppDialog.Builder(this).setTitle("删除“${entry.name}”？")
            .setMessage("其中的全部账号、绑定信息和密码将被删除。")
            .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                runCatching {
                    val candidate = VaultData(VaultRepository.data().entries.filterNot { it.id == entry.id }.toMutableList())
                    VaultStorage.save(this, candidate)
                    VaultRepository.set(candidate)
                }.onSuccess { setResult(RESULT_OK); finish() }
                    .onFailure { Toast.makeText(this, "删除失败，请重试", Toast.LENGTH_SHORT).show() }
            }.show()
    }

    private fun confirmDeleteAccount(entry: VaultEntry, account: AccountItem) {
        AppDialog.Builder(this).setTitle("删除这个账号？")
            .setMessage("该账号的全部绑定信息和密码将被删除，平台及其他账号保留。")
            .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                runCatching {
                    val current = VaultRepository.data()
                    val latest = requireNotNull(VaultRepository.entry(entry.id))
                    val updated = AccountActions.remove(latest, account.id)
                    val candidate = VaultData(current.entries.map { if (it.id == updated.id) updated else it }.toMutableList())
                    VaultStorage.save(this, candidate)
                    VaultRepository.set(candidate)
                }.onSuccess { selectedAccountId = null; render() }
                    .onFailure { Toast.makeText(this, "删除失败，请重试", Toast.LENGTH_SHORT).show() }
            }.show()
    }
}
