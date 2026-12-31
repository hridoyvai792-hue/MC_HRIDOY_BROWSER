package com.mchridoy.browser

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.webkit.WebView
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class ExtensionInfo(
    val id: String,
    val name: String,
    val folder: File,
    val popupPath: String?
)

class ExtensionManager(private val context: Context) {

    private val extDir = File(context.filesDir, "extensions").apply { mkdirs() }

    fun importExtension(uri: Uri, fileName: String): Boolean {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return false
            val lowerName = fileName.lowercase()

            if (lowerName.endsWith(".zip") || lowerName.endsWith(".crx")) {
                val folderName = fileName.substringBeforeLast(".")
                val targetDir = File(extDir, folderName).apply { mkdirs() }

                val streamBytes = inputStream.readBytes()
                inputStream.close()
                val zipStartIndex = findZipStartIndex(streamBytes)
                val cleanStream = streamBytes.copyOfRange(zipStartIndex, streamBytes.size).inputStream()

                ZipInputStream(cleanStream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(targetDir, entry.name)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                zis.copyTo(fos)
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                true
            } else {
                val folderName = fileName.substringBeforeLast(".")
                val singleExtDir = File(extDir, folderName).apply { mkdirs() }
                val outFile = File(singleExtDir, fileName)
                FileOutputStream(outFile).use { fos ->
                    inputStream.copyTo(fos)
                }
                inputStream.close()
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun findZipStartIndex(bytes: ByteArray): Int {
        for (i in 0 until bytes.size - 4) {
            if (bytes[i] == 0x50.toByte() &&
                bytes[i + 1] == 0x4B.toByte() &&
                bytes[i + 2] == 0x03.toByte() &&
                bytes[i + 3] == 0x04.toByte()
            ) {
                return i
            }
        }
        return 0
    }

    fun getInstalledExtensions(): List<ExtensionInfo> {
        val list = mutableListOf<ExtensionInfo>()
        val folders = extDir.listFiles()?.filter { it.isDirectory } ?: return list

        for (folder in folders) {
            val manifestFile = File(folder, "manifest.json")
            var name = folder.name
            var popupPath: String? = null

            if (manifestFile.exists()) {
                try {
                    val json = JSONObject(manifestFile.readText())
                    name = json.optString("name", folder.name)
                    popupPath = json.optJSONObject("action")?.optString("default_popup")
                        ?: json.optJSONObject("browser_action")?.optString("default_popup")
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            if (popupPath.isNullOrEmpty()) {
                val defaultPopup = File(folder, "popup/popup.html")
                if (defaultPopup.exists()) popupPath = "popup/popup.html"
            }

            list.add(ExtensionInfo(folder.name, name, folder, popupPath))
        }
        return list
    }

    fun injectExtensions(webView: WebView, url: String?) {
        injectJs(webView, getChromePolyfillJs())

        val folders = extDir.listFiles()?.filter { it.isDirectory } ?: return
        for (folder in folders) {
            val manifestFile = File(folder, "manifest.json")
            if (manifestFile.exists()) {
                injectFromManifest(webView, folder, manifestFile)
            } else {
                folder.walkTopDown().filter { it.isFile }.forEach { file ->
                    when (file.extension.lowercase()) {
                        "css" -> injectCss(webView, file.readText())
                        "js" -> injectJs(webView, file.readText())
                    }
                }
            }
        }
    }

    private fun injectFromManifest(webView: WebView, folder: File, manifestFile: File) {
        try {
            val json = JSONObject(manifestFile.readText())
            val contentScripts = json.optJSONArray("content_scripts") ?: return

            for (i in 0 until contentScripts.length()) {
                val scriptObj = contentScripts.getJSONObject(i)

                val cssArray = scriptObj.optJSONArray("css")
                if (cssArray != null) {
                    for (j in 0 until cssArray.length()) {
                        val cssFile = File(folder, cssArray.getString(j))
                        if (cssFile.exists()) injectCss(webView, cssFile.readText())
                    }
                }

                val jsArray = scriptObj.optJSONArray("js")
                if (jsArray != null) {
                    for (j in 0 until jsArray.length()) {
                        val jsFile = File(folder, jsArray.getString(j))
                        if (jsFile.exists()) injectJs(webView, jsFile.readText())
                    }
                }
            }

            val injectorFile = File(folder, "core/injector.js")
            if (injectorFile.exists()) {
                injectJs(webView, injectorFile.readText())
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun getChromePolyfillJs(): String {
        val sb = StringBuilder()
        sb.append("if (typeof window.chrome === 'undefined') { window.chrome = {}; }")
        sb.append("if (!window.chrome.storage) { window.chrome.storage = { local: {")
        sb.append("get: function(keys, callback) { var result = {}; try {")
        sb.append("var saved = JSON.parse(localStorage.getItem('__ext_storage__') || '{}');")
        sb.append("if (Array.isArray(keys)) { keys.forEach(function(k) { result[k] = saved[k]; }); }")
        sb.append("else if (typeof keys === 'string') { result[keys] = saved[keys]; }")
        sb.append("else if (typeof keys === 'object' && keys !== null) { Object.keys(keys).forEach(function(k) { result[k] = saved[k] !== undefined ? saved[k] : keys[k]; }); }")
        sb.append("else { result = saved; } } catch(e) {}")
        sb.append("if (callback) callback(result); return Promise.resolve(result); },")
        sb.append("set: function(items, callback) { try {")
        sb.append("var saved = JSON.parse(localStorage.getItem('__ext_storage__') || '{}');")
        sb.append("Object.assign(saved, items); localStorage.setItem('__ext_storage__', JSON.stringify(saved));")
        sb.append("} catch(e) {} if (callback) callback(); return Promise.resolve(); } } }; }")
        sb.append("if (!window.chrome.runtime) { window.chrome.runtime = {")
        sb.append("getURL: function(path) { return path; },")
        sb.append("sendMessage: function(msg, cb) { if(cb) cb({}); },")
        sb.append("onMessage: { addListener: function(fn) {} } }; }")
        return sb.toString()
    }

    private fun injectCss(webView: WebView, cssCode: String) {
        val encoded = Base64.encodeToString(cssCode.toByteArray(), Base64.NO_WRAP)
        val js = "(function(){var s=document.createElement('style');s.type='text/css';s.innerHTML=atob('$encoded');document.head.appendChild(s);})();"
        webView.evaluateJavascript(js, null)
    }

    private fun injectJs(webView: WebView, jsCode: String) {
        val safeJs = "(function(){try{\n$jsCode\n}catch(e){console.error('Extension Error:',e);}})();"
        webView.evaluateJavascript(safeJs, null)
    }

    fun deleteExtension(id: String): Boolean {
        val folder = File(extDir, id)
        return if (folder.exists()) folder.deleteRecursively() else false
    }
}
