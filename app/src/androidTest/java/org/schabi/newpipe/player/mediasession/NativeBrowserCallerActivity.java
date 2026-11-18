package org.schabi.newpipe.player.mediasession;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.media.browse.MediaBrowser;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.ResultReceiver;
import android.service.media.MediaBrowserService;

/** Exercises the public native browser as the test APK's own UID. */
public class NativeBrowserCallerActivity extends Activity implements ServiceConnection {
    static final String SERVICE = "service";
    static final String RESULT = "result";
    static final String CALLER_UID = "callerUid";
    static final String ROOT_ID = "rootId";
    static final String SESSION_TOKEN = "sessionToken";
    static final int REJECTED = 1;
    static final int ACCEPTED = 2;
    private static final int BIND_FAILED = 3;
    private static final int TIMED_OUT = 4;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> report(TIMED_OUT);
    private ResultReceiver receiver;
    private MediaBrowser browser;
    private boolean bound;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        receiver = getIntent().getParcelableExtra(RESULT, ResultReceiver.class);
        final ComponentName component =
                getIntent().getParcelableExtra(SERVICE, ComponentName.class);
        if (receiver == null || component == null) {
            finish();
            return;
        }
        // Prove the public binder is reachable before checking the browser connection decision.
        final Intent bindIntent = new Intent(MediaBrowserService.SERVICE_INTERFACE);
        bound = bindService(bindIntent.setComponent(component), this, BIND_AUTO_CREATE);
        if (bound) {
            handler.postDelayed(timeout, 15_000);
        } else {
            report(BIND_FAILED);
        }
    }

    @Override
    public void onServiceConnected(final ComponentName name, final IBinder binder) {
        browser = new MediaBrowser(this, name, new MediaBrowser.ConnectionCallback() {
            @Override
            public void onConnected() {
                report(ACCEPTED);
            }

            @Override
            public void onConnectionFailed() {
                report(REJECTED);
            }
        }, null);
        browser.connect();
    }

    @Override
    public void onServiceDisconnected(final ComponentName name) {
        report(BIND_FAILED);
    }

    @Override
    public void onNullBinding(final ComponentName name) {
        report(BIND_FAILED);
    }

    private void report(final int status) {
        if (isFinishing()) {
            return;
        }
        final Bundle result = new Bundle();
        result.putInt(CALLER_UID, Process.myUid());
        if (status == ACCEPTED) {
            result.putString(ROOT_ID, browser.getRoot());
            result.putParcelable(SESSION_TOKEN, browser.getSessionToken());
        }
        finish();
        disconnect();
        receiver.send(status, result);
    }

    @Override
    protected void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    private void disconnect() {
        handler.removeCallbacks(timeout);
        if (browser != null) {
            browser.disconnect();
            browser = null;
        }
        if (bound) {
            unbindService(this);
            bound = false;
        }
    }
}
