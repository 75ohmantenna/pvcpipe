package org.schabi.newpipe.pvc.feature.challenge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Test;

import okhttp3.Interceptor;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class PvcCfChallenge403InterceptorTest {
    private final PvcCfChallenge403Interceptor interceptor = new PvcCfChallenge403Interceptor();
    private final Interceptor.Chain chain = mock(Interceptor.Chain.class);
    private final ResponseBody body = mock(ResponseBody.class);

    @Test
    public void unrelatedAndLookalikeHostsKeepOriginalResponse() throws Exception {
        for (final String host : new String[]{"notrumble.com", "rumble.com.example.org"}) {
            final Response response = prepareResponse("https://" + host + "/", 403);
            assertSame(response, interceptor.intercept(chain));
        }
        verify(body, never()).close();
    }

    @Test
    public void verifiedChallengeClosesOriginalResponseAndReportsRetryNeeded() throws Exception {
        for (final String host : new String[]{"rumble.com", "www.rumble.com", "wn0.rumble.com"}) {
            final String url = "https://" + host + "/";
            prepareResponse(url, 403);
            final RumbleChallengeRetryException failure = assertThrows(
                    RumbleChallengeRetryException.class, () -> interceptor.intercept(chain));
            assertEquals(url, failure.getChallengeUrl().toString());
        }
        verify(body, times(3)).close();
    }

    @Test
    public void recognizedChallengeReportsTheFinalRumbleUrlAfterRedirect() throws Exception {
        final Request request = new Request.Builder().url("https://rumble.com/").build();
        when(chain.request()).thenReturn(request);
        final Response response = responseFor("https://www.rumble.com/other", 403);
        when(chain.proceed(request)).thenReturn(response);

        final RumbleChallengeRetryException failure = assertThrows(
                RumbleChallengeRetryException.class, () -> interceptor.intercept(chain));
        assertEquals("https://www.rumble.com/other", failure.getChallengeUrl().toString());
        verify(body).close();
    }

    @Test
    public void successfulHttpResponseBypassesChallengeAndKeepsBodyOpen() throws Exception {
        final Response response = prepareResponse("https://rumble.com/", 200);
        assertSame(response, interceptor.intercept(chain));
        verify(body, never()).close();
    }

    @Test
    public void redirectedForbiddenResponseOutsideRumbleBypassesChallenge() throws Exception {
        final Request request = new Request.Builder().url("https://rumble.com/").build();
        when(chain.request()).thenReturn(request);
        final Response response = responseFor("https://example.org/", 403);
        when(chain.proceed(request)).thenReturn(response);
        assertSame(response, interceptor.intercept(chain));
    }

    @Test
    public void ordinaryForbiddenResponseIsNotAChallenge() throws Exception {
        final Response response = prepareResponse("https://rumble.com/", 403).newBuilder()
                .removeHeader("cf-mitigated")
                .body(ResponseBody.create(okhttp3.MediaType.get("text/plain"), "Access denied"))
                .build();
        when(chain.proceed(response.request())).thenReturn(response);
        assertSame(response, interceptor.intercept(chain));
        assertEquals("Access denied", response.body().string());
    }

    @Test
    public void challengeHtmlIsRecognizedWithoutHeader() throws Exception {
        final String html = "<title>Just a moment</title>"
                + "<script src='/challenge-platform/x'></script>";
        final Response response = prepareResponse("https://rumble.com/", 403).newBuilder()
                .removeHeader("cf-mitigated")
                .body(ResponseBody.create(okhttp3.MediaType.get("text/html"), html)).build();
        when(chain.proceed(response.request())).thenReturn(response);
        assertThrows(RumbleChallengeRetryException.class, () -> interceptor.intercept(chain));
    }

    @Test
    public void postKeepsOriginalResponse() throws Exception {
        final Request request = new Request.Builder().url("https://rumble.com/api")
                .post(okhttp3.RequestBody.create(null, new byte[0])).build();
        final Response response = responseFor(request.url().toString(), 403).newBuilder()
                .request(request).build();
        when(chain.request()).thenReturn(request);
        when(chain.proceed(request)).thenReturn(response);
        assertSame(response, interceptor.intercept(chain));
    }

    private Response prepareResponse(final String url, final int code) throws Exception {
        final Response response = responseFor(url, code);
        when(chain.request()).thenReturn(response.request());
        when(chain.proceed(response.request())).thenReturn(response);
        return response;
    }

    private Response responseFor(final String url, final int code) {
        return new Response.Builder()
                .request(new Request.Builder().url(url).build())
                .protocol(Protocol.HTTP_1_1).code(code).message("test").body(body)
                .header("cf-mitigated", "challenge").build();
    }
}
