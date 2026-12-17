package com.qualityhoarder.core

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

data class InstagramSession(val cookies: Map<String, String>) {
    val isLoggedIn: Boolean get() = !cookies["sessionid"].isNullOrEmpty()
    val csrfToken: String? get() = cookies["csrftoken"]
    val userId: String? get() = cookies["ds_user_id"]

    fun cookieHeader(): String = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    fun toNetscape(): String = buildString {
        append("# Netscape HTTP Cookie File\n")
        for ((name, value) in cookies) {
            append(listOf(".instagram.com", "TRUE", "/", "TRUE", "0", name, value).joinToString("\t")).append('\n')
        }
    }

    fun toJson(): String = Json.encodeToString(SERIALIZER, cookies)

    companion object {
        private val SERIALIZER = MapSerializer(String.serializer(), String.serializer())

        fun fromCookieString(raw: String): InstagramSession {
            val map = LinkedHashMap<String, String>()
            for (part in raw.split(';')) {
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq <= 0) continue
                map[p.substring(0, eq).trim()] = p.substring(eq + 1)
            }
            return InstagramSession(map)
        }

        fun fromJson(s: String): InstagramSession = InstagramSession(Json.decodeFromString(SERIALIZER, s))
    }
}
