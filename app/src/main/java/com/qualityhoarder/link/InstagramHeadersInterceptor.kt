package com.qualityhoarder.link

import com.qualityhoarder.core.InstagramSession
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/**
 * Always sets the desktop Chrome User-Agent; sets the session Cookie only for Instagram hosts.
 * Install with addNetworkInterceptor so every redirect hop is checked against its own host.
 */
class InstagramHeadersInterceptor(
    private val sessionProvider: () -> InstagramSession?,
    private val isInstagramUrl: (HttpUrl) -> Boolean = { it.host == "instagram.com" || it.host.endsWith(".instagram.com") },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val b = req.newBuilder().header("User-Agent", DESKTOP_USER_AGENT).removeHeader("Cookie")
        if (isInstagramUrl(req.url)) {
            sessionProvider()?.cookieHeader()?.takeIf { it.isNotEmpty() }?.let { b.header("Cookie", it) }
        }
        return chain.proceed(b.build())
    }
}
