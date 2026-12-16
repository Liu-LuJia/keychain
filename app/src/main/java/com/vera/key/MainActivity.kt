package com.vera.key

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.io.ByteArrayOutputStream
import java.util.Date
import java.util.Locale

class MainActivity : SecureActivity() {
    private companion object {
        const val REQ_CREATE_BACKUP = 201
        const val REQ_OPEN_BACKUP = 202
        const val REQ_EDIT = 203
        const val REQ_DETAIL = 204
        const val REQ_AUTO_BACKUP_FOLDER = 205
        const val MAX_BACKUP_BYTES = 10 * 1024 * 1024
    }

    private var listView: ListView? = null
    private var emptyView: TextView? = null
    private var platformCountView: TextView? = null
    private var query = ""
    private var filtered: List<VaultEntry> = emptyList()
    private var pendingExport: String? = null
    private var pendingAutoBackupFrequency = AutoBackupManager.FREQUENCY_DAILY
    private var page = "home"
    private data class PendingResult(val request: Int, val result: Int, val data: Intent?)
    private var pendingResult: PendingResult? = null
    private var platformDrag: PlatformDragController? = null
    private val biometric by lazy { BiometricPromptController(this) }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingAutoBackupFrequency = savedInstanceState?.getString("backup_frequency") ?: AutoBackupManager.FREQUENCY_DAILY
        if (savedInstanceState?.containsKey("pending_request") == true) {
            pendingResult = PendingResult(savedInstanceState.getInt("pending_request"),
                savedInstanceState.getInt("pending_result"), savedInstanceState.getParcelable("pending_intent"))
        }
        showInitialScreen()
        if (VaultSession.isUnlocked()) showPage(savedInstanceState?.getString("page") ?: "home")
    }

    override fun onResume() {
        super.onResume()
        if (VaultStorage.isInitialized(this) && !VaultSession.isUnlocked()) {
            lockNow()
            if (BiometricUnlock.isEnabled(this)) unlockBiometrically()
            return
        }
        if (VaultSession.isUnlocked() && listView != null) {
            runCatching { VaultRepository.reload(this) }
            refreshList()
        }
    }

    private fun showInitialScreen() {
        when {
            !VaultStorage.isInitialized(this) -> showSetup()
            VaultSession.isUnlocked() -> {
                runCatching { VaultRepository.reload(this) }
                    .onSuccess { showHome() }
                    .onFailure { lockNow() }
            }
            else -> showUnlock()
        }
    }

    private fun screenContainer(): LinearLayout = vertical(24).apply {
        setBackgroundColor(Palette.BG)
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private fun showSetup() {
        val root = screenContainer()
        root.gravity = Gravity.CENTER
        val card = vertical(16).apply { background = rounded(Palette.SURFACE) }
        card.addView(titleText("创建钥匙串", 22f))
        card.addView(bodyText("主密码用于解密全部数据。忘记后无法找回，请务必记住。", 14f, Palette.MUTED).lp(top = 8))
        val password = field("主密码", password = true)
        val confirm = field("确认主密码", password = true)
        card.addView(password.lp(top = 22))
        card.addView(confirm.lp(top = 12))
        val create = primaryButton("创建钥匙串")
        card.addView(create.lp(top = 20))
        create.setOnClickListener {
            val first = password.text.toString()
            val second = confirm.text.toString()
            when {
                first.length < 8 -> toast("主密码至少需要 8 位")
                first != second -> toast("两次输入不一致")
                else -> runCatching { VaultStorage.initialize(this, first.toCharArray()) }
                    .onSuccess {
                        VaultRepository.set(it)
                        showHome()
                        resumePendingResult()
                    }
                    .onFailure { toast("创建失败：${it.message ?: "未知错误"}") }
            }
        }
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(2); rightMargin = dp(2)
        })
        setContentView(scrollContent(root))
    }

    private fun showUnlock(message: String? = null) {
        listView = null
        page = "home"
        val root = screenContainer()
        root.gravity = Gravity.CENTER
        val card = vertical(16).apply { background = rounded(Palette.SURFACE) }
        card.addView(titleText("钥匙串", 24f))
        if (message != null) card.addView(bodyText(message, 14f, Palette.MUTED).lp(top = 8))
        val password = field("主密码", password = true)
        card.addView(password.lp(top = 22))
        val unlock = primaryButton("解锁")
        card.addView(unlock.lp(top = 16))
        val action = {
            val input = password.text.toString()
            if (input.isBlank()) toast("请输入主密码") else {
                biometric.cancel()
                runCatching { VaultStorage.unlock(this, input.toCharArray()) }
                    .onSuccess {
                        VaultRepository.set(it)
                        showHome()
                        resumePendingResult()
                    }
                    .onFailure {
                        if (it is WrongPasswordException) {
                            password.text.clear()
                            password.error = "主密码不正确"
                        } else toast("无法解锁：${it.message ?: "数据异常"}")
                    }
            }
        }
        unlock.setOnClickListener { action() }
        password.setOnEditorActionListener { _, _, _ -> action(); true }
        if (BiometricUnlock.isEnabled(this)) {
            card.addView(textButton("指纹 / 人脸解锁").apply {
                setOnClickListener { unlockBiometrically() }
            }.lp(top = 8))
        }
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scrollContent(root))
    }

    private fun showHome() {
        page = "home"
        val frame = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        val root = vertical(12)

        val header = horizontal()
        val platformCount = bodyText("共 0 个平台", 17f).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        platformCountView = platformCount
        val backup = iconButton(R.drawable.ic_settings, "设置")
        val lock = iconButton(R.drawable.ic_lock, "锁定")
        header.addView(platformCount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(backup)
        header.addView(lock)
        backup.setOnClickListener { showPage("settings") }
        lock.setOnClickListener { lockNow() }
        root.addView(header)

        val search = field("搜索")
        val searchIcon = getDrawable(R.drawable.ic_search)!!.mutate().apply {
            setTint(Palette.MUTED)
            setBounds(0, 0, dp(20), dp(20))
        }
        search.setCompoundDrawables(searchIcon, null, null, null)
        search.compoundDrawablePadding = dp(8)
        search.setText(query)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                refreshList()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        root.addView(search.lp(top = 8))

        val list = ListView(this).apply {
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = dp(8)
            setPadding(0, dp(8), 0, dp(90))
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
            setOnItemClickListener { _, _, position, _ ->
                startActivityForResult(Intent(this@MainActivity, EntryDetailActivity::class.java).putExtra("entry_id", filtered[position].id), REQ_DETAIL)
            }
        }
        listView = list
        platformDrag = PlatformDragController(this, list,
            canDrag = { query.isBlank() && VaultSession.isUnlocked() },
            onPreview = { items ->
                filtered = items
                (list.adapter as? EntryAdapter)?.apply {
                    setNotifyOnChange(false)
                    clear(); addAll(items); notifyDataSetChanged()
                }
            },
            onFinished = { refreshList() })
        val empty = bodyText("暂无平台", 15f, Palette.MUTED).apply { gravity = Gravity.CENTER }
        emptyView = empty
        val contentFrame = FrameLayout(this)
        contentFrame.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        contentFrame.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(contentFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val add = iconButton(R.drawable.ic_add, "添加平台", Palette.ON_PRIMARY).apply {
            background = clickBackground(Palette.PRIMARY)
            elevation = dp(3).toFloat()
            setOnClickListener { startActivityForResult(Intent(this@MainActivity, EntryEditActivity::class.java), REQ_EDIT) }
        }
        frame.addView(add, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(16); bottomMargin = dp(16)
        })
        setContentView(frame)
        refreshList()
    }

    private fun refreshList() {
        val list = listView ?: return
        val source = runCatching { VaultRepository.data().entries }.getOrDefault(mutableListOf())
        platformCountView?.text = "共 ${source.size} 个平台"
        val needle = query.trim().lowercase(Locale.getDefault())
        filtered = source.filter { entry ->
            needle.isBlank() || entry.name.lowercase(Locale.getDefault()).contains(needle) ||
                entry.accounts.any { it.matches(needle) }
        }
        list.adapter = EntryAdapter(filtered)
        platformDrag?.setEntries(filtered)
        emptyView?.text = if (query.isBlank()) "暂无平台" else "无匹配结果"
        emptyView?.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
    }

    private inner class EntryAdapter(items: List<VaultEntry>) : ArrayAdapter<VaultEntry>(this@MainActivity, 0, items.toMutableList()) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? TextView) ?: bodyText(size = 17f).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                minimumHeight = dp(52)
                background = clickBackground(Palette.SURFACE)
                clipToOutline = true
            }
            val entry = requireNotNull(getItem(position))
            row.text = entry.name
            row.alpha = if (platformDrag?.draggedId == entry.id) 0.55f else 1f
            row.layoutParams = android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return row
        }
    }

    private fun showAutoBackupSettings() = showPage("auto")

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString("backup_frequency", pendingAutoBackupFrequency)
        pendingResult?.let {
            // URI/result metadata only, never account text or a password.
            outState.putInt("pending_request", it.request)
            outState.putInt("pending_result", it.result)
            outState.putParcelable("pending_intent", it.data)
        }
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (page) {
            "home" -> super.onBackPressed()
            "settings" -> showHome()
            "auto" -> showPage("backup")
            else -> showPage("settings")
        }
    }

    private fun showPage(destination: String) {
        if (!VaultSession.isUnlocked()) { showUnlock(); return }
        if (destination == "home") { showHome(); return }
        page = destination
        listView = null
        emptyView = null
        platformCountView = null
        val title = when (page) {
            "settings" -> "设置"
            "appearance" -> "外观"
            "backup" -> "备份"
            "auto" -> "自动备份"
            "security" -> "安全"
            else -> "帮助"
        }
        val root = vertical().apply { setBackgroundColor(Palette.BG) }
        root.addView(toolbar(title, { onBackPressed() }))
        val content = vertical(12)
        when (page) {
            "settings" -> content.addView(group(
                settingsRow("外观") { showPage("appearance") },
                settingsRow("备份") { showPage("backup") },
                settingsRow("安全") { showPage("security") },
                settingsRow("帮助") { showPage("help") }
            ))
            "appearance" -> {
                val mode = Appearance.mode(this)
                val modeLabel = when (mode) { "dark" -> "深色"; "light" -> "浅色"; else -> "跟随系统" }
                content.addView(group(
                    settingsRow("明暗模式", modeLabel) {
                        choice("明暗模式", listOf("跟随系统", "浅色", "深色"),
                            listOf("system", "light", "dark").indexOf(mode)) {
                            Appearance.save(this, mode = listOf("system", "light", "dark")[it]); recreate()
                        }
                    },
                    settingsRow("字号", "${kotlin.math.round(Appearance.scale(this) * 100).toInt()}%") {
                        showAppearanceSlider(fontSize = true) { recreate() }
                    },
                    settingsRow("圆角", "${Appearance.radius(this)}") {
                        showAppearanceSlider(fontSize = false) { recreate() }
                    }
                ))
                content.addView(themeColorGroup(
                    onChoose = { Appearance.save(this, accent = it); recreate() },
                    onCustom = { chooseColor() }
                ).lp(top = 10))
            }
            "backup" -> content.addView(group(
                settingsRow("导出备份") { exportBackup() },
                settingsRow("导入备份") { confirmImport() },
                settingsRow("自动备份", AutoBackupManager.frequencyLabel(AutoBackupManager.frequency(this))) { showAutoBackupSettings() }
            ))
            "auto" -> {
                val folder = AutoBackupManager.folderUri(this)
                val frequency = AutoBackupManager.frequency(this)
                content.addView(group(
                    settingsRow("备份频率", AutoBackupManager.frequencyLabel(frequency)) {
                        val frequencies = listOf(AutoBackupManager.FREQUENCY_OFF, AutoBackupManager.FREQUENCY_DAILY, AutoBackupManager.FREQUENCY_WEEKLY)
                        choice("备份频率", listOf("关闭", "每天", "每周"), frequencies.indexOf(frequency)) {
                            val selected = frequencies[it]
                            if (selected != AutoBackupManager.FREQUENCY_OFF && folder == null) chooseAutoBackupFolder(selected)
                            else runCatching { AutoBackupManager.setFrequency(this, selected) }
                                .onSuccess { showPage("auto") }
                                .onFailure { toast("设置失败：${it.message}") }
                        }
                    },
                    settingsRow("备份文件夹", if (folder == null) "未选择" else "已授权") {
                        chooseAutoBackupFolder(if (frequency == AutoBackupManager.FREQUENCY_OFF) AutoBackupManager.FREQUENCY_DAILY else frequency)
                    },
                    settingsRow("立即测试") {
                        if (folder == null) chooseAutoBackupFolder(AutoBackupManager.FREQUENCY_DAILY)
                        else runAutoBackupNow("测试备份完成")
                    }
                ))
                val success = AutoBackupManager.lastSuccess(this)
                val status = if (AutoBackupManager.lastError(this).isNotBlank()) "失败"
                    else if (success == 0L) "暂无" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(success))
                content.addView(group(settingsRow("最近备份", status) {
                    val error = AutoBackupManager.lastError(this)
                    val detail = if (error.isNotBlank()) "备份失败：$error" else if (success == 0L) "尚未完成自动备份。"
                        else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(success))
                    AppDialog.Builder(this).setTitle("最近备份").setMessage(detail)
                        .setPositiveButton("知道了", null).show()
                }).lp(top = 12))
            }
            "security" -> content.addView(group(
                settingsRow("生物识别解锁", if (BiometricUnlock.isEnabled(this)) "已开启" else "未开启") {
                    configureBiometrics()
                },
                settingsRow("修改主密码") { showChangePassword() },
                settingsRow("立即锁定", icon = R.drawable.ic_lock) { lockNow() }
            ))
            else -> {
                content.addView(group(
                    settingsRow("数据与恢复") {
                        AppDialog.Builder(this).setTitle("数据与恢复")
                            .setMessage("数据仅保存在本机。导入 .cxb 会覆盖全部现有账号；导入前请先导出备份。恢复需要该备份的主密码。未保存草稿仅在本机保留，不包含在备份中。忘记主密码无法找回。")
                            .setPositiveButton("知道了", null).show()
                    },
                    settingsRow("自动备份规则") {
                        AppDialog.Builder(this).setTitle("自动备份")
                            .setMessage("授权文件夹后可选择每天或每周备份，仅保留最近 7 份自动备份，手动备份不受影响。系统决定实际执行时间，可能受省电策略延迟；可用“立即测试”检查文件夹权限和写入。")
                            .setPositiveButton("知道了", null).show()
                    },
                    settingsRow("安全保护") {
                        AppDialog.Builder(this).setTitle("安全保护")
                            .setMessage("禁止截图，无网络权限。离开软件后自动锁定，软件内查看和编辑不重复解锁。复制内容在 30 秒后尝试清除；系统停止进程时清理可能无法执行。")
                            .setPositiveButton("知道了", null).show()
                    },
                    settingsRow("生物识别说明") {
                        AppDialog.Builder(this).setTitle("生物识别")
                            .setMessage("在安全设置中验证主密码后开启。指纹或人脸由系统提供，只有支持加密认证的识别方式可用。取消或失败时仍可输入主密码。更改系统生物信息后可能需要重新开启；修改主密码或导入备份后需要重新开启。生物识别不能用于恢复备份，也不能找回主密码。")
                            .setPositiveButton("知道了", null).show()
                    },
                    settingsRow("版本", "1.10.1") {
                        AppDialog.Builder(this).setTitle("钥匙串 1.10.1").setMessage("本地账号密码管理器")
                            .setPositiveButton("知道了", null).show()
                    }
                ))
            }
        }
        root.addView(scrollContent(content), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun choice(title: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val box = vertical()
        val dialog = AppDialog.Builder(this).setTitle(title).setView(box)
            .setNegativeButton("取消", null).create()
        labels.forEachIndexed { index, label ->
            box.addView(settingsRow(label, icon = if (index == selected) R.drawable.ic_check else R.drawable.ic_circle) {
                dialog.dismiss()
                onSelect(index)
            }.apply { isSelected = index == selected })
        }
        dialog.show()
    }

    private fun chooseColor() {
        showThemeColorPicker { color -> Appearance.save(this, accent = color); recreate() }
    }

    private fun chooseAutoBackupFolder(frequency: String) {
        pendingAutoBackupFrequency = frequency
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        }, REQ_AUTO_BACKUP_FOLDER)
    }

    private fun runAutoBackupNow(successMessage: String) {
        Thread {
            val result = runCatching { AutoBackupManager.writeNow(this) }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    result.onSuccess { toast(successMessage); if (VaultSession.isUnlocked() && page == "auto") showPage("auto") }
                        .onFailure { toast("自动备份失败：${it.message ?: "未知错误"}") }
                }
            }
        }.start()
    }

    private fun exportBackup() {
        pendingExport = runCatching { VaultStorage.exportEncrypted(this) }
            .getOrElse { toast("无法准备备份：${it.message}"); return }
        val date = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "keychain-backup-$date.cxb")
        }, REQ_CREATE_BACKUP)
    }

    private fun confirmImport() {
        AppDialog.Builder(this)
            .setTitle("导入备份")
            .setMessage("导入会替换全部账号并清除未完成草稿。请先保存草稿并备份。")
            .setNegativeButton("取消", null)
            .setPositiveButton("选择文件") { _, _ ->
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, REQ_OPEN_BACKUP)
            }.show()
    }

    private fun showChangePassword() {
        val box = vertical()
        val first = field("新主密码", password = true)
        val second = field("确认新主密码", password = true)
        box.addView(first)
        box.addView(second.lp(top = 10))
        val dialog = AppDialog.Builder(this)
            .setTitle("修改主密码")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = first.text.toString(); val b = second.text.toString()
                when {
                    a.length < 8 -> first.error = "至少需要 8 位"
                    a != b -> second.error = "两次输入不一致"
                    else -> runCatching { VaultStorage.changePassword(this, a.toCharArray()) }
                        .onSuccess {
                            runCatching { BiometricUnlock.disable(this) }
                            toast("主密码已修改，生物识别需重新开启")
                            dialog.dismiss(); showPage("security")
                        }
                        .onFailure { toast("修改失败：${it.message}") }
                }
            }
        }
        dialog.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode in listOf(REQ_CREATE_BACKUP, REQ_OPEN_BACKUP, REQ_AUTO_BACKUP_FOLDER) &&
            resultCode == RESULT_OK && !VaultSession.isUnlocked()) {
            pendingResult = PendingResult(requestCode, resultCode, data)
            return
        }
        handleActivityResult(requestCode, resultCode, data)
    }

    private fun resumePendingResult() {
        val result = pendingResult ?: return
        pendingResult = null
        handleActivityResult(result.request, result.result, result.data)
    }

    private fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when {
            requestCode == REQ_CREATE_BACKUP && resultCode == RESULT_OK -> {
                showPage("backup"); writeBackup(data?.data)
            }
            requestCode == REQ_OPEN_BACKUP && resultCode == RESULT_OK -> {
                showPage("backup"); readBackup(data?.data)
            }
            requestCode == REQ_AUTO_BACKUP_FOLDER && resultCode == RESULT_OK -> {
                val uri = data?.data ?: return
                runCatching { persistAutoBackupFolderPermission(uri, data.flags) }
                    .onFailure {
                        toast("无法保存文件夹权限，请重新选择")
                        return
                    }
                AutoBackupManager.configure(this, uri, pendingAutoBackupFrequency)
                showPage("auto")
                runAutoBackupNow("已启用${AutoBackupManager.frequencyLabel(pendingAutoBackupFrequency)}自动备份")
            }
            requestCode == REQ_EDIT || requestCode == REQ_DETAIL -> {
                if (VaultSession.isUnlocked()) runCatching { VaultRepository.reload(this) }
                refreshList()
            }
        }
    }

    // The mask permits only the two URI grant flags. Lint cannot infer this
    // from a runtime Intent.flags bitmask; keep the suppression at this call only.
    @android.annotation.SuppressLint("WrongConstant")
    private fun persistAutoBackupFolderPermission(uri: Uri, intentFlags: Int) {
        val grantedFlags = intentFlags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        contentResolver.takePersistableUriPermission(uri, grantedFlags)
    }

    private fun writeBackup(uri: Uri?) {
        if (uri == null) return
        val text = pendingExport ?: runCatching { VaultStorage.exportEncrypted(this) }
            .getOrElse { toast("无法准备备份，请重试"); return }
        pendingExport = null
        runCatching {
            contentResolver.openOutputStream(uri, "w")!!.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
        }.onSuccess { toast("加密备份已导出") }
            .onFailure { toast("导出失败：${it.message}") }
    }

    private fun readBackup(uri: Uri?) {
        if (uri == null) return
        val text = runCatching {
            contentResolver.openInputStream(uri)!!.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_BACKUP_BYTES) { "备份文件过大" }
                    output.write(buffer, 0, count)
                }
                val bytes = output.toByteArray()
                String(bytes, Charsets.UTF_8)
            }
        }.getOrElse { toast("无法读取备份：${it.message}"); return }
        val password = field("该备份的主密码", password = true)
        val dialog = AppDialog.Builder(this)
            .setTitle("解密并导入")
            .setView(password)
            .setNegativeButton("取消", null)
            .setPositiveButton("导入", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                runCatching { VaultStorage.importEncrypted(this, text, password.text.toString().toCharArray()) }
                    .onSuccess {
                        VaultRepository.set(it)
                        runCatching { BiometricUnlock.disable(this) }
                        val cleared = runCatching { EditorDraftStore.clear(this) }.isSuccess
                        toast(if (cleared) "导入完成" else "导入完成，旧草稿清理失败")
                        dialog.dismiss()
                        showHome()
                    }
                    .onFailure {
                        if (it is WrongPasswordException) password.error = "备份主密码不正确"
                        else toast("导入失败：${it.message}")
                    }
            }
        }
        dialog.show()
    }

    private fun lockNow() {
        biometric.cancel()
        platformDrag?.cancel()
        VaultRepository.clear()
        showUnlock()
    }

    override fun onStop() {
        biometric.cancel()
        platformDrag?.cancel()
        super.onStop()
    }

    private fun unlockBiometrically() {
        if (VaultSession.isUnlocked()) return
        biometric.start(false, onSuccess = { data ->
            VaultRepository.set(requireNotNull(data))
            showHome()
            resumePendingResult()
        }, onMessage = { message -> showUnlock(message) })
    }

    private fun configureBiometrics() {
        if (BiometricUnlock.isEnabled(this)) {
            AppDialog.Builder(this).setTitle("关闭生物识别？")
                .setNegativeButton("取消", null)
                .setPositiveButton("关闭") { _, _ ->
                    runCatching { BiometricUnlock.disable(this) }
                        .onSuccess { showPage("security") }
                        .onFailure { toast("关闭失败，请重试") }
                }.show()
            return
        }
        BiometricUnlock.unavailableReason(this)?.let { toast(it); return }
        val password = field("主密码", password = true)
        val dialog = AppDialog.Builder(this).setTitle("开启生物识别")
            .setView(password).setNegativeButton("取消", null).setPositiveButton("验证", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!VaultSession.isUnlocked()) { dialog.dismiss(); lockNow(); return@setOnClickListener }
                val chars = password.text.toString().toCharArray()
                try {
                    val data = VaultStorage.unlock(this, chars)
                    VaultRepository.set(data)
                    password.text.clear()
                    dialog.dismiss()
                    biometric.start(true, onSuccess = {
                        toast("已开启生物识别")
                        showPage("security")
                    }, onMessage = { toast(it); if (VaultSession.isUnlocked()) showPage("security") })
                } catch (_: WrongPasswordException) {
                    password.text.clear(); password.error = "主密码不正确"
                } catch (_: Exception) {
                    toast("无法验证，请重试")
                } finally { chars.fill('\u0000') }
            }
        }
        dialog.show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
