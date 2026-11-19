package org.schabi.newpipe.screenshot

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.ui.browse.BrowseLabels
import org.schabi.newpipe.ui.browse.BrowseLayout
import org.schabi.newpipe.ui.browse.BrowseResults
import org.schabi.newpipe.ui.browse.BrowseRow
import org.schabi.newpipe.ui.browse.BrowseStatus

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class BrowseScreenshotTest {
    @Test
    fun filteredBlack() = capture("browse-filtered-black", PvcThemeMode.Black, hideLive = true)

    @Test
    fun refused() = capture("browse-refused", PvcThemeMode.Light, status = BrowseStatus.Error)

    @Test
    fun empty() = capture("browse-empty", PvcThemeMode.Light, status = BrowseStatus.Empty)

    private fun capture(
        name: String,
        theme: PvcThemeMode,
        hideLive: Boolean = false,
        status: BrowseStatus = BrowseStatus.Results
    ) {
        val samples = listOf(
            BrowseRow(0, "Restoring a tabletop radio", "Workshop Notes", "YouTube", Color(0xFFC82939), "18:42", false, true),
            BrowseRow(1, "Field recording from the harbor", "Harbor Audio", "SoundCloud", Color(0xFFAA4A20), "Live", true, true),
            BrowseRow(2, "Evening electronics", "Archive channel", "Odysee", Color(0xFF9745A0), null, false, false)
        )
        RuntimeEnvironment.setFontScale(1f)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                PvcTheme(theme) {
                    BrowseResults(
                        rows = if (hideLive) samples.filter { it.live } else samples,
                        status = status,
                        layout = BrowseLayout.Adaptive,
                        labels = BrowseLabels(
                            "No results",
                            "No items match the display filter",
                            "Hide live streams",
                            "Load more",
                            "More options"
                        ),
                        hideLive = hideLive,
                        canLoadMore = true,
                        loadingMore = false,
                        generation = 0,
                        moreIcon = painterResource(R.drawable.ic_more_vert),
                        onHideLiveChanged = {},
                        onLoadMore = {},
                        onSelect = {},
                        onActions = {},
                        thumbnail = { row, modifier ->
                            androidx.compose.foundation.layout.Box(
                                modifier.background(
                                    MaterialTheme.colorScheme.secondaryContainer.copy(
                                        alpha = if (row.live) 0.65f else 1f
                                    )
                                )
                            )
                        },
                        error = { Text("This service refused to provide data.") }
                    )
                }
            }
        }
    }
}
