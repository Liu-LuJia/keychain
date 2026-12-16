package com.vera.key

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SortAndNotesTest {
    private fun vault(items: MutableList<BindingItem>) = VaultData(mutableListOf(
        VaultEntry("p", "平台", mutableListOf(AccountItem("a", "账号",
            mutableListOf(BindingGroup("g", "绑定", items)))), 1, 2)
    ))

    private fun items(data: VaultData) = data.entries.single().accounts.single().groups.single().items

    @Test fun oldV2NoteAndEncodingArePreserved() {
        val old = """{"format":2,"entries":[{"id":"p","name":"平台","createdAt":1,"updatedAt":2,"accounts":[{"id":"a","label":"账号","groups":[{"id":"g","name":"绑定","items":[{"id":"i","type":"名称","value":"内容","password":"示例","note":"原有备注"}]}]}]}]}"""
        val data = VaultJson.decode(old)
        assertEquals(listOf(BindingNote("备注", "原有备注")), items(data).single().notes)
        assertEquals(JSONObject(old).toString(), JSONObject(VaultJson.encode(data)).toString())
    }

    @Test fun oldV1AccountAndBindingNotesArePreserved() {
        val old = """{"format":1,"entries":[{"id":"p","name":"平台","accounts":[{"id":"a","label":"账号","password":"示例","note":"旧账号备注","bindings":[{"id":"i","type":"名称","value":"内容","note":"旧条目备注"}]}]}]}"""
        val data = VaultJson.decode(old)
        assertEquals(listOf("旧条目备注", "旧账号备注"), items(data).map { it.notes.single().value })
        assertEquals(listOf("备注", "备注"), items(data).map { it.notes.single().name })
    }

    @Test fun namedMultipleNotesRoundTripAndSearch() {
        val data = vault(mutableListOf(BindingItem("i", "名称", "内容", "示例",
            mutableListOf(BindingNote("金额", "100"), BindingNote("备注", "测试"), BindingNote("备注", "第二条")))))
        val encoded = VaultJson.encode(data)
        assertEquals(3, JSONObject(encoded).getInt("format"))
        assertEquals(data, VaultJson.decode(encoded))
        val account = data.entries.single().accounts.single()
        assertTrue(account.matches("金额"))
        assertTrue(account.matches("第二条"))
        assertFalse(account.matches("无匹配"))
    }

    @Test fun namedSingleAndEmptyDraftNotesUseLosslessFormat() {
        val data = vault(mutableListOf(BindingItem("i", notes = mutableListOf(BindingNote("金额", "")))))
        assertEquals(3, JSONObject(VaultJson.encode(data)).getInt("format"))
        assertFalse(items(data).single().isEmpty())
        assertEquals(data, VaultJson.decode(VaultJson.encode(data)))
        val form = EditorDraft(id = "draft", accounts = vault(mutableListOf(BindingItem("i", type = "名称",
            notes = mutableListOf(BindingNote("", " 原文 "), BindingNote("备注", ""))))).entries.single().accounts)
        val restored = EditorDraft.fromJson(form.toJson())
        assertEquals(form, restored)
        assertEquals(listOf(BindingNote("备注", "原文")),
            restored.normalizedAccounts().single().groups.single().items.single().notes)
    }

    @Test fun defaultSingleOrNoNotesRemainV2Compatible() {
        val data = vault(mutableListOf(BindingItem("i", notes = mutableListOf(BindingNote(value = "原文"))),
            BindingItem("j", type = "另一个条目")))
        val encoded = VaultJson.encode(data)
        assertEquals(2, JSONObject(encoded).getInt("format"))
        assertEquals(data, VaultJson.decode(encoded))
    }

    @Test fun reorderItemsPreservesParentsAndAllSecrets() {
        val a = BindingItem("a", "甲", "内容", "示例", mutableListOf(BindingNote("金额", "100")))
        val b = BindingItem("b", "乙")
        val original = vault(mutableListOf(a, b)).entries.single()
        val other = BindingGroup("other", "其他", mutableListOf(BindingItem("c", "丙")))
        original.accounts.single().groups.add(other)
        val sorted = AccountActions.reorderItems(original, "a", "g", listOf("b", "a"))
        assertEquals(listOf(b, a), sorted.accounts.single().groups.first().items)
        assertEquals(other, sorted.accounts.single().groups[1])
        assertEquals(listOf(a, b), original.accounts.single().groups.first().items)
        assertEquals("p", sorted.id)
        assertEquals("a", sorted.accounts.single().id)
        assertEquals("g", sorted.accounts.single().groups.first().id)
    }

    @Test fun invalidSiblingOrderCannotMoveBetweenParentsOrDuplicateItems() {
        val entry = vault(mutableListOf(BindingItem("a"), BindingItem("b"))).entries.single()
        for (ids in listOf(listOf("a", "a"), listOf("a", "outside"), listOf("a"))) {
            try {
                AccountActions.reorderItems(entry, "a", "g", ids)
                fail("Invalid order was accepted")
            } catch (_: IllegalArgumentException) {
                assertEquals(listOf("a", "b"), entry.accounts.single().groups.single().items.map { it.id })
            }
        }
    }

    @Test fun higherUnsupportedFormatIsRejected() {
        try {
            VaultJson.decode("""{"format":4,"entries":[]}""")
            fail("Unsupported format was accepted")
        } catch (_: IllegalArgumentException) { }
    }
}
