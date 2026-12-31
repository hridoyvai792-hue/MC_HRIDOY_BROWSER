package com.mchridoy.browser

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File

object ExtensionPopupDialog {

    fun show(
        context: Context,
        extension: ExtensionInfo,
        extensionManager: ExtensionManager
    ) {
        val popupFilePath = extension.popupPath ?: return
        val popupFile = File(extension.folder, popupFilePath)
        if (!popupFile.exists()) return

        val dialog = Dialog(context)
        val webView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            setBackgroundColor(Color.parseColor("#121212"))

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.evaluateJavascript(extensionManager.getChromePolyfillJs(), null)
                }
            }

            loadUrl("file://${popupFile.absolutePath}")
        }

        dialog.setContentView(webView)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (context.resources.displayMetrics.widthPixels * 0.9).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        dialog.show()
    }
}
