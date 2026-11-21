package com.vera.key

import android.content.Context

object VaultRepository {
    private var current: VaultData? = null

    fun set(data: VaultData) { current = data }
    fun data(): VaultData = current ?: error("数据尚未解锁")

    fun reload(context: Context): VaultData = VaultStorage.load(context).also(::set)

    fun save(context: Context) {
        VaultStorage.save(context, data())
    }

    fun entry(id: String): VaultEntry? = current?.entries?.firstOrNull { it.id == id }

    fun clear() {
        current = null
        VaultSession.clear()
    }
}
