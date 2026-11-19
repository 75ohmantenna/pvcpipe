package org.schabi.newpipe.ui.feed

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class FeedSubscriptionsScreenshotTest {
    @Test
    fun feedLight() = capture("feed-light", PvcThemeMode.Light) { SampleFeed() }

    @Test
    fun feedDark() = capture("feed-dark", PvcThemeMode.Dark) { SampleFeed() }

    @Test
    fun feedLargeText() = capture("feed-large-text", PvcThemeMode.Light, 2f) { SampleFeed() }

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun feedTablet() = capture("feed-black-tablet", PvcThemeMode.Black) { SampleFeed(layout = FeedLayout.Grid) }

    @Test
    fun feedEmpty() = capture("feed-empty", PvcThemeMode.Light) { SampleFeed(state = sampleFeed.copy(rows = emptyList())) }

    @Test
    fun feedRefreshing() = capture("feed-refreshing", PvcThemeMode.Light) {
        SampleFeed(state = sampleFeed.copy(refresh = FeedProgress("2/5", 0.4f)))
    }

    @Test
    fun feedFailureWithCachedRows() = capture("feed-error", PvcThemeMode.Light) {
        SampleFeed(state = sampleFeed.copy(error = "Error loading feed"))
    }

    @Test
    fun feedVisibilityOptions() = capture("feed-visibility", PvcThemeMode.Light) {
        SampleFeed()
        FeedVisibilityDialog(
            title = "Show the following streams",
            accept = "OK",
            cancel = "Cancel",
            labels = listOf("Fully watched", "Partially watched", "Upcoming"),
            initial = booleanArrayOf(true, false, true),
            onSave = {},
            onClose = {}
        )
    }

    @Test
    fun subscriptionsLight() = capture("subscriptions-light", PvcThemeMode.Light) { SampleSubscriptions() }

    @Test
    fun subscriptionsDark() = capture("subscriptions-dark", PvcThemeMode.Dark) { SampleSubscriptions() }

    @Test
    fun subscriptionsLargeText() = capture("subscriptions-large-text", PvcThemeMode.Light, 2f) { SampleSubscriptions() }

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun subscriptionsTablet() = capture("subscriptions-black-tablet", PvcThemeMode.Black) {
        SampleSubscriptions(state = sampleSubscriptions.copy(grid = true, groupGrid = true))
    }

    @Test
    fun subscriptionsEmpty() = capture("subscriptions-empty", PvcThemeMode.Light) {
        SampleSubscriptions(state = sampleSubscriptions.copy(groups = sampleSubscriptions.groups.take(1), sections = emptyList()))
    }

    @Test
    fun subscriptionsFailure() = capture("subscriptions-error", PvcThemeMode.Light) {
        SampleSubscriptions(state = sampleSubscriptions.copy(sections = emptyList(), error = "Could not load subscriptions"))
    }

    @Test
    fun subscriptionGroupEditor() = capture("subscriptions-group-editor", PvcThemeMode.Light) {
        SampleSubscriptions()
        SubscriptionGroupEditor(
            initialName = "Audio",
            initialIcon = 1,
            initialMembers = setOf(2),
            editing = true,
            icons = mapOf(1 to "Music", 2 to "Education"),
            channels = listOf(GroupEditorChannel(1, "Woodshop Notes", false), GroupEditorChannel(2, "Transit Tapes", false)),
            labels = GroupEditorLabels(
                "Edit group", "Name", "Choose group icon", "Search",
                "Show only ungrouped subscriptions", "No subscription selected",
                "Done", "Cancel", "Delete group", "Do you want to delete this group?"
            ),
            onSave = { _, _, _ -> },
            onDelete = {},
            onClose = {}
        )
    }

    private fun capture(name: String, mode: PvcThemeMode, fontScale: Float = 1f, content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                PvcTheme(mode, content = content)
            }
        }
    }
}

internal val sampleFeed = FeedScreenState(
    rows = listOf(
        FeedRow(1, "Testing a portable antenna", "YouTube", "Workshop Bench · 2 hours ago · 14:35", null, accent = Color(0xFFCC0000)),
        FeedRow(2, "Night trains through the valley", "Rumble", "Rail Window · 3 hours ago · 21:02", null, 0.35f, accent = Color(0xFF638900)),
        FeedRow(3, "Field recordings under the bridge", "SoundCloud", "Transit Tapes · 1 day ago · 34:15", null, accent = Color(0xFFB45621))
    ),
    updated = "Feed last updated: 2 hours ago",
    groups = listOf(FeedGroupChoice(-1, "All"), FeedGroupChoice(1, "Workshop")),
    groupId = -1
)

internal val sampleSubscriptions = SubscriptionsScreenState(
    groups = listOf(
        SubscriptionGroup(-1, "All", 0, false),
        SubscriptionGroup(1, "Field recordings", 0),
        SubscriptionGroup(2, "Workshop", 0)
    ),
    sections = listOf(
        SubscriptionSection(
            "0",
            "YouTube",
            listOf(SubscriptionRow(1, "Workshop Bench", "YouTube", null, Color(0xFFCC0000), "24K subscribers"))
        ),
        SubscriptionSection(
            "1",
            "SoundCloud",
            listOf(SubscriptionRow(2, "Transit Tapes", "SoundCloud", null, Color(0xFFB45621), "1.2K subscribers"))
        )
    )
)

@Composable
internal fun SampleFeed(
    state: FeedScreenState = sampleFeed,
    layout: FeedLayout = FeedLayout.List,
    onRefresh: () -> Unit = {},
    onCancel: () -> Unit = {},
    onFilter: () -> Unit = {},
    onStream: (Long) -> Unit = {}
) = FeedScreen(
    state = state,
    labels = FeedScreenLabels(
        "Refresh feed",
        "Cancel refresh",
        "Show/hide streams",
        "Subscriptions",
        "New feed items",
        "No feed items to show",
        "Stream actions",
        "Feed group"
    ),
    actions = FeedActions(onRefresh, onCancel, onFilter, {}, onStream, {}, {}, {}),
    layout = layout
)

@Composable
internal fun SampleSubscriptions(state: SubscriptionsScreenState = sampleSubscriptions) = SubscriptionsScreen(
    state = state,
    labels = SubscriptionsScreenLabels(
        "Channel groups", "Subscriptions", "New group", "Reorder groups", "Show channel groups as grid",
        "Display options", "Import from", "Export subscriptions", "Import subscriptions to get started",
        "No matching subscriptions", "Channel actions", "Edit group"
    ),
    actions = SubscriptionsActions({}, {}, {}, {}, {}, {}, {}, {}, {}),
    imports = listOf(SubscriptionTransferOption("Previous export") {})
)
