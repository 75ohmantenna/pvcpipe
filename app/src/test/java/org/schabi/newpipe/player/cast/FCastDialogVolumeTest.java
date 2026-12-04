/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.cast;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.app.Dialog;
import android.view.View;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.schabi.newpipe.R;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;

import java.util.Optional;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34)
public class FCastDialogVolumeTest {
    @Test
    public void unavailableReceiverVolumeLeavesPlaybackControlsVisible() {
        final PlayerHolder holder = mock(PlayerHolder.class);
        final Player player = mock(Player.class);
        final CastPlayback casting = mock(CastPlayback.class);
        final PlayQueueItem item = mock(PlayQueueItem.class);
        when(holder.getPlayer()).thenReturn(Optional.of(player));
        when(player.getCasting()).thenReturn(casting);
        when(casting.isActive()).thenReturn(true);
        when(casting.snapshot()).thenReturn(state(item, false));

        try (MockedStatic<PlayerHolder> holders = mockStatic(PlayerHolder.class);
             ActivityController<FragmentActivity> controller =
                     Robolectric.buildActivity(FragmentActivity.class)) {
            holders.when(PlayerHolder::getInstance).thenReturn(holder);
            final FragmentActivity activity = controller.get();
            activity.setTheme(R.style.DarkTheme);
            controller.setup();
            final FCastDialog fragment = new FCastDialog();
            fragment.showNow(activity.getSupportFragmentManager(), "fcast-volume-test");
            final Dialog dialog = fragment.requireDialog();
            final TextView label = dialog.findViewById(R.id.receiverVolumeLabel);
            final View slider = dialog.findViewById(R.id.receiverVolume);

            assertEquals(View.VISIBLE, label.getVisibility());
            assertEquals(activity.getString(R.string.fcast_fixed_volume),
                    label.getText().toString());
            assertEquals(View.GONE, slider.getVisibility());
            assertEquals(View.VISIBLE, dialog.findViewById(R.id.receiverControls).getVisibility());
            dialog.findViewById(R.id.receiverPlayPause).performClick();
            verify(player).playPause();

            final ArgumentCaptor<Runnable> listener = ArgumentCaptor.forClass(Runnable.class);
            verify(casting).addListener(listener.capture());
            when(casting.snapshot()).thenReturn(state(item, true));
            listener.getValue().run();

            assertEquals(activity.getString(R.string.volume), label.getText().toString());
            assertEquals(View.VISIBLE, slider.getVisibility());
        }
    }

    private static CastState state(final PlayQueueItem item, final boolean volumeSupported) {
        return new CastState(2, "Test receiver", true, false, false, 12000, 90000,
                false, false, false, volumeSupported, 0.5, item, 1);
    }
}
