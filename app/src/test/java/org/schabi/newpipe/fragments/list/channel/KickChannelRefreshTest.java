package org.schabi.newpipe.fragments.list.channel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mockStatic;

import android.app.Application;
import android.os.Bundle;
import android.os.Parcel;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.viewpager.widget.ViewPager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.services.kick.KickClipFilters;
import org.schabi.newpipe.settings.SettingsPreferences;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.StateSaver;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.core.Single;

/** Exercises the production pager, refresh and bundle fallback with deterministic metadata. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34)
public class KickChannelRefreshTest {
    private static final int SERVICE = ServiceList.Kick.getServiceId();
    private static final String URL = "https://kick.com/example/videos";

    @Before
    public void initializeApplicationState() {
        SettingsPreferences.initialize(RuntimeEnvironment.getApplication());
        StateSaver.init(RuntimeEnvironment.getApplication());
    }

    @Test
    public void parentRefreshRetainsFiltersAfterDestroyingOldChildren() throws Exception {
        try (Harness harness = new Harness();
             MockedStatic<ExtractorHelper> extraction = mockStatic(ExtractorHelper.class)) {
            extraction.when(() -> ExtractorHelper.getChannelInfo(SERVICE, URL, true))
                    .thenReturn(Single.never());
            final ChannelTabFragment previous = harness.selectClips();
            previous.tabHandler = selectedFilters();
            final String oldTag = previous.getTag();

            harness.fragment.startLoading(true);
            assertEquals(0, harness.pager.getAdapter().getCount());
            assertNull(harness.fragment.getChildFragmentManager().findFragmentByTag(oldTag));

            harness.completeMetadataLoad();
            assertEquals(2, harness.pager.getCurrentItem());
            assertFilters(harness.clips().tabHandler);
        }
    }

    @Test
    public void parentSavedStateRestoresFiltersWithoutOldChildren() throws Exception {
        final Bundle saved = new Bundle();
        try (Harness original = new Harness()) {
            original.selectClips().tabHandler = selectedFilters();
            original.fragment.saveFragmentState(saved);
        }

        // The older bundle format stores the pager position and lightweight filter handler.
        saved.putInt("LastTab", 2);
        final Parcel parcel = Parcel.obtain();
        try {
            parcel.writeBundle(saved);
            parcel.setDataPosition(0);
            try (Harness restored = new Harness()) {
                restored.fragment.restoreFragmentState(parcel.readBundle(
                        ChannelFragment.class.getClassLoader()));
                restored.fragment.onRestoreInstanceState(saved);
                restored.completeMetadataLoad();
                assertEquals(2, restored.pager.getCurrentItem());
                assertFilters(restored.clips().tabHandler);
            }
        } finally {
            parcel.recycle();
        }
    }

    private static ListLinkHandler selectedFilters() throws Exception {
        return ServiceList.Kick.getChannelTabLHFactory().fromQuery("example",
                List.of(ChannelTabs.CLIPS), KickClipFilters.fromValues("views", "week"));
    }

    private static void assertFilters(final ListLinkHandler handler) throws Exception {
        assertEquals("views", KickClipFilters.sort(handler.getSortFilter()));
        assertEquals("week", KickClipFilters.time(handler.getSortFilter()));
        assertEquals("https://kick.com/example/clips?sort=views&range=week", handler.getUrl());
    }

    private static final class Harness implements AutoCloseable {
        private final ActivityController<AppCompatActivity> controller;
        private final ViewPager pager;
        private final FixtureChannel fragment = new FixtureChannel();

        Harness() {
            controller = Robolectric.buildActivity(AppCompatActivity.class);
            controller.get().setTheme(R.style.LightTheme);
            final AppCompatActivity activity = controller.setup().get();
            final FrameLayout container = new FrameLayout(activity);
            container.setId(View.generateViewId());
            activity.setContentView(container);
            activity.getSupportFragmentManager().beginTransaction()
                    .add(container.getId(), fragment)
                    .commitNow();
            pager = fragment.requireView().findViewById(R.id.view_pager);
        }

        void completeMetadataLoad() throws Exception {
            final ChannelInfo info = new ChannelInfo(SERVICE, "example", URL, URL, "Example");
            final List<ListLinkHandler> handlers = new ArrayList<>();
            for (final var tab : List.of(ChannelTabs.VIDEOS, ChannelTabs.LIVESTREAMS,
                    ChannelTabs.CLIPS)) {
                handlers.add(ServiceList.Kick.getChannelTabLHFactory().fromQuery("example",
                        List.of(tab), List.of()));
            }
            info.setTabs(handlers);
            fragment.handleResult(info);
        }

        ChannelTabFragment selectClips() throws Exception {
            completeMetadataLoad();
            pager.setCurrentItem(2, false);
            pager.measure(View.MeasureSpec.makeMeasureSpec(393, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(680, View.MeasureSpec.EXACTLY));
            pager.layout(0, 0, 393, 680);
            final ChannelTabFragment child = clips();
            assertTrue(child.isAdded());
            return child;
        }

        ChannelTabFragment clips() {
            final var adapter = (androidx.fragment.app.FragmentPagerAdapter) pager.getAdapter();
            return (ChannelTabFragment) adapter.getItem(2);
        }

        @Override
        public void close() {
            controller.close();
        }
    }

    public static final class FixtureChannel extends ChannelFragment {
        public FixtureChannel() {
            serviceId = SERVICE;
            name = "Example";
            url = URL;
        }

        @Override
        protected void doInitialLoadLogic() {
            // Deliver fixed metadata after the host has attached.
        }

        @Override
        protected ChannelTabFragment createChannelTab(final ListLinkHandler handler) {
            return new FixtureTab(handler);
        }
    }

    public static final class FixtureTab extends ChannelTabFragment {
        FixtureTab(final ListLinkHandler handler) {
            serviceId = SERVICE;
            channelName = "Example";
            tabHandler = handler;
        }

        @Override
        protected void doInitialLoadLogic() {
            // The parent owns the client state under test.
        }
    }
}
