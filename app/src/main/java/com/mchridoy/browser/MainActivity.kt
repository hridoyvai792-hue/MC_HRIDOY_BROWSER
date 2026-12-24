package com.mchridoy.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class MainActivity : AppCompatActivity() {

    private data class PaneHolder(
        val id: Int,
        val root: View,
        val webView: WebView,
        val progress: ProgressBar,
        val btnPin: TextView,
        val btnExpand: TextView,
        val btnMic: Button,
        var isPinned: Boolean = false,
        var isMicOn: Boolean = true
    )

    private val panes = mutableListOf<PaneHolder>()
    private var expandedPaneId: Int? = null
    private var autoSync = true
    private var speakerOn = false
    private lateinit var rowTop: LinearLayout
    private lateinit var rowBottom: LinearLayout
    private lateinit var txtSubtitle: TextView

    companion object {
        private const val HOME_URL = "https://www.messenger.com/"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Safari/537.36"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rowTop = findViewById(R.id.rowTop)
        rowBottom = findViewById(R.id.rowBottom)
        txtSubtitle = findViewById(R.id.txtSubtitle)

        requestMediaPermissions()

        val paneViewIds = listOf(R.id.pane1, R.id.pane2, R.id.pane3, R.id.pane4)
        val multiProfileSupported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        paneViewIds.forEachIndexed { index, includeId ->
            val root = findViewById<View>(includeId)
            val id = index + 1
            val holder = setupPane(id, root, multiProfileSupported)
            panes.add(holder)
        }

        val btnRefreshAll: TextView = findViewById(R.id.btnRefreshAll)
        val btnAutoSync: Button = findViewById(R.id.btnAutoSync)
        val btnSpeaker: Button = findViewById(R.id.btnSpeaker)
        val btnSettings: Button = findViewById(R.id.btnSettings)
        val btnCallAll: Button = findViewById(R.id.btnCallAll)
        val btnEndAll: Button = findViewById(R.id.btnEndAll)
        val btnMode: TextView = findViewById(R.id.btnMode)

        txtSubtitle.text = if (multiProfileSupported) {
            "SYNC ACTIVE • 4 PROFILES"
        } else {
            "4 PANELS • SHARED PROFILE"
        }

        btnRefreshAll.setOnClickListener {
            panes.forEach { it.webView.reload() }
        }

        btnMode.setOnClickListener {
            if (expandedPaneId != null) {
                toggleExpand(expandedPaneId!!)
            } else {
                Toast.makeText(this, "4X Grid Active", Toast.LENGTH_SHORT).show()
            }
        }

        btnAutoSync.setOnClickListener {
            autoSync = !autoSync
            btnAutoSync.text = if (autoSync) "AUTO SYNC" else "SYNC OFF"
            val state = if (autoSync) "SYNC ACTIVE" else "SYNC PAUSED"
            txtSubtitle.text = "$state • 4 PROFILES"
        }

        btnSpeaker.setOnClickListener {
            speakerOn = !speakerOn
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speakerOn
            btnSpeaker.text = if (speakerOn) "SPEAKER ON" else "SPEAKER"
        }

        btnSettings.setOnClickListener {
            showSettingsDialog()
        }

        btnCallAll.setOnClickListener {
            panes.forEach { triggerCall(it.webView) }
        }

        btnEndAll.setOnClickListener {
            panes.forEach { triggerEndCall(it.webView) }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val exp = expandedPaneId
                if (exp != null) {
                    val p = panes.find { it.id == exp }
                    if (p != null && p.webView.canGoBack()) {
                        p.webView.goBack()
                    } else {
                        toggleExpand(exp)
                    }
                } else {
                    finish()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPane(id: Int, root: View, multiProfile: Boolean): PaneHolder {
        val badge: TextView = root.findViewById(R.id.paneIdBadge)
        val btnPin: TextView = root.findViewById(R.id.btnPin)
        val btnReload: TextView = root.findViewById(R.id.btnReload)
        val btnExpand: TextView = root.findViewById(R.id.btnExpand)
        val btnMenu: TextView = root.findViewById(R.id.btnMenu)
        val progress: ProgressBar = root.findViewById(R.id.paneProgress)
        val webView: WebView = root.findViewById(R.id.paneWebView)
        val btnCall: Button = root.findViewById(R.id.btnCall)
        val btnMic: Button = root.findViewById(R.id.btnMic)

        badge.text = "ID $id"

        if (multiProfile) {
            try {
                WebViewCompat.setProfile(webView, "profile_$id")
            } catch (_: Exception) {
            }
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = DESKTOP_UA
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean = false
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress < 100) {
                    progress.visibility = View.VISIBLE
                    progress.progress = newProgress
                } else {
                    progress.visibility = View.GONE
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    request?.grant(request.resources)
                }
            }
        }

        val holder = PaneHolder(id, root, webView, progress, btnPin, btnExpand, btnMic)

        btnPin.setOnClickListener {
            holder.isPinned = !holder.isPinned
            btnPin.alpha = if (holder.isPinned) 1.0f else 0.45f
        }
        btnPin.alpha = 0.45f

        btnReload.setOnClickListener { webView.reload() }
        btnExpand.setOnClickListener { toggleExpand(id) }

        btnMenu.setOnClickListener { v ->
            val popup = PopupMenu(this, v)
            popup.menu.add("Reload Messenger")
            popup.menu.add("Go Back")
            popup.menu.add("Open Fullscreen")
            popup.menu.add("Clear Site Data")
            popup.setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "Reload Messenger" -> webView.loadUrl(HOME_URL)
                    "Go Back" -> if (webView.canGoBack()) webView.goBack()
                    "Open Fullscreen" -> toggleExpand(id)
                    "Clear Site Data" -> {
                        webView.clearCache(true)
                        WebStorage.getInstance().deleteAllData()
                        webView.loadUrl(HOME_URL)
                    }
                }
                true
            }
            popup.show()
        }

        btnCall.setOnClickListener { triggerCall(webView) }
        btnMic.setOnClickListener {
            holder.isMicOn = !holder.isMicOn
            btnMic.text = if (holder.isMicOn) "MIC ON" else "MIC OFF"
            toggleMute(webView)
        }

        webView.loadUrl(HOME_URL)
        return holder
    }

    private fun toggleExpand(id: Int) {
        if (expandedPaneId == id) {
            expandedPaneId = null
            rowTop.visibility = View.VISIBLE
            rowBottom.visibility = View.VISIBLE
            panes.forEach {
                it.root.visibility = View.VISIBLE
                it.btnExpand.text = "⤢"
            }
        } else {
            expandedPaneId = id
            val showTop = (id == 1 || id == 2)
            rowTop.visibility = if (showTop) View.VISIBLE else View.GONE
            rowBottom.visibility = if (showTop) View.GONE else View.VISIBLE
            panes.forEach {
                it.root.visibility = if (it.id == id) View.VISIBLE else View.GONE
                it.btnExpand.text = if (it.id == id) "↙" else "⤢"
            }
        }
    }

    private fun triggerCall(webView: WebView) {
        val js = """
            (function(){
              const btn = document.querySelector('[aria-label*="Start a voice call"], [aria-label*="Voice call"], [aria-label*="Audio call"]');
              if (btn) btn.click();
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun toggleMute(webView: WebView) {
        val js = """
            (function(){
              const btn = document.querySelector('[aria-label*="Mute"], [aria-label*="Unmute"], [aria-label*="microphone"]');
              if (btn) btn.click();
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun triggerEndCall(webView: WebView) {
        val js = """
            (function(){
              const btn = document.querySelector('[aria-label*="End call"], [aria-label*="Leave call"], [aria-label*="Hang up"]');
              if (btn) btn.click();
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun showSettingsDialog() {
        val items = arrayOf("Reload All 4 Panels", "Open Messenger Home in All", "Show All 4 Panels (4X)")
        AlertDialog.Builder(this)
            .setTitle("MC HRIDOY BROWSER")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> panes.forEach { it.webView.reload() }
                    1 -> panes.forEach { it.webView.loadUrl(HOME_URL) }
                    2 -> expandedPaneId?.let { toggleExpand(it) }
                }
            }
            .show()
    }

    private fun requestMediaPermissions() {
        val perms = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }
}
