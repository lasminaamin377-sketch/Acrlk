package com.acor.audio

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout

/** Pembungkus WebView ke Patchbay 8x8 (:8899) dan Router + Monitor (:8898). */
class LinkActivity : Activity() {
    private lateinit var web: WebView
    private var url = ""
    private var tries = 0
    private val h = Handler(Looper.getMainLooper())

    private fun pesan(): String = """
        <html><body style="background:#0f1115;color:#eee;font-family:sans-serif;padding:20px">
        <h3 style="color:#00e676">Server internal belum siap</h3>
        <p>Pastikan akses root (Magisk) untuk ACORLINK sudah diizinkan, lalu coba lagi.</p>
        <button style="width:100%;padding:14px;border:0;border-radius:6px;background:#00e676;font-weight:bold"
          onclick="location.href='$url'">COBA LAGI</button>
        </body></html>
    """.trimIndent()

    private fun muat(port: Int) {
        url = "http://127.0.0.1:$port/"
        tries = 0
        web.loadUrl(url)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Membuka halaman = pengguna ingin ACORLINK menyala; ingat pilihannya.
        LinkService.setEnabled(this, true)

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setCookie("http://127.0.0.1", "${LinkAuth.COOKIE}=${LinkAuth.token}; Path=/")
        cm.flush()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.parseColor("#0f1115"))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        val b1 = Button(this)
        b1.text = "PATCHBAY :${LinkPorts.PATCHBAY}"
        b1.setOnClickListener { muat(LinkPorts.PATCHBAY) }
        val b2 = Button(this)
        b2.text = "ROUTER :${LinkPorts.ROUTER}"
        b2.setOnClickListener { muat(LinkPorts.ROUTER) }
        bar.addView(b1, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(b2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, u: String?) { tries = 0 }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    if (tries < 8) {
                        tries++
                        h.postDelayed({ web.loadUrl(url) }, 800)
                    } else {
                        view?.loadDataWithBaseURL(null, pesan(), "text/html", "utf-8", null)
                    }
                }
            }
        }
        web.webChromeClient = WebChromeClient()

        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        muat(if (intent?.getIntExtra(EXTRA_PORT, 0) == LinkPorts.ROUTER) LinkPorts.ROUTER else LinkPorts.PATCHBAY)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PORT = "acorlink.port"
        fun open(a: Activity, port: Int) = a.startActivity(Intent(a, LinkActivity::class.java).putExtra(EXTRA_PORT, port))
    }
}
