package com.example.cfipbench.core

import android.content.Context

/** 令牌只存 App 私有 SharedPreferences（MODE_PRIVATE，其他应用读不到），不落外部文件、不上云。 */
object TokenStore {
    private const val FILE = "cfip_prefs"
    private const val KEY = "github_pat"

    fun get(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun put(context: Context, token: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY, token.trim()).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
