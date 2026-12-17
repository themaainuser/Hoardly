package com.qualityhoarder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramSessionTest {
    @Test fun parsesCookieManagerString() {
        val s = InstagramSession.fromCookieString("csrftoken=abc; sessionid=s%3A1; ds_user_id=42")
        assertTrue(s.isLoggedIn); assertEquals("abc", s.csrfToken); assertEquals("42", s.userId)
    }

    @Test fun netscapeFormat() {
        val lines = InstagramSession(mapOf("sessionid" to "v")).toNetscape().lines()
        assertEquals("# Netscape HTTP Cookie File", lines[0])
        assertTrue(lines.any { it.split('\t') == listOf(".instagram.com", "TRUE", "/", "TRUE", "0", "sessionid", "v") })
    }

    @Test fun jsonRoundTrip() {
        val s = InstagramSession(mapOf("a" to "1"))
        assertEquals(s, InstagramSession.fromJson(s.toJson()))
    }

    @Test fun cookieHeaderJoins() {
        assertEquals("a=1; b=2", InstagramSession(linkedMapOf("a" to "1", "b" to "2")).cookieHeader())
    }

    @Test fun valueWithEqualsAndEncodingKeptAsIs() {
        val s = InstagramSession.fromCookieString("sessionid=a=b%3D==; x=1")
        assertEquals("a=b%3D==", s.cookies["sessionid"])
    }

    @Test fun emptyAndMalformedInput() {
        assertTrue(InstagramSession.fromCookieString("").cookies.isEmpty())
        assertTrue(InstagramSession.fromCookieString("junk; ; =v").cookies.isEmpty())
        assertEquals("", InstagramSession.fromCookieString("e=").cookies["e"])
        assertFalse(InstagramSession(emptyMap()).isLoggedIn)
        assertFalse(InstagramSession(mapOf("sessionid" to "")).isLoggedIn)
    }
}
