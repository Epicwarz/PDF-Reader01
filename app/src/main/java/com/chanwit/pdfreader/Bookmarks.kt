package com.chanwit.pdfreader

import android.content.Context

object Bookmarks {
    private const val PREFS = "bookmarks"

    fun get(ctx: Context, uri: String): List<Int> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(uri, "") ?: ""
        return raw.split(",").mapNotNull { it.toIntOrNull() }
    }

    fun save(ctx: Context, uri: String, pages: Collection<Int>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(uri, pages.sorted().joinToString(",")).apply()
    }
}
