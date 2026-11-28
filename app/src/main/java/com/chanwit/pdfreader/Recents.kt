package com.chanwit.pdfreader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Recent(val uri: String, val name: String, val page: Int, val time: Long)

object Recents {
    private const val PREFS = "recents"
    private const val KEY = "list"
    private const val MAX = 30

    fun load(ctx: Context): MutableList<Recent> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Recent(o.getString("uri"), o.getString("name"), o.optInt("page", 0), o.optLong("time", 0))
        }
    }

    private fun save(ctx: Context, list: List<Recent>) {
        val arr = JSONArray()
        list.take(MAX).forEach {
            arr.put(JSONObject().put("uri", it.uri).put("name", it.name).put("page", it.page).put("time", it.time))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun get(ctx: Context, uri: String): Recent? = load(ctx).firstOrNull { it.uri == uri }

    fun upsert(ctx: Context, uri: String, name: String, page: Int) {
        val list = load(ctx)
        list.removeAll { it.uri == uri }
        list.add(0, Recent(uri, name, page, System.currentTimeMillis()))
        save(ctx, list)
    }

    fun remove(ctx: Context, uri: String) {
        val list = load(ctx)
        list.removeAll { it.uri == uri }
        save(ctx, list)
    }
}
