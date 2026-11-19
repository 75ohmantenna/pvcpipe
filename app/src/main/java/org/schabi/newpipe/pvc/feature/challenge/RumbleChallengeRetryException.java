package org.schabi.newpipe.pvc.feature.challenge;

import java.io.IOException;

import okhttp3.HttpUrl;

/** Rumble requires a verification step before retrying the request. */
public final class RumbleChallengeRetryException extends IOException {
    private final transient HttpUrl challengeUrl;

    RumbleChallengeRetryException(final HttpUrl challengeUrl) {
        super("Rumble verification is required before retrying");
        this.challengeUrl = challengeUrl;
    }

    public HttpUrl getChallengeUrl() {
        return challengeUrl;
    }
}
