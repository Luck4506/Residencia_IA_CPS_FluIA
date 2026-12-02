package com.fluia.fluiagent.ui

import android.content.Context

/**
 * Porta de entrada da sessão: conta Firebase ou uso temporário sem login.
 * Não é autenticação de API; só evita reabrir a tela a cada cold start.
 */
object SessionEntryStore {
    private const val PREF = "fluia-session-entry"
    private const val KEY = "mode"
    private const val MODE_GUEST = "guest"
    private const val MODE_ACCOUNT = "account"

    fun hasEntered(context: Context): Boolean =
        mode(context) != null

    fun isGuest(context: Context): Boolean =
        mode(context) == MODE_GUEST

    fun enterAsGuest(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, MODE_GUEST)
            .commit()
    }

    fun enterWithAccount(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, MODE_ACCOUNT)
            .commit()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .commit()
    }

    private fun mode(context: Context): String? =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null)
}
