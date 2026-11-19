package org.schabi.newpipe.pvc.feature.challenge;

import java.io.IOException;
import java.util.Optional;

import androidx.annotation.NonNull;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Reports a Rumble challenge to the caller without waiting for foreground interaction. */
public final class PvcCfChallenge403Interceptor implements Interceptor {

    public static Optional<Interceptor> getInterceptor(final OkHttpClient.Builder builder) {
        return builder.interceptors().stream()
                .filter(PvcCfChallenge403Interceptor.class::isInstance).findFirst();
    }

    @NonNull
    @Override
    public Response intercept(@NonNull final Chain chain) throws IOException {
        final Request request = chain.request();
        final Response response = chain.proceed(request);

        if ("GET".equals(request.method()) && isRumbleHost(request.url().host())
                && response.code() == 403 && "GET".equals(response.request().method())
                && isRumbleHost(response.request().url().host()) && isChallenge(response)) {
            response.close();
            throw new RumbleChallengeRetryException(response.request().url());
        }
        return response;
    }

    static boolean isRumbleHost(final String host) {
        return host.equals("rumble.com") || host.endsWith(".rumble.com");
    }

    private static boolean isChallenge(final Response response) throws IOException {
        if ("challenge".equalsIgnoreCase(response.header("cf-mitigated"))) {
            return true;
        }
        try {
            final String body = response.peekBody(8192).string();
            return body.contains("challenge-platform") && body.contains("Just a moment");
        } catch (final IOException e) {
            response.close();
            throw e;
        }
    }
}
