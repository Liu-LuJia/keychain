package com.vera.key

/** Counts visible app activities, not time spent on individual pages. */
class ForegroundState {
    private var started = 0
    fun started() { started++ }
    fun stopped(changingConfiguration: Boolean): Boolean {
        started = (started - 1).coerceAtLeast(0)
        return started == 0 && !changingConfiguration
    }
}

object PlatformOrder {
    fun move(entries: List<VaultEntry>, fromId: String, toId: String): MutableList<VaultEntry> {
        val result = entries.toMutableList()
        val from = result.indexOfFirst { it.id == fromId }
        val to = result.indexOfFirst { it.id == toId }
        if (from >= 0 && to >= 0 && from != to) result.add(to, result.removeAt(from))
        return result
    }
}

object AccountActions {
    fun reorder(entry: VaultEntry, ids: List<String>): VaultEntry {
        OrderIds.validate(entry.accounts.map { it.id }, ids)
        val latest = entry.accounts.associateBy { it.id }
        return entry.copy(accounts = ids.map { latest.getValue(it) }.toMutableList(),
            updatedAt = System.currentTimeMillis())
    }

    fun reorderGroups(entry: VaultEntry, accountId: String, ids: List<String>): VaultEntry {
        val account = requireNotNull(entry.accounts.firstOrNull { it.id == accountId })
        OrderIds.validate(account.groups.map { it.id }, ids)
        val latest = account.groups.associateBy { it.id }
        return entry.withAccount(account.copy(groups = ids.map { latest.getValue(it) }.toMutableList()), false)
    }

    fun reorderItems(entry: VaultEntry, accountId: String, groupId: String, ids: List<String>): VaultEntry {
        val account = requireNotNull(entry.accounts.firstOrNull { it.id == accountId })
        val group = requireNotNull(account.groups.firstOrNull { it.id == groupId })
        OrderIds.validate(group.items.map { it.id }, ids)
        val latest = group.items.associateBy { it.id }
        val reordered = group.copy(items = ids.map { latest.getValue(it) }.toMutableList())
        val groups = account.groups.map { if (it.id == groupId) reordered else it }.toMutableList()
        return entry.withAccount(account.copy(groups = groups), false)
    }

    fun remove(entry: VaultEntry, accountId: String): VaultEntry {
        require(entry.accounts.any { it.id == accountId }) { "账号已变化，请重新打开" }
        return entry.copy(accounts = entry.accounts.filterNot { it.id == accountId }.toMutableList(),
            updatedAt = System.currentTimeMillis())
    }
}

object OrderIds {
    fun move(ids: List<String>, fromId: String, toId: String): List<String> {
        val result = ids.toMutableList()
        val from = result.indexOf(fromId)
        val to = result.indexOf(toId)
        if (from >= 0 && to >= 0 && from != to) result.add(to, result.removeAt(from))
        return result
    }

    fun validate(current: List<String>, proposed: List<String>) {
        require(current.size == proposed.size && proposed.toSet().size == proposed.size &&
            current.toSet() == proposed.toSet()) { "内容已变化，请重新打开" }
    }
}
