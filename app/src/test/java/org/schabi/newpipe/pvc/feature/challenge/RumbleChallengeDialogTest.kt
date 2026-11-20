package org.schabi.newpipe.pvc.feature.challenge

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.extractor.exceptions.ParsingException

class RumbleChallengeDialogTest {
    @Test
    fun acceptsTheHttpsRumbleHostAndItsSubdomains() {
        assertEquals("https://rumble.com/", RumbleChallengeDialog.supportedUrl("https://rumble.com"))
        assertEquals("https://www.rumble.com/a", RumbleChallengeDialog.supportedUrl("https://www.rumble.com/a"))
    }

    @Test
    fun rejectsOutOfScopeVerificationUrls() {
        listOf(
            "http://rumble.com/",
            "https://rumble.com:8443/",
            "https://rumble.com.example.org/",
            "https://notrumble.com/",
            "https://someone@rumble.com/",
            "file:///data/local/tmp/index.html"
        ).forEach { assertNull(RumbleChallengeDialog.supportedUrl(it)) }
    }

    @Test
    fun wrappedChallengeFailureRemainsRetryableAndUnreportable() {
        val challenge = RumbleChallengeRetryException("https://rumble.com/".toHttpUrl())
        val wrapped = ParsingException("fetch failed", IOException(challenge))

        assertTrue(ErrorInfo.isRetryable(wrapped))
        assertFalse(ErrorInfo.isReportable(wrapped))
    }

    @Test
    fun cloudflareWidgetMayLoadInsideRumblePageOnly() {
        val widget = "https://challenges.cloudflare.com/turnstile/v0/api.js"
        assertTrue(RumbleChallengeDialog.isAllowedRequest(widget, mainFrame = false))
        assertFalse(RumbleChallengeDialog.isAllowedRequest(widget, mainFrame = true))
    }

    @Test
    fun verificationRequestsRequireStandardHttpsAndApprovedHosts() {
        listOf(
            "http://challenges.cloudflare.com/",
            "https://challenges.cloudflare.com:8443/",
            "https://name@challenges.cloudflare.com/",
            "https://challenges.cloudflare.com.example.com/",
            "https://rumble.com.example.com/"
        ).forEach { url ->
            assertFalse(RumbleChallengeDialog.isAllowedRequest(url, mainFrame = false))
        }
    }
}
