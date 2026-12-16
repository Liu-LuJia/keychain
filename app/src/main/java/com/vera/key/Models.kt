package com.vera.key

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class BindingNote(val name: String = "备注", val value: String = "") {
    fun isEmpty() = value.isBlank() && (name.isBlank() || name.trim() == "备注")
}

data class BindingItem(
    var id: String = UUID.randomUUID().toString(),
    var type: String = "",
    var value: String = "",
    var password: String = "",
    var notes: MutableList<BindingNote> = mutableListOf()
) {
    fun isEmpty() = type.isBlank() && value.isBlank() && password.isEmpty() && notes.all { it.isEmpty() }
}

data class BindingGroup(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var items: MutableList<BindingItem> = mutableListOf()
)

data class AccountItem(
    var id: String = UUID.randomUUID().toString(),
    var label: String = "",
    var groups: MutableList<BindingGroup> = mutableListOf()
) {
    fun matches(query: String): Boolean = label.contains(query, true) || groups.any { group ->
        group.name.contains(query, true) || group.items.any {
            it.type.contains(query, true) || it.value.contains(query, true) ||
                it.notes.any { note -> note.name.contains(query, true) || note.value.contains(query, true) }
        }
    }
}

data class VaultEntry(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var accounts: MutableList<AccountItem> = mutableListOf(),
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis()
) {
    // Return a new entry, keeping live data unchanged until a successful disk write.
    fun withAccount(account: AccountItem, adding: Boolean): VaultEntry {
        val index = accounts.indexOfFirst { it.id == account.id }
        require(if (adding) index < 0 else index >= 0) { "账号已变化，请重新打开" }
        val updated = accounts.toMutableList()
        if (adding) updated.add(account) else updated[index] = account
        return copy(accounts = updated, updatedAt = System.currentTimeMillis())
    }
}

data class VaultData(val entries: MutableList<VaultEntry> = mutableListOf())

object VaultJson {
    // The encrypted .cxb envelope remains v1. Only payloads that cannot be
    // represented losslessly as a single default note use decrypted format 3.
    // Keeping the old encoding for representable data also preserves v2 draft fingerprints.
    fun encode(data: VaultData): String {
        val format = if (data.entries.all { entry -> entry.accounts.all { account ->
            account.groups.all { group -> group.items.all { item ->
                item.notes.isEmpty() || (item.notes.size == 1 &&
                    item.notes.single().name == "备注" && item.notes.single().value.isNotEmpty())
            } }
        } }) 2 else 3
        val entries = JSONArray()
        data.entries.forEach { entry ->
            val accounts = JSONArray()
            entry.accounts.forEach { account ->
                val groups = JSONArray()
                account.groups.forEach { group ->
                    val items = JSONArray()
                    group.items.forEach { item ->
                        val encoded = JSONObject().put("id", item.id).put("type", item.type)
                            .put("value", item.value).put("password", item.password)
                        if (format == 2) {
                            encoded.put("note", item.notes.singleOrNull()?.value.orEmpty())
                        } else {
                            val notes = JSONArray()
                            item.notes.forEach { note ->
                                notes.put(JSONObject().put("name", note.name).put("value", note.value))
                            }
                            encoded.put("notes", notes)
                        }
                        items.put(encoded)
                    }
                    groups.put(JSONObject().put("id", group.id).put("name", group.name).put("items", items))
                }
                accounts.put(JSONObject().put("id", account.id).put("label", account.label).put("groups", groups))
            }
            entries.put(JSONObject().put("id", entry.id).put("name", entry.name)
                .put("createdAt", entry.createdAt).put("updatedAt", entry.updatedAt).put("accounts", accounts))
        }
        return JSONObject().put("format", format).put("entries", entries).toString()
    }

    fun decode(text: String): VaultData {
        val root = JSONObject(text)
        val format = root.optInt("format", 1)
        require(format in 1..3) { "不支持的数据格式，请使用更新版本" }
        val result = VaultData()
        val entries = root.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until entries.length()) {
            val obj = entries.getJSONObject(i)
            val accountList = mutableListOf<AccountItem>()
            val accounts = obj.optJSONArray("accounts") ?: JSONArray()
            for (j in 0 until accounts.length()) {
                val account = accounts.getJSONObject(j)
                val id = account.optString("id", UUID.randomUUID().toString())
                val groups = mutableListOf<BindingGroup>()
                if (format >= 2) {
                    val array = account.getJSONArray("groups")
                    for (k in 0 until array.length()) {
                        val group = array.getJSONObject(k)
                        groups += BindingGroup(group.optString("id", UUID.randomUUID().toString()),
                            group.optString("name"), readItems(group.getJSONArray("items"), format))
                    }
                } else {
                    val items = readItems(account.optJSONArray("bindings") ?: JSONArray(), format)
                    val username = account.optString("username")
                    if (items.isEmpty() && username.isNotBlank()) {
                        items += BindingItem(id = "$id-legacy-username", type = "账号", value = username)
                    }
                    // Do not guess which old binding an account-level password belonged to.
                    val password = account.optString("password")
                    val note = account.optString("note")
                    if (password.isNotEmpty() || note.isNotBlank()) {
                        items += BindingItem(id = "$id-legacy-secret", password = password, notes = legacyNotes(note))
                    }
                    if (items.isNotEmpty()) groups += BindingGroup("$id-legacy-group", "", items)
                }
                accountList += AccountItem(id, account.optString("label"), groups)
            }
            result.entries += VaultEntry(obj.optString("id", UUID.randomUUID().toString()),
                obj.optString("name"), accountList,
                obj.optLong("createdAt", System.currentTimeMillis()), obj.optLong("updatedAt", System.currentTimeMillis()))
        }
        return result
    }

    private fun legacyNotes(value: String): MutableList<BindingNote> =
        if (value.isEmpty()) mutableListOf() else mutableListOf(BindingNote(value = value))

    private fun readItems(array: JSONArray, format: Int): MutableList<BindingItem> =
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val notes = if (format == 3) {
                val encoded = item.getJSONArray("notes")
                (0 until encoded.length()).map { noteIndex ->
                    val note = encoded.getJSONObject(noteIndex)
                    BindingNote(note.getString("name"), note.getString("value"))
                }.toMutableList()
            } else legacyNotes(item.optString("note"))
            BindingItem(item.optString("id", UUID.randomUUID().toString()), item.optString("type"),
                item.optString("value"), item.optString("password"), notes)
        }.toMutableList()
}
