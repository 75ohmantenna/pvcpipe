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
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import okhttp3.HttpUrl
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
        val download = arguments?.getBoolean(ARG_DOWNLOAD_RETRY) == true
        val builder = AlertDialog.Builder(context).setTitle(R.string.rumble_challenge_open)
        if (download) {
            builder
                .setMessage(R.string.rumble_challenge_retry_required)
                .setPositiveButton(R.string.retry) { _, _ ->
                    parentFragmentManager.setFragmentResult(DOWNLOAD_RETRY_RESULT, Bundle())
                }
                .setNegativeButton(android.R.string.cancel, null)
            if (url == null || !isEnabled(context)) return builder.create()

            val container = FrameLayout(context)
            builder.setView(container).setNeutralButton(R.string.rumble_challenge_open, null)
            return builder.create().apply {
                setOnShowListener {
                    val verify = getButton(AlertDialog.BUTTON_NEUTRAL)
                    verify.setOnClickListener {
                        if (webView == null) {
                            val height = (360 * resources.displayMetrics.density).toInt()
                            val layout = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
                            container.addView(openPage(url), layout)
                        }
                        verify.isEnabled = false
                    }
                }
            }
        }

        builder.setPositiveButton(R.string.done, null)
        if (url == null || !isEnabled(context)) {
            return builder.setMessage(R.string.rumble_challenge_retry_required).create()
        }
        return builder.setView(openPage(url)).create()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openPage(url: String): WebView {
        val context = requireContext()
        val page = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return !isAllowedRequest(request.url.toString(), request.isForMainFrame)
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = if (!isAllowedRequest(request.url.toString(), request.isForMainFrame)) {
                    WebResourceResponse("text/plain", "UTF-8", null)
                } else {
                    null
                }
            }
        }
        webView = page
        page.loadUrl(url)
        return page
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
        const val DOWNLOAD_RETRY_RESULT = "RumbleDownloadRetry"
        private const val ARG_URL = "url"
        private const val ARG_DOWNLOAD_RETRY = "downloadRetry"

        fun newInstance(url: String) = RumbleChallengeDialog().apply {
            arguments = bundleOf(ARG_URL to url)
        }

        @JvmStatic
        fun newDownloadRetryInstance(url: String) = RumbleChallengeDialog().apply {
            arguments = bundleOf(ARG_URL to url, ARG_DOWNLOAD_RETRY to true)
        }

        fun isEnabled(context: Context): Boolean {
            val settings = SettingsPreferences.get(context)
            return settings.getBoolean(context.getString(R.string.pvc_settings_handle_cloudflare_challenge_enable_key), false) &&
                settings.getBoolean(context.getString(R.string.pvc_settings_handle_cloudflare_challenge_interactive_enable_key), false)
        }

        internal fun supportedUrl(url: String?): String? = url?.toHttpUrlOrNull()
            ?.takeIf { isAllowedRequest(it, mainFrame = true) }
            ?.toString()

        internal fun isAllowedRequest(url: String, mainFrame: Boolean): Boolean {
            return url.toHttpUrlOrNull()?.let { isAllowedRequest(it, mainFrame) } == true
        }

        private fun isAllowedRequest(url: HttpUrl, mainFrame: Boolean): Boolean {
            if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) {
                return false
            }
            return PvcCfChallenge403Interceptor.isRumbleHost(url.host) ||
                (!mainFrame && url.host == "challenges.cloudflare.com")
        }
    }
}
