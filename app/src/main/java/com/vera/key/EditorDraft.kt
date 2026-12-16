package com.vera.key

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EditorDraft(
    val id: String = UUID.randomUUID().toString(),
    val entryId: String? = null,
    val accountId: String? = null,
    val addingAccount: Boolean = false,
    val name: String = "",
    val accounts: MutableList<AccountItem> = mutableListOf(),
    val baseFingerprint: String = "",
    val scrollY: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val publishing: Boolean = false
) {
    fun matches(entry: String?, account: String?, adding: Boolean) =
        entryId == entry && accountId == account && addingAccount == adding

    fun normalizedAccounts(): MutableList<AccountItem> = accounts.map { account ->
        account.copy(label = account.label.trim(), groups = account.groups.mapNotNull { group ->
            val items = group.items.map { item ->
                item.copy(type = item.type.trim(), value = item.value.trim(),
                    notes = item.notes.map { note ->
                        BindingNote(note.name.trim().ifEmpty { "备注" }, note.value.trim())
                    }.filterNot { it.isEmpty() }.toMutableList())
            }.filterNot { it.isEmpty() }.toMutableList()
            val name = group.name.trim()
            if (items.isEmpty() && name.isEmpty()) null else group.copy(name = name, items = items)
        }.toMutableList())
    }.toMutableList()

    fun compatible(data: VaultData): Boolean {
        if (entryId == null) return data.entries.none { it.id == id }
        val entry = data.entries.firstOrNull { it.id == entryId } ?: return false
        if (addingAccount) return entry.accounts.none { it.id == accounts.firstOrNull()?.id }
        if (accountId != null && entry.accounts.none { it.id == accountId }) return false
        return fingerprint(entry, accountId) == baseFingerprint
    }

    // Stable IDs and content comparison prevent duplicate publication if draft cleanup failed.
    fun alreadySaved(data: VaultData): Boolean {
        if (!publishing) return false
        val entry = data.entries.firstOrNull { it.id == (entryId ?: id) } ?: return false
        val normalized = normalizedAccounts()
        return if (addingAccount || accountId != null) {
            normalized.size == 1 && entry.accounts.firstOrNull { it.id == normalized.single().id } == normalized.single()
        } else entry.name == name.trim() && entry.accounts == normalized
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("entryId", entryId).put("accountId", accountId)
        .put("addingAccount", addingAccount).put("baseFingerprint", baseFingerprint).put("scrollY", scrollY)
        .put("updatedAt", updatedAt).put("publishing", publishing).put("form", JSONObject(VaultJson.encode(VaultData(mutableListOf(
            VaultEntry(id = id, name = name, accounts = accounts, createdAt = 0, updatedAt = 0))))))

    companion object {
        fun fromJson(json: JSONObject): EditorDraft {
            val form = VaultJson.decode(json.getJSONObject("form").toString()).entries.single()
            return EditorDraft(json.getString("id"), json.optString("entryId").takeIf { it.isNotEmpty() },
                json.optString("accountId").takeIf { it.isNotEmpty() }, json.optBoolean("addingAccount"),
                form.name, form.accounts, json.optString("baseFingerprint"), json.optInt("scrollY"), json.getLong("updatedAt"), json.optBoolean("publishing"))
        }

        fun fingerprint(entry: VaultEntry, accountId: String?): String {
            val snapshot = if (accountId == null) entry.copy(createdAt = 0, updatedAt = 0)
                else VaultEntry(id = "", name = "", accounts = entry.accounts.filter { it.id == accountId }.toMutableList(), createdAt = 0, updatedAt = 0)
            val clear = VaultJson.encode(VaultData(mutableListOf(snapshot))).toByteArray(Charsets.UTF_8)
            return try { Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(clear), Base64.NO_WRAP) }
            finally { clear.fill(0) }
        }
    }
}

/** Local drafts only; the committed vault and .cxb layout remain untouched. */
object EditorDraftStore {
    private const val PREFS = "encrypted_editor_drafts"
    private const val AAD = "keychain-editor-drafts-v1"
    private val random = SecureRandom()
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(c: Context): List<EditorDraft> {
        val key = VaultSession.key() ?: error("请先解锁")
        return try {
            val encoded = prefs(c).getString("payload", null) ?: return emptyList()
            val envelope = JSONObject(encoded)
            require(envelope.getInt("format") == 1)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)))
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            val clear = cipher.doFinal(Base64.decode(envelope.getString("data"), Base64.NO_WRAP))
            try {
                val array = JSONArray(String(clear, Charsets.UTF_8))
                (0 until array.length()).map { EditorDraft.fromJson(array.getJSONObject(it)) }
            } finally { clear.fill(0) }
        } finally { key.fill(0) }
    }

    fun save(c: Context, draft: EditorDraft) {
        val drafts = load(c).filterNot { it.id == draft.id ||
            (draft.entryId != null && it.matches(draft.entryId, draft.accountId, draft.addingAccount)) }
        write(c, drafts + draft)
    }

    fun remove(c: Context, id: String) { write(c, load(c).filterNot { it.id == id }) }

    fun clear(c: Context) { check(prefs(c).edit().clear().commit()) { "草稿清理失败" } }

    private fun write(c: Context, drafts: List<EditorDraft>) {
        val key = VaultSession.key() ?: error("请先解锁")
        try {
            if (drafts.isEmpty()) { clear(c); return }
            val array = JSONArray().apply { drafts.forEach { put(it.toJson()) } }
            val clear = array.toString().toByteArray(Charsets.UTF_8)
            val iv = ByteArray(12).also(random::nextBytes)
            val encrypted = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
                cipher.doFinal(clear)
            } finally { clear.fill(0) }
            val envelope = JSONObject().put("format", 1).put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            check(prefs(c).edit().putString("payload", envelope.toString()).commit()) { "草稿保存失败" }
        } finally { key.fill(0) }
    }
}
