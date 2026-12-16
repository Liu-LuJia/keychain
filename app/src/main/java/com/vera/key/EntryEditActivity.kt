package com.vera.key

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.util.UUID

class EntryEditActivity : SecureActivity() {
    private data class NoteFields(val name: EditText, val value: EditText)
    private data class BindingFields(val id: String, val type: EditText, val value: EditText,
        val password: EditText, val notesContainer: LinearLayout,
        val notes: MutableList<NoteFields> = mutableListOf())
    private data class GroupFields(val id: String, val name: EditText, val container: LinearLayout,
        val items: MutableList<BindingFields> = mutableListOf())
    private data class AccountFields(val id: String, val label: EditText, val container: LinearLayout,
        val groups: MutableList<GroupFields> = mutableListOf())

    private var nameField: EditText? = null
    private lateinit var accountContainer: LinearLayout
    private val fields = mutableListOf<AccountFields>()
    private var entryId: String? = null
    private var accountId: String? = null
    private var addingAccount = false
    private lateinit var draft: EditorDraft
    private var ready = false
    private var dirty = false
    private var completed = false
    private var scroll: ScrollView? = null
    private val autosave = Handler(Looper.getMainLooper())
    private val saveDraftTask = Runnable { persistDraft() }
    private val singleAccount get() = accountId != null || addingAccount

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!VaultSession.isUnlocked()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
            return
        }
        entryId = intent.getStringExtra("entry_id")
        accountId = intent.getStringExtra("account_id")
        addingAccount = intent.getBooleanExtra("new_account", false)
        openDraft()
    }

    private fun openDraft() {
        val all = runCatching { EditorDraftStore.load(this) }.getOrElse {
            AppDialog.Builder(this).setTitle("草稿无法读取")
                .setMessage("可以取消并稍后重试，或清除未完成草稿。正式账号不会删除。")
                .setNegativeButton("取消") { _, _ -> finish() }
                .setPositiveButton("清除草稿") { _, _ ->
                    runCatching { EditorDraftStore.clear(this) }.onSuccess { openDraft() }
                        .onFailure { toast("清理失败，请重试"); finish() }
                }.show()
            return
        }
        val current = VaultRepository.data()
        val unfinished = all.filterNot { saved ->
            if (saved.alreadySaved(current)) {
                runCatching { EditorDraftStore.remove(this, saved.id) }
                true
            } else false
        }
        val restored = unfinished.filter {
            entryId == null || it.matches(entryId, accountId, addingAccount)
        }.maxByOrNull { it.updatedAt }
        if (restored != null && !restored.compatible(current)) {
            AppDialog.Builder(this).setTitle("原内容已变化")
                .setMessage("草稿对应的账号已修改或删除，可将草稿作为新平台恢复，原数据不会被覆盖。")
                .setNegativeButton("取消") { _, _ -> finish() }
                .setPositiveButton("恢复为新平台") { _, _ ->
                    val copied = restored.copy(id = UUID.randomUUID().toString(), entryId = null,
                        accountId = null, addingAccount = false, baseFingerprint = "", publishing = false)
                    // Save the replacement before removing the old draft, so failures keep the content.
                    runCatching {
                        EditorDraftStore.save(this, copied)
                        EditorDraftStore.remove(this, restored.id)
                    }.onSuccess { useDraft(copied) }.onFailure { toast("草稿恢复失败，请重试"); finish() }
                }.show()
        } else if (restored != null) useDraft(restored)
        else {
            val existing = entryId?.let { VaultRepository.entry(it) }
            draft = EditorDraft(entryId = entryId, accountId = accountId, addingAccount = addingAccount,
                name = existing?.name.orEmpty(), baseFingerprint = existing?.let { EditorDraft.fingerprint(it, accountId) }.orEmpty())
            render()
        }
    }

    private fun useDraft(restored: EditorDraft) {
        draft = restored
        entryId = restored.entryId
        accountId = restored.accountId
        addingAccount = restored.addingAccount
        render(restored)
        toast("已恢复未完成编辑")
    }

    private fun watch(field: EditText) {
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { scheduleDraft() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun scheduleDraft() {
        if (!ready || completed) return
        dirty = true
        autosave.removeCallbacks(saveDraftTask)
        autosave.postDelayed(saveDraftTask, 350L)
    }

    private fun persistDraft(): Boolean {
        autosave.removeCallbacks(saveDraftTask)
        if (!ready || completed || !dirty) return true
        if (!VaultSession.isUnlocked()) return false
        return runCatching {
            EditorDraftStore.save(this, snapshot())
            dirty = false
        }.onFailure { toast("草稿保存失败，请先手动保存") }.isSuccess
    }

    override fun onPause() {
        // Flush before onStop clears the vault key. Never put field text into savedInstanceState.
        persistDraft()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        persistDraft()
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        autosave.removeCallbacks(saveDraftTask)
        super.onDestroy()
    }

    private fun render(restored: EditorDraft? = null) {
        val existing = entryId?.let { VaultRepository.entry(it) }
        if (entryId != null && existing == null) { finish(); return }
        val target = existing?.accounts?.firstOrNull { it.id == accountId }
        if (accountId != null && target == null) { finish(); return }
        val root = vertical().apply { setBackgroundColor(Palette.BG) }
        val save = textButton("保存").apply { setOnClickListener { saveEntry() } }
        val title = when {
            addingAccount -> "添加账号"
            singleAccount -> "编辑账号"
            existing == null -> "添加平台"
            else -> "编辑平台"
        }
        root.addView(toolbar(title, { confirmLeave() }, save))
        val content = vertical(12)
        if (!singleAccount) {
            nameField = field("平台名称").apply { setText(restored?.name ?: existing?.name.orEmpty()); watch(this) }
            content.addView(nameField!!.lp(bottom = 8))
        }
        accountContainer = vertical()
        content.addView(accountContainer)
        when {
            restored != null -> restored.accounts.forEach(::addAccountFields)
            singleAccount -> addAccountFields(target)
            existing == null || existing.accounts.isEmpty() -> addAccountFields(null)
            else -> existing.accounts.forEach(::addAccountFields)
        }
        if (!singleAccount) content.addView(textButton("添加账号").apply {
            setOnClickListener { addAccountFields(null) }
        })
        content.addSpace(16)
        scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        ready = true
        if (restored != null) scroll?.post { scroll?.scrollTo(0, restored.scrollY) }
    }

    private fun addAccountFields(account: AccountItem?) {
        val card = vertical(12).apply { background = rounded(Palette.SURFACE) }
        val label = field("账号名称").apply { setText(account?.label.orEmpty()); watch(this) }
        val groups = vertical()
        val item = AccountFields(account?.id ?: UUID.randomUUID().toString(), label, groups)
        val header = horizontal()
        header.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!singleAccount) header.addView(iconButton(R.drawable.ic_delete, "移除账号", Palette.DANGER).apply {
            setOnClickListener {
                if (fields.size == 1) toast("至少保留一个账号")
                else confirmRemove("移除这个账号？", "保存后将删除其中的全部绑定信息。") {
                    fields.remove(item); accountContainer.removeView(card)
                }
            }
        })
        card.addView(header)
        card.addView(groups.lp(top = 8))
        card.addView(textButton("添加绑定信息").apply { setOnClickListener { addGroup(item, null) } })
        fields += item
        if (account == null) addGroup(item, null)
        else account.groups.forEach { addGroup(item, it) }
        accountContainer.addView(card.lp(bottom = 12))
        scheduleDraft()
    }

    private fun addGroup(account: AccountFields, group: BindingGroup?) {
        val card = vertical(8).apply { background = rounded(Palette.BG, strokeColor = Palette.LINE) }
        val name = field("绑定名称（可选）").apply { setText(group?.name.orEmpty()); watch(this) }
        val container = vertical()
        val item = GroupFields(group?.id ?: UUID.randomUUID().toString(), name, container)
        val header = horizontal()
        header.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton(R.drawable.ic_delete, "移除绑定信息", Palette.DANGER).apply {
            setOnClickListener {
                confirmRemove("移除这组绑定信息？", "保存后将删除这一组的全部内容和密码。") {
                    account.groups.remove(item); account.container.removeView(card)
                }
            }
        })
        card.addView(header)
        card.addView(container.lp(top = 8))
        card.addView(textButton("添加条目").apply { setOnClickListener { addBinding(item, null) } })
        account.groups += item
        if (group == null) addBinding(item, null)
        else group.items.forEach { addBinding(item, it) }
        account.container.addView(card.lp(bottom = 8))
        scheduleDraft()
    }

    private fun addBinding(group: GroupFields, binding: BindingItem?) {
        val box = vertical(8).apply { background = rounded(Palette.SURFACE, strokeColor = Palette.LINE) }
        val type = field("绑定类型").apply { setText(binding?.type.orEmpty()); watch(this) }
        val value = field("绑定内容").apply { setText(binding?.value.orEmpty()); watch(this) }
        val password = field("绑定密码", password = true).apply { setText(binding?.password.orEmpty()); watch(this) }
        val notesContainer = vertical()
        val item = BindingFields(binding?.id ?: UUID.randomUUID().toString(), type, value, password, notesContainer)
        val header = horizontal()
        header.addView(type, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton(R.drawable.ic_delete, "移除条目", Palette.DANGER).apply {
            setOnClickListener {
                confirmRemove("移除这个条目？", "保存后将删除这个条目的内容、密码和备注。") {
                    group.items.remove(item); group.container.removeView(box)
                }
            }
        })
        box.addView(header)
        box.addView(value.lp(top = 6))
        val passwordRow = horizontal()
        passwordRow.addView(password, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        var visible = false
        val toggle = iconButton(R.drawable.ic_eye, "显示密码")
        toggle.setOnClickListener {
            visible = !visible
            val cursor = password.selectionStart.coerceAtLeast(0)
            password.transformationMethod = if (visible) null else android.text.method.PasswordTransformationMethod.getInstance()
            password.setSelection(cursor.coerceAtMost(password.length()))
            toggle.setImageResource(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye)
            toggle.contentDescription = if (visible) "隐藏密码" else "显示密码"
            toggle.tooltipText = toggle.contentDescription
        }
        passwordRow.addView(toggle)
        box.addView(passwordRow.lp(top = 6))
        box.addView(notesContainer.lp(top = 6))
        (binding?.notes ?: listOf(BindingNote())).forEach { addNote(item, it) }
        box.addView(textButton("添加备注").apply {
            setOnClickListener { addNote(item, BindingNote()) }
        })
        group.items += item
        group.container.addView(box.lp(bottom = 8))
        scheduleDraft()
    }

    private fun addNote(item: BindingFields, note: BindingNote) {
        val box = vertical()
        val name = field("备注名称").apply { setText(note.name); watch(this) }
        val value = field("备注内容", multiline = true).apply { setText(note.value); watch(this) }
        val fields = NoteFields(name, value)
        val header = horizontal()
        header.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton(R.drawable.ic_delete, "移除备注", Palette.DANGER).apply {
            setOnClickListener {
                confirmRemove("移除这条备注？", "保存后将删除这条备注的名称和内容。") {
                    item.notes.remove(fields); item.notesContainer.removeView(box)
                }
            }
        })
        box.addView(header)
        box.addView(value.lp(top = 4))
        item.notes += fields
        item.notesContainer.addView(box.lp(bottom = 6))
        scheduleDraft()
    }

    private fun confirmRemove(title: String, message: String, remove: () -> Unit) {
        AppDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("取消", null).setPositiveButton("移除") { _, _ -> remove(); scheduleDraft() }.show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() { confirmLeave() }

    private fun confirmLeave() {
        if (!ready || !::draft.isInitialized) { finish(); return }
        val dialog = AppDialog.Builder(this).setTitle("退出编辑").setCompact()
            .setMessage("返回保留草稿，放弃删除草稿。")
            .setPositiveButton("返回") { _, _ -> if (persistDraft()) finish() }
            .setNeutralButton("放弃") { _, _ ->
                runCatching { EditorDraftStore.remove(this, draft.id) }
                    .onSuccess { completed = true; autosave.removeCallbacks(saveDraftTask); finish() }
                    .onFailure { toast("草稿清理失败，请重试") }
            }.setNegativeButton("取消", null).create()
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setTextColor(Palette.DANGER)
        dialog.show()
    }

    private fun snapshot(): EditorDraft = draft.copy(
        name = nameField?.text?.toString() ?: VaultRepository.entry(entryId.orEmpty())?.name ?: draft.name,
        accounts = fields.map { account ->
            AccountItem(account.id, account.label.text.toString(), account.groups.map { group ->
                BindingGroup(group.id, group.name.text.toString(), group.items.map { item ->
                    BindingItem(item.id, item.type.text.toString(), item.value.text.toString(),
                        item.password.text.toString(), item.notes.map { note ->
                            BindingNote(note.name.text.toString(), note.value.text.toString())
                        }.toMutableList())
                }.toMutableList())
            }.toMutableList())
        }.toMutableList(), scrollY = scroll?.scrollY ?: 0, updatedAt = System.currentTimeMillis(), publishing = false)

    private fun saveEntry() {
        if (!VaultSession.isUnlocked()) { finish(); return }
        val name = nameField?.text?.toString()?.trim()
        if (!singleAccount && name.isNullOrEmpty()) {
            nameField?.error = "请填写平台名称"; nameField?.requestFocus(); return
        }
        runCatching {
            val current = VaultRepository.data()
            val existing = entryId?.let { VaultRepository.entry(it) }
            check(entryId == null || existing != null)
            val form = snapshot().copy(publishing = true)
            check(form.compatible(current)) { "原内容已变化" }
            val accounts = form.normalizedAccounts()
            val updated = when {
                singleAccount -> requireNotNull(existing).withAccount(accounts.single(), addingAccount)
                existing != null -> existing.copy(name = name!!, accounts = accounts, updatedAt = System.currentTimeMillis())
                else -> VaultEntry(id = draft.id, name = name!!, accounts = accounts)
            }
            val candidate = VaultData(current.entries.toMutableList())
            val index = candidate.entries.indexOfFirst { it.id == updated.id }
            if (index < 0) candidate.entries.add(updated) else candidate.entries[index] = updated
            EditorDraftStore.save(this, form)
            VaultStorage.save(this, candidate)
            VaultRepository.set(candidate)
            completed = true
            autosave.removeCallbacks(saveDraftTask)
            runCatching { EditorDraftStore.remove(this, draft.id) }
                .onFailure { toast("账号已保存，草稿清理暂未完成") }
            setResult(RESULT_OK, Intent().putExtra("account_id", accounts.firstOrNull()?.id))
            finish()
        }.onFailure { toast("保存失败，请重试") }
    }

    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
}
