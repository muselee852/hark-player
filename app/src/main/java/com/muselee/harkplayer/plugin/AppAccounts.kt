package com.muselee.harkplayer.plugin

/** The app's own logins handed to plugins that declare matching account settings (user 12-16: 设置中登录一次，所有插件共用账号). */
object AppAccounts {
    /** Fills pikpak_username/pikpak_password from the app login. A plugin whose PikPak fields the user filled keeps its own. */
    fun withPikPak(declared: Set<String>, own: Map<String, String>, user: String, password: String): Map<String, String> {
        if (user.isBlank() || password.isEmpty()) return own
        if ("pikpak_username" !in declared || "pikpak_password" !in declared) return own
        val filled = listOf("pikpak_username", "pikpak_password", "pikpak_refresh_token").any { own[it].orEmpty().isNotBlank() }
        return if (filled) own else own + mapOf("pikpak_username" to user, "pikpak_password" to password)
    }
}
