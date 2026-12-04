package de.pierelucas.openjobnet.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.pierelucas.openjobnet.api.isJobnetUrl
import de.pierelucas.openjobnet.api.plainText
import de.pierelucas.openjobnet.api.upgradeToHttps
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebContentScreen(
    url: String,
    headers: Map<String, String>,
    onLoadingChanged: (Boolean) -> Unit = {},
) {
    var failed by remember(url) { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember(url) { mutableStateOf(false) }
    // System back steps through the ad's own pages before leaving the screen.
    BackHandler(enabled = canGoBack) { webView?.goBack() }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        onRelease = { web ->
            // Free the renderer when the screen leaves; it was kept alive before.
            web.stopLoading()
            web.destroy()
            webView = null
        },
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadsImagesAutomatically = true
                settings.useWideViewPort = true
                // Overview mode collapses height:100% iframe layouts to a blank page.
                settings.loadWithOverviewMode = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webView = this
                webViewClient = object : WebViewClient() {
                    override fun doUpdateVisitedHistory(view: WebView?, historyUrl: String?, isReload: Boolean) {
                        canGoBack = view?.canGoBack() == true
                    }

                    /**
                     * mailto:, tel:, intent: links in an ad ("Bewerbung an …") failed with
                     * ERR_UNKNOWN_URL_SCHEME and replaced the ad with an error. Hand them to the system.
                     */
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url ?: return false
                        val scheme = target.scheme?.lowercase()
                        if (scheme == "https") return false
                        if (scheme == "http") {
                            // https only: reload the same address over https instead of an error page.
                            if (request.isForMainFrame) view?.loadUrl(upgradeToHttps(target.toString()))
                            return request.isForMainFrame
                        }
                        val intent = if (scheme == "intent") {
                            runCatching {
                                android.content.Intent.parseUri(target.toString(), android.content.Intent.URI_INTENT_SCHEME)
                                    .apply {
                                        // Never let an ad address a component or grant URI access.
                                        component = null
                                        selector = null
                                        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                                    }
                            }.getOrNull()
                        } else {
                            android.content.Intent(android.content.Intent.ACTION_VIEW, target)
                                .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                        }
                        if (intent != null) runCatching { context.startActivity(intent) }
                        return true
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        onLoadingChanged(false)
                        view?.evaluateJavascript(FILL_AD_FRAME) { raw ->
                            val next = raw?.trim()?.trim('"').orEmpty()
                            val state = view.tag as? AdLoad ?: return@evaluateJavascript
                            if (next.startsWith("http") && state.promoted != next) {
                                view.tag = state.copy(promoted = next)
                                // The wrapper may hand off to a third-party ad. Never forward the bearer.
                                if (headers.isNotEmpty() && isJobnetUrl(next)) {
                                    view.loadUrl(next, headers)
                                } else {
                                    view.loadUrl(next)
                                }
                            }
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            failed = error?.description?.toString() ?: "Seite nicht erreichbar"
                        }
                    }
                }
            }
        },
        update = { web ->
            val state = web.tag as? AdLoad
            if (state?.requested != url) {
                web.tag = AdLoad(url)
                failed = null
                onLoadingChanged(true)
                if (headers.isEmpty()) web.loadUrl(url) else web.loadUrl(url, headers)
            }
        },
    )
    failed?.let { message ->
        Text(
            message,
            modifier = Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * Jobnet wraps the ad in an iframe whose height is 100% of an auto-sized document.
 * WebView then paints only its white background. Stretch the frame, and if it is
 * still empty, return its src so the caller can load the ad as the main document.
 */
private data class AdLoad(val requested: String, val promoted: String? = null)

private const val FILL_AD_FRAME = """
(function(){
  var css = document.getElementById('openjobnet-ad-fix');
  if (!css) {
    css = document.createElement('style');
    css.id = 'openjobnet-ad-fix';
    css.textContent = 'html,body{height:100%!important;margin:0;background:#fff;}'
      + '.frame-container{display:flex;flex-direction:column;height:100vh!important;min-height:100vh!important;}'
      + '.frame_main{flex:1 1 auto!important;height:auto!important;min-height:0!important;}'
      + '.frame_main iframe{width:100%!important;height:100%!important;min-height:70vh!important;border:0;}'
      + '.frame_bottom{flex:0 0 72px!important;height:72px!important;}';
    document.head.appendChild(css);
  }
  var frame = document.querySelector('iframe[name="sh_top"]');
  if (!frame) return '';
  if (frame.getBoundingClientRect().height >= 120) return '';
  return frame.src || '';
})()
"""

@Composable
fun PrivacyScreen(
    text: String?,
    error: String?,
    title: String = "Datenschutz",
    emptyTitle: String = "Datenschutz lädt",
    emptyBody: String = "Der Text kommt von Jobnet.",
    imprint: String? = null,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        if (text == null && imprint == null) {
            EmptyState(
                Icons.Default.Lock,
                emptyTitle,
                emptyBody,
            )
            return
        }
        if (text != null) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Text(
                    plainText(text),
                    Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (imprint != null) {
            Spacer(Modifier.height(18.dp))
            Text("Impressum", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Text(
                    plainText(imprint).ifBlank { "Jobnet hat für dieses Konto keinen Impressumstext geliefert." },
                    Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun ComposeMessageScreen(
    busy: Boolean,
    error: String?,
    initialSubject: String = "",
    initialBody: String = "",
    initialEmail: String = "",
    editingDraft: Boolean = false,
    onSend: (String, String, Int, String) -> Unit,
    onSaveDraft: (String, String, Int, String) -> Unit = { _, _, _, _ -> },
    onDismiss: () -> Unit,
) {
    var subject by remember(initialSubject) { mutableStateOf(initialSubject) }
    var body by remember(initialBody) { mutableStateOf(initialBody) }
    var emailMode by remember(initialEmail) { mutableStateOf(initialEmail.isNotBlank()) }
    var email by remember(initialEmail) { mutableStateOf(initialEmail) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        SectionHeader(if (editingDraft) "Entwurf bearbeiten" else "Neue Nachricht")
        if (error != null) {
            MessageBanner(error, isError = true, onDismiss = onDismiss)
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !emailMode,
                onClick = { emailMode = false },
                label = { Text("An die Beratung") },
            )
            FilterChip(
                selected = emailMode,
                onClick = { emailMode = true },
                label = { Text("An eine E-Mail") },
            )
        }
        if (emailMode) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Empfänger-Adresse") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = subject,
            onValueChange = { subject = it },
            label = { Text("Betreff") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = body,
            onValueChange = { body = it },
            label = { Text("Nachricht") },
            minLines = 6,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { onSend(subject, body, if (emailMode) 6 else 3, email) },
            enabled = !busy && body.isNotBlank() && (!emailMode || email.contains('@')),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Senden") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { onSaveDraft(subject, body, if (emailMode) 6 else 3, email) },
            enabled = !busy && (subject.isNotBlank() || body.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Entwurf speichern") }
        Spacer(Modifier.height(24.dp))
    }
}
