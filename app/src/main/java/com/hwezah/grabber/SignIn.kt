package com.hwezah.grabber

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hwezah.grabber.design.Button
import com.hwezah.grabber.design.CARD
import com.hwezah.grabber.design.Ink
import com.hwezah.grabber.design.Type
import java.io.File

/** Sites you can sign in to, so yt-dlp can fetch what they only show to signed-in accounts. */
enum class Site(val label: String, val login: String, val domains: List<String>) {
    Instagram("Instagram", "https://www.instagram.com/accounts/login/", listOf("instagram.com")),
    TikTok("TikTok", "https://www.tiktok.com/login", listOf("tiktok.com")),
    Facebook("Facebook", "https://m.facebook.com/login", listOf("facebook.com")),
    X("X (Twitter)", "https://x.com/i/flow/login", listOf("x.com", "twitter.com")),
    YouTube("YouTube", "https://accounts.google.com/ServiceLogin?service=youtube&continue=https://m.youtube.com/", listOf("youtube.com", "google.com")),
}

/**
 * Sign-ins: each site's cookies, written in the cookies.txt format yt-dlp reads, kept in the app's private
 * storage. Only the cookies of that site's own domains are kept.
 */
object SignIns {
    private fun dir(c: Context) = File(c.filesDir, "signins").apply { mkdirs() }
    private fun file(c: Context, s: Site) = File(dir(c), "${s.name}.txt")

    fun signedIn(c: Context, s: Site) = file(c, s).let { it.exists() && it.length() > 0 }

    /** Saves what the browser page holds for [s] after signing in. Returns whether there was anything. */
    fun save(c: Context, s: Site): Boolean {
        val cm = CookieManager.getInstance()
        cm.flush()
        val far = System.currentTimeMillis() / 1000 + 365L * 24 * 3600
        val lines = s.domains.flatMap { d ->
            val raw = cm.getCookie("https://www.$d") ?: cm.getCookie("https://$d") ?: return@flatMap emptyList()
            raw.split(';').mapNotNull { kv ->
                val k = kv.substringBefore('=').trim()
                val v = kv.substringAfter('=', "").trim()
                if (k.isEmpty()) null else ".$d\tTRUE\t/\tTRUE\t$far\t$k\t$v"
            }
        }
        if (lines.isEmpty()) return false
        file(c, s).writeText("# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n")
        return true
    }

    fun signOut(c: Context, s: Site) {
        file(c, s).delete()
        val cm = CookieManager.getInstance()
        s.domains.forEach { d ->
            cm.getCookie("https://www.$d")?.split(';')?.forEach { kv ->
                val k = kv.substringBefore('=').trim()
                cm.setCookie("https://www.$d", "$k=; Max-Age=0; Domain=.$d; Path=/")
            }
        }
        cm.flush()
    }

    /**
     * What Grabber's browser is signed into for [url]'s site, as a cookies.txt for yt-dlp; null when it holds nothing.
     * Signing in once in the Browser is all it takes.
     */
    fun cookiesFile(c: Context, url: String): File? = runCatching {
        val host = android.net.Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.")
        if (host.isEmpty()) return null
        val domains = siteFor(url)?.domains ?: listOf(host.split('.').takeLast(2).joinToString("."))
        val cm = CookieManager.getInstance()
        val far = System.currentTimeMillis() / 1000 + 365L * 24 * 3600
        val lines = domains.flatMap { d ->
            val raw = cm.getCookie("https://www.$d") ?: cm.getCookie("https://$d") ?: return@flatMap emptyList()
            raw.split(';').mapNotNull { kv ->
                val k = kv.substringBefore('=').trim()
                val v = kv.substringAfter('=', "").trim()
                if (k.isEmpty()) null else ".$d\tTRUE\t/\tTRUE\t$far\t$k\t$v"
            }
        }
        if (lines.isEmpty()) return null
        File(c.filesDir, "work/cookies-${System.nanoTime()}.txt").apply { parentFile?.mkdirs(); writeText("# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n") }
    }.getOrNull()

    /** The site a link belongs to, if it's one you can sign in to. */
    fun siteFor(url: String): Site? {
        val host = runCatching { android.net.Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        return Site.entries.firstOrNull { s -> s.domains.any { host == it || host.endsWith(".$it") } }
            ?: if (host == "youtu.be") Site.YouTube else null
    }

    fun open(c: Context, s: Site) = c.startActivity(Intent(c, SignInActivity::class.java).putExtra("site", s.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** A plain browser page for signing in; "Done" keeps the sign-in. */
class SignInActivity : ComponentActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val site = runCatching { Site.valueOf(intent.getStringExtra("site") ?: "") }.getOrNull() ?: return finish()
        CookieManager.getInstance().setAcceptCookie(true)
        setContent {
            Column(Modifier.fillMaxSize().background(Ink.bg)) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = CARD, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sign in to ${site.label}", style = Type.title)
                        Text("Then tap Done. Grabber keeps only ${site.label}'s cookies.", style = Type.meta)
                    }
                    Button("Done", {
                        val ok = SignIns.save(this@SignInActivity, site)
                        android.widget.Toast.makeText(this@SignInActivity, if (ok) "Signed in to ${site.label}" else "Not signed in yet", android.widget.Toast.LENGTH_SHORT).show()
                        if (ok) finish()
                    }, accent = Ink.green, compact = true)
                }
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // Google (and the others) refuse sign-in inside an app's WebView by its "wv" mark: the page is
                            // given Chrome's own identity instead, as the Browser does, or the sign-in form never appears.
                            settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\d+\.\d+\s"""), "")
                            // These sign-ins run their steps (pick an account, 2-step, consent) in pop-up windows. With
                            // windows off, Android loads each in place of the page, which leaves a black screen — the same
                            // black-out the Browser fixed. So windows are on, and each pop-up is sent back into this WebView.
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            // White while a page is blank or still painting, not the app's background behind it — so a slow
                            // or empty sign-in page reads as loading rather than a broken black screen.
                            setBackgroundColor(android.graphics.Color.WHITE)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val u = request.url
                                    if (u.scheme != "http" && u.scheme != "https") return true   // an app link (intent:, market:) has nowhere to go here
                                    view.loadUrl(u.toString())
                                    return true
                                }
                                // The page engine dying shouldn't take the sign-in screen with it.
                                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                                    runCatching { (view.parent as? android.view.ViewGroup)?.removeView(view); view.destroy() }
                                    return true
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                // A sign-in pop-up: load its destination in this same WebView instead of opening a window.
                                override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                                    val relay = WebView(view.context).apply {
                                        settings.javaScriptEnabled = true
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                                                view.loadUrl(request.url.toString())
                                                runCatching { destroy() }
                                                return true
                                            }
                                        }
                                    }
                                    transport.webView = relay
                                    resultMsg.sendToTarget()
                                    return true
                                }
                            }
                            loadUrl(site.login)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onRelease = { runCatching { it.destroy() } },
                )
            }
        }
    }
}
