package org.schabi.newpipe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.schabi.newpipe.extractor.StreamingService.LinkType.CHANNEL;
import static org.schabi.newpipe.extractor.StreamingService.LinkType.PLAYLIST;
import static org.schabi.newpipe.extractor.StreamingService.LinkType.STREAM;

import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.provider.MediaStore;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.StreamingService.LinkType;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.util.urlfinder.UrlFinder;

/** Exercises the merged manifest and offline link classification without starting an activity. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 28)
public class RouterIntentFiltersTest {
    private static final String YOUTUBE_ID = "aB012345678";
    private static final String YOUTUBE_WATCH = "https://www.youtube.com/watch?v=" + YOUTUBE_ID;

    @Test
    public void youtubeWebAndLegacyRoutes() throws ExtractionException {
        assertViewRoute(YOUTUBE_WATCH, ServiceList.YouTube, STREAM);
        assertViewRoute("http://m.youtube.com/v/" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertViewRoute("https://youtu.be/" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertViewRoute("https://www.youtube-nocookie.com/embed/" + YOUTUBE_ID,
                ServiceList.YouTube, STREAM);
        assertViewRoute("https://www.youtube.com/attribution_link?u=%2Fwatch%3Fv%3D" + YOUTUBE_ID,
                ServiceList.YouTube, STREAM);
        assertViewRoute("https://hooktube.com/watch?v=" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertViewRoute("https://yewtu.be/watch?v=" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertViewRoute("https://y2u.be/" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertViewRoute("https://www.youtube.com/@routefixture", ServiceList.YouTube, CHANNEL);
    }

    @Test
    public void otherServicesAndLegacyRoutes() throws ExtractionException {
        assertViewRoute("http://m.soundcloud.com/routefixture/sample", ServiceList.SoundCloud,
                STREAM);
        assertViewRoute("https://on.soundcloud.com/RouteFixture", ServiceList.SoundCloud, STREAM);
        assertViewRoute("https://old.bitchute.com/api/beta9/selfembed/RouteTest123",
                ServiceList.Bitchute, STREAM);
        assertViewRoute("https://bitchute.com/torrent/fixture/RouteTest123.webtorrent",
                ServiceList.Bitchute, STREAM);
        assertViewRoute("https://www.bitchute.com/video/playlist?playlistId=RouteTest123",
                ServiceList.Bitchute, PLAYLIST);
        assertViewRoute("https://rumble.com/embed/u3.v1234/", ServiceList.Rumble, STREAM);
        assertViewRoute("https://www.rumble.com/shorts/v1234", ServiceList.Rumble, STREAM);
        assertViewRoute("https://odysee.com/sample:a", ServiceList.Odysee, STREAM);
        assertViewRoute("https://open.lbry.com/$/download/sample/a", ServiceList.Odysee, STREAM);
        assertViewRoute("https://lbry.tv/@routefixture:a", ServiceList.Odysee, CHANNEL);
        assertViewRoute("https://kick.com/routefixture", ServiceList.Kick, STREAM);
        assertViewRoute("https://www.kick.com/routefixture/videos", ServiceList.Kick, CHANNEL);
        assertViewRoute("https://kick.com/video/01234567-89ab-cdef-0123-456789abcdef",
                ServiceList.Kick, STREAM);
    }

    @Test
    public void mediaSearchNdefAndCustomSchemes() throws ExtractionException {
        assertMatches(urlIntent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, YOUTUBE_WATCH),
                true);
        assertMatches(urlIntent(NfcAdapter.ACTION_NDEF_DISCOVERED, YOUTUBE_WATCH), true);
        assertMatches(new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(MediaStore.EXTRA_MEDIA_TITLE, "Route fixture"), false);
        assertMatches(urlIntent(NfcAdapter.ACTION_NDEF_DISCOVERED, "https://example.test/watch"),
                false);
        assertViewRoute("vnd.youtube:" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertViewRoute("vnd.youtube.launch://" + YOUTUBE_ID, ServiceList.YouTube, STREAM);
        assertMatches(urlIntent(Intent.ACTION_VIEW, "ftp://www.youtube.com/watch?v=" + YOUTUBE_ID),
                false);
    }

    @Test
    public void sharesRequirePlainTextAndClassifyLinksFromExtraText() throws ExtractionException {
        final Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Route fixture " + YOUTUBE_WATCH);
        assertMatches(share, true);
        assertClassification(UrlFinder.firstUrlFromInput(share.getStringExtra(Intent.EXTRA_TEXT)),
                ServiceList.YouTube, STREAM);
        assertMatches(new Intent(share).setType("text/html"), false);
        assertMatches(new Intent(share).setAction(Intent.ACTION_SEND_MULTIPLE), false);
        assertMatches(new Intent(share).addCategory(Intent.CATEGORY_BROWSABLE), false);
    }

    @Test
    public void manifestMatchCanDifferFromClassification() throws ExtractionException {
        assertUnclassifiedView("https://www.youtube.com/watch?v=invalid", true);
        assertUnclassifiedView("https://soundcloud.com/discover/fixture/unsupported", true);
        assertUnclassifiedView("https://bitchute.com/video/short", true);
        assertUnclassifiedView("https://rumble.com/videos", true);
        assertUnclassifiedView("https://odysee.com/$/playlist/invalid", true);
        assertUnclassifiedView("https://kick.com/categories", true);
        assertUnclassifiedView("https://www.youtube.com.example.test/watch?v=" + YOUTUBE_ID,
                false);

        final String bareOdyseeClaim = "https://odysee.com/routefixture";
        assertMatches(urlIntent(Intent.ACTION_VIEW, bareOdyseeClaim), false);
        assertClassification(bareOdyseeClaim, ServiceList.Odysee, STREAM);
    }

    private static void assertViewRoute(final String url, final StreamingService service,
                                        final LinkType type) throws ExtractionException {
        assertMatches(urlIntent(Intent.ACTION_VIEW, url), true);
        assertClassification(url, service, type);
    }

    private static void assertUnclassifiedView(final String url, final boolean matches) {
        assertMatches(urlIntent(Intent.ACTION_VIEW, url), matches);
        assertThrows(url, ExtractionException.class, () -> NewPipe.getServiceByUrl(url));
    }

    private static void assertClassification(final String url, final StreamingService service,
                                             final LinkType type) throws ExtractionException {
        final StreamingService actualService = NewPipe.getServiceByUrl(url);
        assertEquals(url, service, actualService);
        assertEquals(url, type, actualService.getLinkTypeByUrl(url));
    }

    private static Intent urlIntent(final String action, final String url) {
        return new Intent(action, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
    }

    private static void assertMatches(final Intent intent, final boolean expected) {
        final Application app = RuntimeEnvironment.getApplication();
        final Intent implicitIntent = new Intent(intent).setPackage(app.getPackageName());
        final boolean matches = app.getPackageManager().queryIntentActivities(
                        implicitIntent, PackageManager.MATCH_DEFAULT_ONLY).stream()
                .anyMatch(result -> RouterActivity.class.getName().equals(result.activityInfo.name)
                        && result.activityInfo.exported);
        assertEquals(intent.toString(), expected, matches);
    }
}
