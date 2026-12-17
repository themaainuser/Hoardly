package com.qualityhoarder.ui.setup

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Setup step 3: Instagram's own login page in a WebView. Once a `sessionid` cookie exists, the
 * instagram.com cookies are stored encrypted, the WebView's own (plaintext) cookies are wiped, and
 * the activity finishes with RESULT_OK.
 */
class InstagramLoginActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private var stored = false

    @SuppressLint("SetJavaScriptEnabled") // Instagram's login page needs JavaScript.
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) = checkLogin()

                // Instagram navigates inside the page after login; check those steps too.
                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) = checkLogin()
            }
        }
        cookies.setAcceptThirdPartyCookies(webView, true)

        val root = FrameLayout(this).apply { addView(webView) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            // Start logged out, so "Log in again" can't silently reuse an expired session.
            cookies.removeAllCookies { if (!isDestroyed) webView.loadUrl(LOGIN_URL) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    private fun checkLogin() {
        if (stored) return
        val raw = CookieManager.getInstance().getCookie(INSTAGRAM) ?: return
        val session = InstagramSession.fromCookieString(raw)
        if (!session.isLoggedIn) return
        stored = true
        val appContext = applicationContext
        lifecycleScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                KeystoreSecretStore(appContext).put(SecretKey.INSTAGRAM_COOKIES, session.toJson())
            }
            // The encrypted copy is the only one kept: wipe the WebView's plaintext cookie store.
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            setResult(RESULT_OK)
            finish()
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val INSTAGRAM = "https://www.instagram.com"
        const val LOGIN_URL = "https://www.instagram.com/accounts/login/"
    }
}
