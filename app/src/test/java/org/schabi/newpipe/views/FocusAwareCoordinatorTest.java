/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.views;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.view.View;
import android.widget.FrameLayout;

import androidx.coordinatorlayout.widget.CoordinatorLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34)
public class FocusAwareCoordinatorTest {
    @Test
    public void shorterDirectChildCanReceiveFocusInNonTouchMode() {
        new Instrumentation().setInTouchMode(false);
        try (ActivityController<Activity> activity = Robolectric.buildActivity(Activity.class)
                .setup()) {
            final FocusAwareCoordinator coordinator = new FocusAwareCoordinator(activity.get());
            activity.get().setContentView(coordinator);
            final FrameLayout child = new FrameLayout(activity.get());
            coordinator.addView(child, new CoordinatorLayout.LayoutParams(100, 40));
            final int size = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY);
            coordinator.measure(size, size);
            coordinator.layout(0, 0, 100, 100);

            assertTrue(coordinator.isAttachedToWindow());
            assertFalse(coordinator.isInTouchMode());
            assertTrue(child.getHeight() < coordinator.getHeight());
            coordinator.requestChildFocus(child, child);
            assertSame(child, coordinator.getFocusedChild());
        }
    }
}
