package com.projectx1.assistant

import android.content.Context

class PreferencesAliasStore(context: Context) : AliasStore {
    private val preferences = context.getSharedPreferences("approved_aliases", Context.MODE_PRIVATE)

    override fun aliasesFor(commandId: String): List<String> =
        preferences.getStringSet(commandId, emptySet()).orEmpty().toList()

    override fun addApprovedAlias(commandId: String, alias: String) {
        val normalized = alias.trim()
        if (normalized.isEmpty()) return
        val updated = preferences.getStringSet(commandId, emptySet()).orEmpty().toMutableSet()
        updated.add(normalized)
        preferences.edit().putStringSet(commandId, updated).apply()
    }
}
