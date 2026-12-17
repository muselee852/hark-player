package com.muselee.harkplayer.data

/** Pure helpers for the Quark login cookie string ("a=1; b=2"). */
object QuarkCookies {
    /** Cookies that make up a Quark login; everything else (CAS/analytics) is not kept. */
    val AUTH = listOf("__pus", "__puus", "__kp", "__kps", "__ktd", "__uid")

    fun parse(cookie: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        cookie.split(';').forEach { part ->
            val i = part.indexOf('=')
            if (i > 0) {
                val k = part.substring(0, i).trim()
                val v = part.substring(i + 1).trim()
                if (k.isNotEmpty()) map[k] = v
            }
        }
        return map
    }

    fun format(map: Map<String, String>) = map.entries.joinToString("; ") { "${it.key}=${it.value}" }

    /**
     * Merges Set-Cookie header values into [existing]. Only [AUTH] cookies are updated
     * (Quark rolls __puus / __pus on API responses); an expired or empty cookie never wipes a stored one.
     */
    fun merge(existing: String, setCookies: List<String>): String {
        val map = parse(existing)
        for (header in setCookies) {
            val first = header.substringBefore(';')
            val i = first.indexOf('=')
            if (i <= 0) continue
            val k = first.substring(0, i).trim()
            val v = first.substring(i + 1).trim()
            val attrs = header.lowercase()
            val expired = "max-age=0" in attrs || "max-age=-" in attrs
            if (k in AUTH && v.isNotEmpty() && v != "deleted" && !expired) map[k] = v
        }
        return format(map)
    }

    fun hasLogin(cookie: String) = parse(cookie)["__pus"].orEmpty().isNotEmpty()
}
