package org.schabi.newpipe.error

import android.content.Context
import android.os.Parcelable
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.upstream.Loader
import java.net.UnknownHostException
import java.util.Collections
import java.util.IdentityHashMap
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.TypeParceler
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.ServiceList.YouTube
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.HttpResponseException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.RequestBlockedException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.SoundCloudGoPlusContentException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.pvc.PvcCloudFlareChallengeException
import org.schabi.newpipe.ktx.isNetworkRelated
import org.schabi.newpipe.player.mediasource.FailedMediaSource
import org.schabi.newpipe.player.resolver.PlaybackResolver
import org.schabi.newpipe.pvc.feature.challenge.RumbleChallengeDialog
import org.schabi.newpipe.pvc.feature.challenge.RumbleChallengeRetryException
import org.schabi.newpipe.pvc.feature.logcat.PvcLogcatDumper
import org.schabi.newpipe.util.text.getText

/**
 * Parcelable error details for display and reporting. Public constructors bound traces
 * and request preference-controlled log capture; parcel reconstruction bypasses those helpers.
 */
@Parcelize
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ErrorInfo private constructor(
    @TypeParceler<Array<String>, PvcErrorInfoTracesParceler>()
    val stackTraces: Array<String>,
    val userAction: UserAction,
    val request: String,
    val serviceId: Int?,
    private val message: ErrorMessage,
    /**
     * Whether this error is eligible for reporting. Error panels may show a CAPTCHA action
     * instead. Expected failures such as unknown hosts or explicitly unavailable content
     * can be classified as unreportable.
     */
    val isReportable: Boolean,
    /**
     * Whether retrying is permitted. A retry button also requires a caller-provided retry action.
     */
    val isRetryable: Boolean,
    /**
     * If present, indicates that the exception was a ReCaptchaException, and this is the URL
     * provided by the service that can be used to solve the ReCaptcha challenge.
     */
    val recaptchaUrl: String?,
    val rumbleChallengeUrl: String?,
    /**
     * If present, this resource can alternatively be opened in browser (useful if NewPipe is
     * badly broken).
     */
    val openInBrowserUrl: String?,
    /**
     * Wall-clock milliseconds recorded by the capture trigger during ErrorInfo construction,
     * even when log capture is disabled. Preserved when parcelled. ACRA's sender constructs
     * a new ErrorInfo from its stored report, so this is not the original ACRA crash time.
     */
    val pvcErrorInfoCreationTimestamp: Long
) : Parcelable {

    @JvmOverloads
    constructor(
        throwable: Throwable,
        userAction: UserAction,
        request: String,
        serviceId: Int? = null,
        openInBrowserUrl: String? = null
    ) : this(throwable, userAction, request, serviceId, openInBrowserUrl, null)

    constructor(
        throwable: Throwable,
        userAction: UserAction,
        request: String,
        serviceId: Int?,
        openInBrowserUrl: String?,
        context: Context?
    ) : this(
        PvcErrorInfoHelper.logStackTraces(throwable, context),
        userAction,
        request,
        serviceId,
        getMessage(throwable, userAction, serviceId),
        isReportable(throwable),
        isRetryable(throwable),
        solvableCaptchaUrl(throwable),
        rumbleChallengeUrlFrom(throwable),
        openInBrowserUrl,
        PvcLogcatDumper.triggerLogCapture(context)
    )

    @JvmOverloads
    constructor(
        throwables: List<Throwable>,
        userAction: UserAction,
        request: String,
        serviceId: Int? = null,
        openInBrowserUrl: String? = null
    ) : this(throwables, userAction, request, serviceId, openInBrowserUrl, null)

    constructor(
        throwables: List<Throwable>,
        userAction: UserAction,
        request: String,
        serviceId: Int?,
        openInBrowserUrl: String?,
        context: Context?
    ) : this(
        PvcErrorInfoHelper.logStackTraces(throwables, context),
        userAction,
        request,
        serviceId,
        getMessage(throwables.firstOrNull(), userAction, serviceId),
        throwables.any(::isReportable),
        throwables.isEmpty() || throwables.any(::isRetryable),
        throwables.firstNotNullOfOrNull(::solvableCaptchaUrl),
        throwables.firstNotNullOfOrNull(::rumbleChallengeUrlFrom),
        openInBrowserUrl,
        PvcLogcatDumper.triggerLogCapture(context)
    )

    // constructor to manually build ErrorInfo when no throwable is available
    constructor(
        stackTraces: Array<String>,
        userAction: UserAction,
        request: String,
        serviceId: Int?,
        @StringRes message: Int
    ) :
        this(
            PvcErrorInfoHelper.logStackTraces(stackTraces),
            userAction, request, serviceId, ErrorMessage(message),
            true, false, null, null, null,
            PvcLogcatDumper.triggerLogCapture()
        )

    // constructor with only one throwable to extract service id and openInBrowserUrl from an Info
    constructor(
        throwable: Throwable,
        userAction: UserAction,
        request: String,
        info: Info?
    ) :
        this(throwable, userAction, request, info?.serviceId, info?.url)

    // constructor with multiple throwables to extract service id and openInBrowserUrl from an Info
    constructor(
        throwables: List<Throwable>,
        userAction: UserAction,
        request: String,
        info: Info?
    ) :
        this(throwables, userAction, request, info?.serviceId, info?.url)

    /** Diagnostic value retained by JSON/Markdown exports; display code uses the context overload. */
    fun getServiceName(): String {
        return getServiceName(serviceId)
    }

    fun getServiceName(context: Context): String = serviceNameForDisplay(getServiceName(), ContextCompat.getContextForLanguage(context))

    fun getMessage(context: Context): CharSequence {
        return message.getText(context)
    }

    companion object {
        @Parcelize
        class ErrorMessage(
            @StringRes
            private val stringRes: Int,
            private vararg val formatArgs: String,
            private val serviceNameFirst: Boolean = false
        ) : Parcelable {
            fun getText(context: Context): CharSequence {
                // Ensure locale aware context via ContextCompat.getContextForLanguage() (just in case context is not AppCompatActivity)
                val ctx = ContextCompat.getContextForLanguage(context)
                return if (formatArgs.isEmpty()) {
                    ctx.getText(stringRes)
                } else {
                    // Preserve the existing HTML formatter for styled text and links.
                    // Resolve the service label now, rather than storing a translation.
                    // Only the service slot is a label. Reasons and other arguments may contain
                    // the diagnostic token too, and must retain their existing formatting.
                    val args = if (serviceNameFirst) {
                        formatArgs.mapIndexed { index, value ->
                            if (index == 0) serviceNameForDisplay(value, ctx) else value
                        }.toTypedArray()
                    } else {
                        formatArgs
                    }
                    ctx.resources.getText(stringRes, *args)
                }
            }
        }

        const val SERVICE_NONE = "<unknown_service>"

        const val YOUTUBE_IP_BAN_FAQ_URL = "https://newpipe.net/FAQ/#ip-banned-youtube"

        private fun getServiceName(serviceId: Int?) = ServiceList.all().firstOrNull { it.serviceId == serviceId }?.serviceInfo?.name
            ?: SERVICE_NONE

        private fun serviceNameForDisplay(name: String, context: Context): String = if (name == SERVICE_NONE) context.getString(R.string.unknown_service) else name

        // The hosts whose captcha the app can do something about: ReCaptchaActivity keeps
        // only YouTube's cookies, and DownloaderImpl sends them only to YouTube.
        private val CAPTCHA_DOMAINS = listOf(
            "youtube.com",
            "youtu.be",
            "youtube-nocookie.com",
            "google.com",
            "googleapis.com",
            "googlevideo.com"
        )

        @JvmStatic
        fun isCaptchaSupportedUrl(url: String?): Boolean {
            val host = url?.toHttpUrlOrNull()?.host ?: return false
            return CAPTCHA_DOMAINS.any { host == it || host.endsWith(".$it") }
        }

        /**
         * Offers a challenge URL only for a [ReCaptchaException] on the explicit host allowlist.
         * Kick also uses this exception for security blocks. The exception alone does not
         * establish a solvable challenge or a rate limit. Other hosts receive refusal feedback
         * without opening the challenge screen.
         *
         * @return the address to open in the captcha screen, or `null` if [throwable] is not a
         * captcha the app can solve
         */
        @JvmStatic
        fun solvableCaptchaUrl(throwable: Throwable?): String? {
            val url = (throwable as? ReCaptchaException)?.url ?: return null
            return url.takeIf(::isCaptchaSupportedUrl)
        }

        private fun rumbleChallenge(throwable: Throwable?): RumbleChallengeRetryException? {
            val causes = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
            var current = throwable
            while (current != null && causes.add(current)) {
                if (current is RumbleChallengeRetryException) return current
                current = current.cause
            }
            return null
        }

        private fun rumbleChallengeUrlFrom(throwable: Throwable?): String? = RumbleChallengeDialog.supportedUrl(
            rumbleChallenge(throwable)?.challengeUrl?.toString()
        )

        fun throwableToStringList(throwable: Throwable) = arrayOf(throwable.stackTraceToString())

        fun throwableListToStringList(throwableList: List<Throwable>) = throwableList.map { it.stackTraceToString() }.toTypedArray()

        fun getMessage(
            throwable: Throwable?,
            action: UserAction?,
            serviceId: Int?
        ): ErrorMessage {
            return when {
                rumbleChallenge(throwable) != null ->
                    ErrorMessage(R.string.rumble_challenge_retry_required)

                // player exceptions
                // some may be IOException, so do these checks before isNetworkRelated!
                throwable is ExoPlaybackException -> {
                    val cause = throwable.cause
                    when {
                        cause is HttpDataSource.InvalidResponseCodeException -> {
                            if (cause.responseCode == 403) {
                                if (serviceId == YouTube.serviceId) {
                                    ErrorMessage(R.string.youtube_player_http_403)
                                } else {
                                    ErrorMessage(R.string.player_http_403)
                                }
                            } else {
                                ErrorMessage(R.string.player_http_invalid_status, cause.responseCode.toString())
                            }
                        }

                        cause is Loader.UnexpectedLoaderException &&
                            (cause.cause is ExtractionException || cause.cause is HttpResponseException) ->
                            getMessage(cause.cause, action, serviceId)

                        throwable.type == ExoPlaybackException.TYPE_SOURCE ->
                            ErrorMessage(R.string.player_stream_failure)

                        throwable.type == ExoPlaybackException.TYPE_UNEXPECTED ->
                            ErrorMessage(R.string.player_recoverable_failure)

                        else ->
                            ErrorMessage(R.string.player_unrecoverable_failure)
                    }
                }

                throwable is FailedMediaSource.FailedMediaSourceException ->
                    getMessage(throwable.cause, action, serviceId)

                throwable is PlaybackResolver.ResolverException ->
                    ErrorMessage(R.string.player_stream_failure)

                // content not available exceptions
                throwable is AccountTerminatedException ->
                    throwable.message
                        ?.takeIf { reason -> !reason.isEmpty() }
                        ?.let { reason ->
                            ErrorMessage(
                                R.string.account_terminated_service_provides_reason,
                                getServiceName(serviceId),
                                reason,
                                serviceNameFirst = true
                            )
                        }
                        ?: ErrorMessage(R.string.account_terminated)

                throwable is AgeRestrictedContentException ->
                    ErrorMessage(R.string.restricted_video_no_stream)

                throwable is GeographicRestrictionException ->
                    ErrorMessage(R.string.georestricted_content)

                throwable is PaidContentException ->
                    ErrorMessage(R.string.paid_content)

                throwable is PrivateContentException ->
                    ErrorMessage(R.string.private_content)

                throwable is SoundCloudGoPlusContentException ->
                    ErrorMessage(R.string.soundcloud_go_plus_content)

                throwable is UnsupportedContentInCountryException ->
                    ErrorMessage(R.string.unsupported_content_in_country)

                throwable is YoutubeMusicPremiumContentException ->
                    ErrorMessage(R.string.youtube_music_premium_content)

                throwable is SignInConfirmNotBotException ->
                    ErrorMessage(
                        R.string.sign_in_confirm_not_bot_error,
                        getServiceName(serviceId),
                        YOUTUBE_IP_BAN_FAQ_URL,
                        serviceNameFirst = true
                    )

                throwable is ContentNotAvailableException ->
                    ErrorMessage(R.string.content_not_available)

                // other extractor exceptions
                throwable is ContentNotSupportedException ->
                    ErrorMessage(R.string.content_not_supported)

                // API refusal is not evidence of a solvable challenge or a required sign-in.
                throwable is RequestBlockedException ->
                    ErrorMessage(R.string.too_many_requests, getServiceName(serviceId), serviceNameFirst = true)

                // ReCaptchas will be handled in a special way anyway
                throwable is ReCaptchaException ->
                    if (solvableCaptchaUrl(throwable) != null) {
                        ErrorMessage(R.string.recaptcha_request_toast)
                    } else {
                        ErrorMessage(R.string.too_many_requests, getServiceName(serviceId), serviceNameFirst = true)
                    }

                throwable is HttpResponseException ->
                    if (throwable.responseCode() == 403 && serviceId == YouTube.serviceId) {
                        ErrorMessage(R.string.youtube_api_http_403)
                    } else {
                        ErrorMessage(R.string.extractor_http_invalid_status, throwable.responseCode().toString())
                    }

                throwable is ExtractionException &&
                    (throwable.cause is HttpResponseException || throwable.cause is RequestBlockedException) ->
                    getMessage(throwable.cause, action, serviceId)

                // test this at the end as many exceptions could be a subclass of IOException
                throwable != null && throwable.isNetworkRelated ->
                    ErrorMessage(R.string.network_error)

                // remaining extraction failures need not be website-parsing failures
                throwable is ExtractionException ->
                    ErrorMessage(R.string.parsing_error)

                throwable is PvcCloudFlareChallengeException ->
                    ErrorMessage(R.string.pvc_rumble_cf_exception_info)

                // user actions (in case the exception is null or unrecognizable)
                action == UserAction.UI_ERROR ->
                    ErrorMessage(R.string.app_ui_crash)

                action == UserAction.REQUESTED_COMMENTS ->
                    ErrorMessage(R.string.error_unable_to_load_comments)

                action == UserAction.SUBSCRIPTION_CHANGE ->
                    ErrorMessage(R.string.subscription_change_failed)

                action == UserAction.SUBSCRIPTION_UPDATE ->
                    ErrorMessage(R.string.subscription_update_failed)

                action == UserAction.LOAD_IMAGE ->
                    ErrorMessage(R.string.could_not_load_thumbnails)

                action == UserAction.DOWNLOAD_OPEN_DIALOG ->
                    ErrorMessage(R.string.could_not_setup_download_menu)

                else ->
                    ErrorMessage(R.string.error_snackbar_message)
            }
        }

        fun isReportable(throwable: Throwable?): Boolean {
            if (rumbleChallenge(throwable) != null) return false
            return when (throwable) {
                // we don't have an exception, so this is a manually built error, which likely
                // indicates that it's important and is thus reportable
                null -> true

                // if the service explicitly said that content is not available (e.g. age
                // restrictions, video deleted, etc.), there is no use in letting users report it
                is ContentNotAvailableException -> !isContentSurelyNotAvailable(throwable)

                // we know the content is not supported, no need to let the user report it
                is ContentNotSupportedException -> false

                // a site that is refusing requests for a while is nothing to report; a captcha
                // that can be solved keeps the handling it had
                is RequestBlockedException -> false

                is ReCaptchaException -> solvableCaptchaUrl(throwable) != null

                // happens often when there is no internet connection; we don't use
                // `throwable.isNetworkRelated` since any `IOException` would make that function
                // return true, but not all `IOException`s are network related
                is UnknownHostException -> false

                // by default, this is an unexpected exception, which the user could report
                else -> true
            }
        }

        fun isRetryable(throwable: Throwable?): Boolean {
            if (rumbleChallenge(throwable) != null) return true
            return when (throwable) {
                // if we know the content is surely not available, retrying won't help
                is ContentNotAvailableException -> !isContentSurelyNotAvailable(throwable)

                // we know the content is not supported, retrying won't help
                is ContentNotSupportedException -> false

                // by default (including if throwable is null), enable retrying (though the retry
                // button will be shown only if a way to perform the retry is implemented)
                else -> true
            }
        }

        /**
         * Unfortunately sometimes [ContentNotAvailableException] may not indicate that the content
         * is blocked/deleted/paid, but may just indicate that we could not extract it. This is an
         * inconsistency in the exceptions thrown by the extractor, but until it is fixed, this
         * function will distinguish between the two types.
         * @return `true` if the content is not available because of a limitation imposed by the
         * service or the owner, `false` if the extractor could not extract info about it
         */
        fun isContentSurelyNotAvailable(e: ContentNotAvailableException): Boolean {
            return when (e) {
                is AccountTerminatedException,
                is AgeRestrictedContentException,
                is GeographicRestrictionException,
                is PaidContentException,
                is PrivateContentException,
                is SoundCloudGoPlusContentException,
                is UnsupportedContentInCountryException,
                is YoutubeMusicPremiumContentException -> true

                else -> false
            }
        }
    }
}
