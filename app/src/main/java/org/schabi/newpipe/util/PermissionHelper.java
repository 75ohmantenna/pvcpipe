package org.schabi.newpipe.util;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.schabi.newpipe.App;
import org.schabi.newpipe.MainActivity;

public final class PermissionHelper {
    public static final int POST_NOTIFICATIONS_REQUEST_CODE = 779;

    private PermissionHelper() { }


    public static boolean checkPostNotificationsPermission(final Activity activity,
                                                           final int requestCode) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        if (!App.getInstance().getNotificationsRequested()) {
            final Runnable launch = () -> ActivityCompat.requestPermissions(activity,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, requestCode);
            if (activity instanceof MainActivity main) {
                main.requestPlaybackPermission(requestCode, launch);
            } else {
                launch.run();
            }
            App.getInstance().setNotificationsRequested();
        }
        return false;
    }
    /**
     * Returns whether the local-network (nearby devices) permission is granted.
     *
     * @param context the context to check with
     * @return true if ACCESS_LOCAL_NETWORK is granted
     */
    public static boolean hasLocalNetworkPermission(final Context context) {
        return Build.VERSION.SDK_INT < 37
                || ContextCompat.checkSelfPermission(
                        context, Manifest.permission.ACCESS_LOCAL_NETWORK)
                == PackageManager.PERMISSION_GRANTED;
    }

}
