package com.fluia.fluiagent.ui

import android.content.Context

/** A apresentação com pedidos de permissão acontece uma vez neste aparelho. */
object WelcomeStore {
    private const val PREF = "fluia-welcome"
    private const val KEY = "completed"

    fun isCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun complete(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).commit()
    }
}
