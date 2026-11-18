package org.schabi.newpipe.settings;

import android.os.Bundle;

import com.github.logviewer.LogcatActivity;

import org.schabi.newpipe.App;
import org.schabi.newpipe.R;
import org.schabi.newpipe.error.DiagnosticPrivacy;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.pvc.feature.logcat.PvcLogcatUiSetup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import androidx.annotation.NonNull;
import androidx.preference.Preference;

public class PvcSettingsFragment extends BasePreferenceFragment {
    @Override
    public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
        addPreferencesFromResourceRegistry();
        setupLogcatViewer();
        requirePreference(R.string.diagnostic_log_capture_opt_in_key)
                .setOnPreferenceChangeListener((preference, value) -> {
                    final boolean enabled = Boolean.TRUE.equals(value);
                    if (defaultPreferences.edit()
                            .putBoolean(DiagnosticPrivacy.CAPTURE_OPT_IN_KEY, enabled).commit()) {
                        return true;
                    }
                    if (enabled) {
                        // Revert a grant that could not be acknowledged as durable.
                        defaultPreferences.edit()
                                .putBoolean(DiagnosticPrivacy.CAPTURE_OPT_IN_KEY, false).commit();
                    }
                    ErrorUtil.showUiErrorSnackbar(this, "Saving diagnostic log consent",
                            new IOException("Unable to persist diagnostic log consent"));
                    return false;
                });
    }

    @Override
    public boolean onPreferenceTreeClick(@NonNull final Preference preference) {
        App.getInstance().getExtractorSettings().initExtractorConfig();
        return super.onPreferenceTreeClick(preference);
    }

    private void setupLogcatViewer() {
        final List<Pattern> logcatExcludeRules = new ArrayList<>();
        logcatExcludeRules.add(Pattern.compile(".*ViewRootImpl.*PopupWindow.*Relayout.*"));

        final Preference pref = findPreference(requireContext().getString(
                R.string.pvc_settings_debug_logcat_viewer_key));
        if (null != pref) {
            pref.setOnPreferenceClickListener(preference -> {
                        PvcLogcatUiSetup.INSTANCE.setLogcatOutputFileFormat();
                        LogcatActivity.Companion.start(
                                requireContext(),
                                logcatExcludeRules
                        );
                        return true;
                    }
            );
        }
    }
}
