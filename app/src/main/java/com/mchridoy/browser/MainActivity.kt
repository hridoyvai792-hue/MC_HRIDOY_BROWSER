package com.mchridoy.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private data class PaneHolder(
        val id: Int,
        val root: View,
        val webView: WebView,
        val progress: ProgressBar,
        val btnExpand: TextView,
        val btnCall: Button,
        val btnMic: Button,
        var isMicOn: Boolean = true
    )

    private lateinit var prefs: SharedPreferences
    private lateinit var extensionManager: ExtensionManager
    private val panes = mutableListOf<PaneHolder>()
    private val handler = Handler(Looper.getMainLooper())

    private var expandedPaneId: Int? = null
    private var autoSync = true
    private var speakerOn = false
    private var multiProfileSupported = false

    private lateinit var rowTop: LinearLayout
    private lateinit var rowBottom: LinearLayout
    private lateinit var txtSubtitle: TextView
    private lateinit var bgPhoto: ImageView
    private lateinit var btnAutoSync: Button
    private lateinit var btnSpeaker: Button
    private lateinit var btnSettings: Button
    private lateinit var btnCallAll: Button
    private lateinit var btnEndAll: Button

    private val pickExtensionLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            val fileName = getFileName(it) ?: "extension_${System.currentTimeMillis()}.zip"
            val success = extensionManager.importExtension(it, fileName)
            if (success) {
                Toast.makeText(this, "Extension Added: $fileName", Toast.LENGTH_SHORT).show()
                panes.forEach { pane -> pane.webView.reload() }
            } else {
                Toast.makeText(this, "Failed to add extension", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "mc_hridoy_prefs"
        private const val DEFAULT_URL = "https://www.messenger.com/"
        private const val DEFAULT_BG_URL = "https://i.postimg.cc/Kc0KgKVV/IMG-20261224-WA0056.jpg"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Safari/537.36"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        extensionManager = ExtensionManager(this)

        applyGradientText(findViewById(R.id.txtTitle))

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        rowTop = findViewById(R.id.rowTop)
        rowBottom = findViewById(R.id.rowBottom)
        txtSubtitle = findViewById(R.id.txtSubtitle)
        bgPhoto = findViewById(R.id.bgPhoto)

        btnAutoSync = findViewById(R.id.btnAutoSync)
        btnSpeaker = findViewById(R.id.btnSpeaker)
        btnSettings = findViewById(R.id.btnSettings)
        btnCallAll = findViewById(R.id.btnCallAll)
        btnEndAll = findViewById(R.id.btnEndAll)

        applyKeepScreenOn(prefs.getBoolean("keep_on", true))
        loadBackgroundPhoto(prefs.getString("bg_url", DEFAULT_BG_URL) ?: DEFAULT_BG_URL)
        requestMediaPermissions()

        multiProfileSupported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        val paneIds = listOf(R.id.pane1, R.id.pane2, R.id.pane3, R.id.pane4)
        paneIds.forEachIndexed { index, includeId ->
            val root = findViewById<View>(includeId)
            panes.add(setupPane(index + 1, root))
        }

        val btnRefreshAll = findViewById<TextView>(R.id.btnRefreshAll)
        btnRefreshAll.setOnClickListener {
            panes.forEach { it.webView.reload() }
        }
        btnRefreshAll.setOnLongClickListener {
            showExtensionsMenu()
            true
        }

        val btnMode = findViewById<View>(R.id.btnMode)
        btnMode.setOnClickListener {
            expandedPaneId?.let { toggleExpand(it) }
                ?: showExtensionsMenu()
        }

        btnAutoSync.setOnClickListener {
            autoSync = !autoSync
            applyLanguage()
        }

        btnSpeaker.setOnClickListener {
            speakerOn = !speakerOn
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speakerOn
            applyLanguage()
        }

        btnSettings.setOnClickListener { showSettingsSheet() }

        btnCallAll.setOnClickListener {
            val delayMs = ((prefs.getFloat("stagger_delay", 0.5f)) * 1000f).toLong().coerceAtLeast(0L)
            panes.forEachIndexed { idx, pane ->
                handler.postDelayed({ triggerCall(pane.webView) }, idx * delayMs)
            }
        }

        btnEndAll.setOnClickListener {
            panes.forEach { triggerEndCall(it.webView) }
        }

        applyLanguage()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val exp = expandedPaneId
                if (exp != null) {
                    val p = panes.find { it.id == exp }
                    if (p != null && p.webView.canGoBack()) p.webView.goBack()
                    else toggleExpand(exp)
                } else {
                    finish()
                }
            }
        })
    }

    private fun getFileName(uri: Uri): String? {
        var name: String? = null
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIndex != -1) {
                name = cursor.getString(nameIndex)
            }
        }
        return name
    }

    private fun showExtensionsMenu() {
        val extensions = extensionManager.getInstalledExtensions()
        val items = extensions.map { "🧩 ${it.name}" }.toMutableList()
        items.add("➕ Add New Extension (.zip / .crx / .js / .css)")

        AlertDialog.Builder(this)
            .setTitle("Extensions Manager")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == extensions.size) {
                    pickExtensionLauncher.launch(arrayOf("*/*"))
                } else {
                    val selected = extensions[which]
                    val options = arrayOf(
                        "📂 Open Popup",
                        "🗑️ Delete Extension",
                        "Cancel"
                    )
                    AlertDialog.Builder(this)
                        .setTitle(selected.name)
                        .setItems(options) { _, optIndex ->
                            when (optIndex) {
                                0 -> {
                                    if (selected.popupPath != null) {
                                        ExtensionPopupDialog.show(this, selected, extensionManager)
                                    } else {
                                        Toast.makeText(this, "No popup UI for this extension", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                1 -> {
                                    val deleted = extensionManager.deleteExtension(selected.id)
                                    if (deleted) {
                                        Toast.makeText(this, "Deleted: ${selected.name}", Toast.LENGTH_SHORT).show()
                                        panes.forEach { it.webView.reload() }
                                    } else {
                                        Toast.makeText(this, "Failed to delete", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                        .show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPane(id: Int, root: View): PaneHolder {
        val badge: TextView = root.findViewById(R.id.paneIdBadge)
        val btnReload: TextView = root.findViewById(R.id.btnReload)
        val btnExpand: TextView = root.findViewById(R.id.btnExpand)
        val progress: ProgressBar = root.findViewById(R.id.paneProgress)
        val webView: WebView = root.findViewById(R.id.paneWebView)
        val btnCall: Button = root.findViewById(R.id.btnCall)
        val btnMic: Button = root.findViewById(R.id.btnMic)

        badge.text = "ID $id"
        val animRes = when (id) {
            1 -> R.drawable.anim_card_id1
            2 -> R.drawable.anim_card_id2
            3 -> R.drawable.anim_card_id3
            else -> R.drawable.anim_card_id4
        }
        root.setBackgroundResource(animRes)
        root.post {
            (root.background as? android.graphics.drawable.AnimationDrawable)?.start()
        }

        if (multiProfileSupported) {
            try {
                val profileName = "profile_$id"
                val profile = ProfileStore.getInstance().getOrCreateProfile(profileName)
                WebViewCompat.setProfile(webView, profileName)
                profile.cookieManager.setAcceptCookie(true)
                profile.cookieManager.setAcceptThirdPartyCookies(webView, true)
            } catch (_: Exception) {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
            }
        } else {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        }

        applyWebSettings(webView, prefs.getBoolean("desktop_mode", true))

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean = false

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.let {
                    extensionManager.injectExtensions(it, url)
                }
            }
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

        val holder = PaneHolder(id, root, webView, progress, btnExpand, btnCall, btnMic)
        btnReload.setOnClickListener { webView.reload() }
        btnExpand.setOnClickListener { toggleExpand(id) }
        btnCall.setOnClickListener { triggerCall(webView) }
        btnMic.setOnClickListener {
            holder.isMicOn = !holder.isMicOn
            updateMicButton(holder)
            toggleMute(webView)
        }

        val startUrl = prefs.getString("start_url", DEFAULT_URL) ?: DEFAULT_URL
        webView.loadUrl(startUrl)
        return holder
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applyWebSettings(webView: WebView, desktopMode: Boolean) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = if (desktopMode) DESKTOP_UA else null
            useWideViewPort = desktopMode
            loadWithOverviewMode = desktopMode
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }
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
        val callType = prefs.getString("call_type", "voice") ?: "voice"
        val selector = if (callType == "video") {
            "[aria-label*='video call' i], [aria-label*='Start a video' i]"
        } else {
            "[aria-label*='voice call' i], [aria-label*='audio call' i], [aria-label*='Start a voice' i]"
        }
        val js = "(function(){const b=document.querySelector(\"$selector\");if(b)b.click();})();"
        webView.evaluateJavascript(js, null)
    }

    private fun toggleMute(webView: WebView) {
        val js = "(function(){const b=document.querySelector('[aria-label*=\"Mute\" i], [aria-label*=\"Unmute\" i], [aria-label*=\"microphone\" i]');if(b)b.click();})();"
        webView.evaluateJavascript(js, null)
    }

    private fun triggerEndCall(webView: WebView) {
        val js = "(function(){const b=document.querySelector('[aria-label*=\"End call\" i], [aria-label*=\"Leave call\" i], [aria-label*=\"Hang up\" i]');if(b)b.click();})();"
        webView.evaluateJavascript(js, null)
    }

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_settings, null)
        dialog.setContentView(view)

        val rbEn: RadioButton = view.findViewById(R.id.rbEn)
        val rbBn: RadioButton = view.findViewById(R.id.rbBn)
        val rgCallType: RadioGroup = view.findViewById(R.id.rgCallType)
        val rbVoice: RadioButton = view.findViewById(R.id.rbVoice)
        val rbVideo: RadioButton = view.findViewById(R.id.rbVideo)
        val etDelay: EditText = view.findViewById(R.id.etDelay)
        val etStartUrl: EditText = view.findViewById(R.id.etStartUrl)
        val etBgUrl: EditText = view.findViewById(R.id.etBgUrl)
        val swDesktop: SwitchCompat = view.findViewById(R.id.swDesktop)
        val swKeepOn: SwitchCompat = view.findViewById(R.id.swKeepOn)
        val txtPermStatus: TextView = view.findViewById(R.id.txtPermStatus)
        val btnReqPerms: Button = view.findViewById(R.id.btnReqPerms)
        val btnSave: Button = view.findViewById(R.id.btnSaveSettings)
        val btnClearAll: Button = view.findViewById(R.id.btnClearAll)

        val lang = prefs.getString("lang", "en") ?: "en"
        if (lang == "bn") rbBn.isChecked = true else rbEn.isChecked = true

        val callType = prefs.getString("call_type", "voice") ?: "voice"
        if (callType == "video") rbVideo.isChecked = true else rbVoice.isChecked = true

        etDelay.setText(prefs.getFloat("stagger_delay", 0.5f).toString())
        etStartUrl.setText(prefs.getString("start_url", DEFAULT_URL))
        etBgUrl.setText(prefs.getString("bg_url", DEFAULT_BG_URL))
        swDesktop.isChecked = prefs.getBoolean("desktop_mode", true)
        swKeepOn.isChecked = prefs.getBoolean("keep_on", true)

        fun refreshPermText() {
            val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val camOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            txtPermStatus.text = "Microphone: ${if (micOk) "Granted" else "Denied"}  |  Camera: ${if (camOk) "Granted" else "Denied"}"
        }
        refreshPermText()

        btnReqPerms.setOnClickListener {
            requestMediaPermissions()
            handler.postDelayed({ refreshPermText() }, 800)
        }

        btnSave.setOnClickListener {
            val newLang = if (rbBn.isChecked) "bn" else "en"
            val newCallType = if (rgCallType.checkedRadioButtonId == R.id.rbVideo) "video" else "voice"
            val newDelay = etDelay.text.toString().toFloatOrNull() ?: 0.5f
            val newUrl = etStartUrl.text.toString().trim().ifEmpty { DEFAULT_URL }
            val newBg = etBgUrl.text.toString().trim()
            val desktop = swDesktop.isChecked
            val keepOn = swKeepOn.isChecked

            prefs.edit()
                .putString("lang", newLang)
                .putString("call_type", newCallType)
                .putFloat("stagger_delay", newDelay)
                .putString("start_url", newUrl)
                .putString("bg_url", newBg)
                .putBoolean("desktop_mode", desktop)
                .putBoolean("keep_on", keepOn)
                .apply()

            applyKeepScreenOn(keepOn)
            applyLanguage()
            loadBackgroundPhoto(newBg)

            panes.forEach {
                applyWebSettings(it.webView, desktop)
                it.webView.reload()
            }
            Toast.makeText(this, "Settings Saved", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        btnClearAll.setOnClickListener {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            panes.forEach {
                it.webView.clearCache(true)
                it.webView.clearHistory()
                it.webView.loadUrl(prefs.getString("start_url", DEFAULT_URL) ?: DEFAULT_URL)
            }
            Toast.makeText(this, "All data cleared", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun updateMicButton(holder: PaneHolder) {
        val isBn = prefs.getString("lang", "en") == "bn"
        if (holder.isMicOn) {
            holder.btnMic.text = if (isBn) "মাইক চালু" else "MIC ON"
        } else {
            holder.btnMic.text = if (isBn) "মাইক বন্ধ" else "MIC OFF"
        }
    }

    private fun applyLanguage() {
        val isBn = prefs.getString("lang", "en") == "bn"
        btnAutoSync.text = if (isBn) {
            if (autoSync) "সিঙ্ক চালু" else "সিঙ্ক বন্ধ"
        } else {
            if (autoSync) "AUTO SYNC" else "SYNC OFF"
        }
        btnSpeaker.text = if (isBn) {
            if (speakerOn) "স্পিকার চালু" else "স্পিকার"
        } else {
            if (speakerOn) "SPEAKER ON" else "SPEAKER"
        }
        btnSettings.text = if (isBn) "সেটিংস" else "SETTINGS"
        btnCallAll.text = if (isBn) "সব কল" else "CALL ALL"
        btnEndAll.text = if (isBn) "সব কাটুন" else "END ALL"

        txtSubtitle.text = if (isBn) {
            if (autoSync) "সিঙ্ক চালু • ৪টি প্রোফাইল" else "সিঙ্ক বন্ধ • ৪টি প্রোফাইল"
        } else {
            if (autoSync) "SYNC ACTIVE • 4 PROFILES" else "SYNC OFF • 4 PROFILES"
        }

        panes.forEach {
            it.btnCall.text = if (isBn) "কল" else "CALL"
            updateMicButton(it)
        }
    }

    private fun applyKeepScreenOn(keepOn: Boolean) {
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun loadBackgroundPhoto(urlStr: String) {
        if (urlStr.isBlank()) return
        thread {
            try {
                val conn = URL(urlStr).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.connect()
                val bmp = BitmapFactory.decodeStream(conn.inputStream)
                runOnUiThread {
                    if (bmp != null) {
                        bgPhoto.setImageBitmap(bmp)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun requestMediaPermissions() {
        val perms = arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }

    private fun applyGradientText(tv: TextView?) {
        tv ?: return
        tv.post {
            val width = tv.paint.measureText(tv.text.toString())
            if (width <= 0f) return@post
            val shader = LinearGradient(
                0f, 0f, width, tv.textSize,
                intArrayOf(
                    Color.parseColor("#00F2FE"),
                    Color.parseColor("#00FF87"),
                    Color.parseColor("#FFE600"),
                    Color.parseColor("#E100FF")
                ),
                null,
                Shader.TileMode.CLAMP
            )
            tv.paint.shader = shader
            tv.invalidate()
        }
    }
}
