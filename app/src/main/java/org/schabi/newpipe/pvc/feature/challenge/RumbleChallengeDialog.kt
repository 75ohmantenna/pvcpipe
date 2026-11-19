package org.schabi.newpipe.pvc.feature.challenge

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsPreferences

/** A site verification page opened only by a user action while the app is visible. */
class RumbleChallengeDialog : DialogFragment() {
    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val url = supportedUrl(arguments?.getString(ARG_URL))
        val builder = AlertDialog.Builder(context)
            .setTitle(R.string.rumble_challenge_open)
            .setPositiveButton(R.string.done, null)

        if (url == null || !isEnabled(context)) {
            return builder.setMessage(R.string.rumble_challenge_retry_required).create()
        }

        val page = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    supportedUrl(request.url.toString()) == null

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (supportedUrl(request.url.toString()) == null) {
                        WebResourceResponse("text/plain", "UTF-8", null)
                    } else {
                        null
                    }
            }
        }
        webView = page
        page.loadUrl(url)
        return builder.setView(page).create()
    }

    override fun onDestroyView() {
        val page = webView
        webView = null
        page?.stopLoading()
        super.onDestroyView()
        page?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
    }

    companion object {
        const val TAG = "RumbleChallengeDialog"
        private const val ARG_URL = "url"

        fun newInstance(url: String) = RumbleChallengeDialog().apply {
            arguments = bundleOf(ARG_URL to url)
        }

        fun isEnabled(context: Context): Boolean {
            val settings = SettingsPreferences.get(context)
            return settings.getBoolean(context.getString(R.string.pvc_settings_handle_cloudflare_challenge_enable_key), false) &&
                settings.getBoolean(context.getString(R.string.pvc_settings_handle_cloudflare_challenge_interactive_enable_key), false)
        }

        internal fun supportedUrl(url: String?): String? = url?.toHttpUrlOrNull()
            ?.takeIf {
                it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
                    PvcCfChallenge403Interceptor.isRumbleHost(it.host)
            }
            ?.toString()
    }
}
