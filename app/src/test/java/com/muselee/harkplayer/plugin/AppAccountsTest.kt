package com.muselee.harkplayer.plugin

import org.junit.Assert.assertEquals
import org.junit.Test

class AppAccountsTest {
    private val pikpakKeys = setOf("pikpak_restore", "pikpak_username", "pikpak_password", "pikpak_refresh_token")

    @Test fun appLoginFillsEmptyPluginAccount() {
        val r = AppAccounts.withPikPak(pikpakKeys, mapOf("pikpak_restore" to "开启"), "a@b.com", "pw")
        assertEquals("a@b.com", r["pikpak_username"]); assertEquals("pw", r["pikpak_password"]); assertEquals("开启", r["pikpak_restore"])
    }

    @Test fun pluginOwnAccountWins() {
        val own = mapOf("pikpak_username" to "mine", "pikpak_password" to "x")
        assertEquals(own, AppAccounts.withPikPak(pikpakKeys, own, "a@b.com", "pw"))
        val tok = mapOf("pikpak_refresh_token" to "t")
        assertEquals(tok, AppAccounts.withPikPak(pikpakKeys, tok, "a@b.com", "pw"))
    }

    @Test fun nothingWhenLoggedOutOrNotDeclared() {
        assertEquals(emptyMap<String, String>(), AppAccounts.withPikPak(pikpakKeys, emptyMap(), "", ""))
        assertEquals(emptyMap<String, String>(), AppAccounts.withPikPak(setOf("quark_cookie"), emptyMap(), "a@b.com", "pw"))
    }
}
