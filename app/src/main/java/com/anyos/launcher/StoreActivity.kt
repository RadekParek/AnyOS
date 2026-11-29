package com.anyos.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The AnyOS game store.
 *
 * Shows APKPorts (console/PC games ported to Android) inside the app — no
 * external browser is ever opened. Every download is fetched by AnyOS itself,
 * saved into the app's own folder and inserted straight into the game library,
 * so a tap on a store entry ends with a playable tile on the home screen.
 */
class StoreActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var titleView: TextView
    private lateinit var pageBar: ProgressBar
    private lateinit var overlay: FrameLayout
    private lateinit var downloadBar: ProgressBar
    private lateinit var downloadText: TextView

    private lateinit var store: LibraryStore
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LibraryStore(this)

        val root = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        col.addView(buildToolbar())

        pageBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Palette.PS5_BLUE)
        }
        col.addView(
            pageBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(3))
        )

        web = WebView(this)
        configureWebView()
        col.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        overlay = buildDownloadOverlay()
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        val start = intent?.getStringExtra(EXTRA_URL)
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: HOME_URL
        web.loadUrl(start)
    }

    // ------------------------------------------------------------- chrome

    private fun buildToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(8), dpi(8), dpi(8), dpi(8))
            setBackgroundColor(withAlpha(Palette.BG, 235))
        }

        bar.addView(toolbarButton("‹") { if (web.canGoBack()) web.goBack() })

        titleView = text("Game Store", 15f, Color.WHITE, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dpi(10), 0, dpi(10), 0)
        }
        bar.addView(
            titleView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        bar.addView(toolbarButton("⟳") { web.reload() })
        bar.addView(toolbarButton("⌂") { web.loadUrl(HOME_URL) })
        bar.addView(toolbarButton("✕") { finish() })
        return bar
    }

    private fun toolbarButton(label: String, action: () -> Unit): TextView =
        text(label, 17f, Palette.TEXT, true).apply {
            gravity = Gravity.CENTER
            background = rounded(Palette.GLASS_SOFT, 999, Palette.STROKE, 1f)
            val size = dpi(38)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                leftMargin = dpi(4)
                rightMargin = dpi(4)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun configureWebView() {
        web.setBackgroundColor(Palette.BG)
        CookieManager.getInstance().setAcceptCookie(true)
        val settings = web.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.allowFileAccess = false
        settings.allowContentAccess = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.userAgentString = settings.userAgentString + " AnyOS/1.0"

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                val target = url ?: return true
                return when {
                    target.startsWith("http://") || target.startsWith("https://") -> false
                    target.startsWith("intent:") -> {
                        runCatching { startActivity(Intent.parseUri(target, 0)) }
                        true
                    }
                    else -> true
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                titleView.text = view?.title?.takeIf { it.isNotBlank() } ?: "Game Store"
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageBar.progress = newProgress
                pageBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
        }

        web.setDownloadListener(
            DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                startDownload(url, userAgent, contentDisposition, mimeType)
            }
        )
    }

    // ------------------------------------------------------------- downloads

    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            Toast.makeText(this, "This link cannot be downloaded inside the app", Toast.LENGTH_SHORT).show()
            return
        }
        showDownloadOverlay("Preparing download…", 0)
        io.execute {
            var connection: HttpURLConnection? = null
            try {
                val dir = (getExternalFilesDir("store") ?: File(filesDir, "store")).apply { mkdirs() }
                var current = URL(url)
                var redirects = 0
                while (redirects < 8) {
                    val candidate = (current.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 20_000
                        readTimeout = 30_000
                        setRequestProperty("Accept", "*/*")
                        userAgent?.let { setRequestProperty("User-Agent", it) }
                    }
                    val code = candidate.responseCode
                    if (code in 300..399) {
                        val location = candidate.getHeaderField("Location")
                        candidate.disconnect()
                        if (location.isNullOrBlank()) {
                            connection = candidate
                            break
                        }
                        current = URL(current, location)
                        redirects++
                        continue
                    }
                    connection = candidate
                    break
                }

                val conn = connection ?: throw IllegalStateException("No connection")
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode}")
                }

                val fileName = resolveFileName(conn, url, contentDisposition)
                val target = File(dir, fileName)
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var copied = 0L
                        var lastPercent = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0L) {
                                val percent = ((copied * 100L) / total).toInt()
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    postProgress("Downloading $fileName  $percent%", percent, false)
                                }
                            } else {
                                postProgress(
                                    "Downloading $fileName  ${Catalog.formatSize(copied)}",
                                    0,
                                    true
                                )
                            }
                        }
                    }
                }

                val game = store.importLocalFile(target, platformHint = "apk")
                runOnUiThread {
                    hideDownloadOverlay()
                    val message = if (game != null) {
                        "${game.title} added to your library"
                    } else {
                        "Downloaded $fileName but it could not be read"
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    hideDownloadOverlay()
                    Toast.makeText(
                        this,
                        "Download failed: ${t.message ?: "network error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun resolveFileName(
        conn: HttpURLConnection,
        url: String,
        contentDisposition: String?
    ): String {
        val disposition = contentDisposition ?: conn.getHeaderField("Content-Disposition")
        val fromHeader = disposition?.let { value ->
            Regex("filename\\*?=(?:UTF-8''|\"?)([^\";]+)", RegexOption.IGNORE_CASE)
                .find(value)
                ?.groupValues
                ?.getOrNull(1)
        }
        val raw = fromHeader?.trim()?.trim('"')?.let { Uri.decode(it) }
            ?: Uri.parse(url).lastPathSegment?.substringBefore('?')
            ?: "game.apk"
        var name = raw.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
        if (name.isEmpty()) name = "game.apk"
        if (!name.contains('.')) name = "$name.apk"
        val lower = name.lowercase()
        if (!lower.endsWith(".apk") && !lower.endsWith(".xapk") && !lower.endsWith(".apks")) {
            name = "$name.apk"
        }
        return name
    }

    private fun buildDownloadOverlay(): FrameLayout {
        val frame = FrameLayout(this).apply {
            setBackgroundColor(withAlpha(Color.BLACK, 170))
            visibility = View.GONE
            isClickable = true
        }
        val card = glassCard(radiusDp = 22, padDp = 20).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        downloadText = text("Downloading…", 13f, Color.WHITE, true)
        downloadBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(Palette.PS5_BLUE)
        }
        card.addView(downloadText)
        card.addView(
            downloadBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(6)).apply {
                topMargin = dpi(12)
            }
        )
        frame.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                leftMargin = dpi(28)
                rightMargin = dpi(28)
                width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        )
        return frame
    }

    private fun showDownloadOverlay(message: String, percent: Int) {
        runOnUiThread {
            downloadText.text = message
            downloadBar.isIndeterminate = percent <= 0
            if (percent > 0) downloadBar.progress = percent
            overlay.visibility = View.VISIBLE
        }
    }

    private fun postProgress(message: String, percent: Int, indeterminate: Boolean) {
        runOnUiThread {
            downloadText.text = message
            downloadBar.isIndeterminate = indeterminate
            if (!indeterminate) downloadBar.progress = percent.coerceIn(0, 100)
        }
    }

    private fun hideDownloadOverlay() {
        overlay.visibility = View.GONE
    }

    override fun onBackPressed() {
        if (this::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        io.shutdownNow()
        if (this::web.isInitialized) {
            runCatching {
                web.stopLoading()
                web.destroy()
            }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "extra_url"
        private const val HOME_URL = "https://apkports.com/games?sort=popular"
    }
}
