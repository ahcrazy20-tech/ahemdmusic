package com.ahmedsoliman.asmusic.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ahmedsoliman.asmusic.AsMusicApp

/**
 * Port of WebBrowser.swift: an in-app browser that watches every request the page
 * makes and offers to save anything that smells like audio — plus a "Grab audio"
 * button that reads <audio>/<video> sources out of the DOM, exactly like the iOS
 * `grabAudio()` JavaScript.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(app: AsMusicApp) {
    var address by remember { mutableStateOf("https://www.youtube.com") }
    var loading by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<String, String>?>(null) } // url, suggested name
    var webView by remember { mutableStateOf<WebView?>(null) }

    val audioExt = listOf(".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac", ".webm")

    fun looksLikeAudio(url: String): Boolean {
        val u = url.lowercase().substringBefore('?')
        return audioExt.any { u.endsWith(it) } || url.contains("mime=audio") || url.contains("audio%2F")
    }

    fun suggestName(url: String): String {
        val last = url.substringBefore('?').substringAfterLast('/')
        val stem = java.net.URLDecoder.decode(last.substringBeforeLast('.'), "UTF-8")
        return stem.ifBlank { "Web track" }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = { webView?.let { if (it.canGoBack()) it.goBack() } }) {
                Icon(AsIcons.Back, contentDescription = "Back")
            }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                singleLine = true,
                label = { Text("Address or search") },
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                val s = address.trim()
                val url = when {
                    s.startsWith("http://") || s.startsWith("https://") -> s
                    s.contains('.') && !s.contains(' ') -> "https://$s"
                    else -> "https://www.google.com/search?q=" + java.net.URLEncoder.encode(s, "UTF-8")
                }
                address = url
                webView?.loadUrl(url)
            }) { Icon(AsIcons.Search, contentDescription = "Go") }
            IconButton(onClick = {
                // grabAudio(): ask the page itself for its media sources.
                webView?.evaluateJavascript(
                    """
                    (function(){
                      var els = document.querySelectorAll('audio, video, source');
                      for (var i=0;i<els.length;i++){
                        var s = els[i].currentSrc || els[i].src;
                        if (s && s.indexOf('blob:')!==0) return s;
                      }
                      var a = document.querySelectorAll('a[href]');
                      for (var j=0;j<a.length;j++){
                        var h = a[j].href.toLowerCase();
                        if (h.match(/\.(mp3|m4a|aac|ogg|opus|wav|flac)(\?|$)/)) return a[j].href;
                      }
                      return '';
                    })();
                    """.trimIndent()
                ) { value ->
                    val url = value.trim('"', ' ').replace("\\/", "/")
                    if (url.isNotBlank() && url != "null") pending = url to suggestName(url)
                }
            }) { Icon(AsIcons.Download, contentDescription = "Grab audio") }
        }

        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.userAgentString = com.ahmedsoliman.asmusic.core.Net.MOBILE_UA
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            loading = true
                            url?.let { address = it }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            loading = false
                        }

                        // Every sub-request passes through here — this is the sniffer.
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): android.webkit.WebResourceResponse? {
                            val u = request?.url?.toString().orEmpty()
                            if (u.isNotBlank() && looksLikeAudio(u) && pending == null) {
                                view?.post { pending = u to suggestName(u) }
                            }
                            return null
                        }
                    }

                    setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                        if (mimeType.startsWith("audio") || looksLikeAudio(url) ||
                            contentDisposition.contains(".mp3", true)
                        ) {
                            pending = url to suggestName(url)
                        }
                    }

                    webView = this
                    loadUrl(address)
                }
            }
        )
    }

    pending?.let { (url, name) ->
        var fileName by remember(url) { mutableStateOf(name) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Save this audio?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        url.take(120),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text("Save as") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    app.downloads.enqueueDirect(url, fileName, address)
                    pending = null
                }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}
