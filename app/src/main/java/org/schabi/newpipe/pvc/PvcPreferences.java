package org.schabi.newpipe.pvc;

import android.content.Context;

import androidx.annotation.NonNull;

import org.schabi.newpipe.R;
import org.schabi.newpipe.settings.SettingsPreferences;

/**
 * Reads PVCPipe's own settings.
 */
public final class PvcPreferences {
    private PvcPreferences() {
    }

    /**
     * Reads whether comment replies should appear within the comments page.
     *
     * @param context any context
     * @return whether comment replies are shown inside the comments page instead of on a screen
     * of their own
     */
    public static boolean commentRepliesInSameWindow(@NonNull final Context context) {
        return SettingsPreferences.get(context).getBoolean(
                context.getString(R.string.pvc_settings_comment_replies_same_window_key), false);
    }
}
