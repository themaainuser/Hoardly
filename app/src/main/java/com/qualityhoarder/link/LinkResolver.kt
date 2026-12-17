package com.qualityhoarder.link

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class LinkResolver(private val client: OkHttpClient) {
    /** Follows redirects for /share/ links only; any other URL is returned unchanged with no request. */
    suspend fun resolve(url: String): String {
        val http = url.toHttpUrlOrNull() ?: return url
        if (!http.encodedPath.startsWith("/share/")) return url
        return withContext(Dispatchers.IO) {
            val followingClient = client.newBuilder().followRedirects(true).followSslRedirects(true).build()
            followingClient.newCall(Request.Builder().url(http).get().build()).execute().use { response ->
                val path = response.request.url.encodedPath
                if (!response.isSuccessful || path.startsWith("/accounts/login") || path.startsWith("/challenge")) {
                    throw IOException("Couldn't open the share link")
                }
                response.request.url.toString()
            }
        }
    }
}
