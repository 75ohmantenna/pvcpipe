package org.schabi.newpipe.screenshot

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor.NO_AGE_LIMIT
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.fragments.detail.DetailAction
import org.schabi.newpipe.fragments.detail.DetailTabs
import org.schabi.newpipe.fragments.detail.StreamDescription
import org.schabi.newpipe.fragments.detail.StreamDetailHeaderContent
import org.schabi.newpipe.fragments.detail.StreamDetailMetadata
import org.schabi.newpipe.fragments.list.comments.CommentPane
import org.schabi.newpipe.fragments.list.comments.CommentPaneStatus
import org.schabi.newpipe.fragments.list.comments.CommentRow
import org.schabi.newpipe.fragments.list.videos.RelatedAutoplayToggle

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class StreamDetailScreenshotTest {
    @Test
    fun detailLight() = captureDetail("stream-detail-light", PvcThemeMode.Light)

    @Test
    fun detailDark() = captureDetail("stream-detail-dark", PvcThemeMode.Dark)

    @Test
    fun detailLargeText() = captureDetail("stream-detail-large-text", PvcThemeMode.Light, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w1024dp-h800dp-land-notnight-mdpi")
    fun detailTablet() = captureDetail("stream-detail-tablet", PvcThemeMode.Black, expandedWidth = true)

    @Test
    fun repliesLight() = capture("comment-replies-light", PvcThemeMode.Light) {
        RepliesFixture()
    }

    @Test
    fun repliesDark() = capture("comment-replies-dark", PvcThemeMode.Dark) {
        RepliesFixture()
    }

    @Test
    fun repliesLargeText() = capture("comment-replies-large-text", PvcThemeMode.Light, 2f) {
        RepliesFixture()
    }

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun repliesTablet() = capture("comment-replies-tablet", PvcThemeMode.Black) {
        RepliesFixture()
    }

    @Test
    fun commentsDisabled() = capture("comments-disabled-light", PvcThemeMode.Light) {
        CommentPane(CommentPaneStatus.Empty, "Comments are disabled", rememberLazyListState(), count = 0) {}
    }

    @Test
    fun descriptionLargeText() {
        val url = "https://example.com/fixture"
        val info = StreamInfo(0, url, url, StreamType.VIDEO_STREAM, "fixture", "Workshop notes", NO_AGE_LIMIT).apply {
            description = Description("Testing the alignment and replacing the power lead.", Description.PLAIN_TEXT)
            category = "Electronics"
            tags = listOf("radio", "restoration", "electronics")
        }
        capture("stream-description-large-text", PvcThemeMode.Light, 2f) {
            StreamDescription(info, onTagClick = {})
        }
    }

    private fun captureDetail(
        name: String,
        mode: PvcThemeMode,
        fontScale: Float = 1f,
        expandedWidth: Boolean = false
    ) = capture(name, mode, fontScale) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(2f)) {
                Box(Modifier.fillMaxWidth().height(210.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, tint = Color.White)
                }
                StreamDetailHeaderContent(
                    title = "Restoring a tabletop radio",
                    details = StreamDetailMetadata(
                        channel = "Workshop Notes",
                        channelDetail = "28K subscribers",
                        avatar = emptyList(),
                        uploaderAvatar = emptyList(),
                        viewCount = "12,300 views",
                        likes = "256",
                        dislikes = "8",
                        votesDisabled = false,
                        actions = listOf(
                            DetailAction.PLAYLIST,
                            DetailAction.AUDIO,
                            DetailAction.POPUP,
                            DetailAction.DOWNLOAD,
                            DetailAction.SHARE,
                            DetailAction.BROWSER
                        )
                    ),
                    expanded = false,
                    hidden = false,
                    onAction = {},
                    onLongAction = {},
                    onShowAppendTip = {}
                )
                DetailTabs(
                    listOf(
                        R.string.comments_tab_description,
                        R.string.related_items_tab_description,
                        R.string.description_tab_description
                    ),
                    selected = 0,
                    onSelect = {}
                )
                CommentPane(CommentPaneStatus.Results, "", rememberLazyListState(), count = 2) { index ->
                    FixtureComment(comment(index))
                }
            }
            if (expandedWidth) {
                Column(Modifier.weight(1f)) {
                    RelatedAutoplayToggle(checked = true, onChange = {})
                    HorizontalDivider()
                }
            }
        }
    }

    @Composable
    private fun RepliesFixture() {
        CommentPane(
            status = CommentPaneStatus.Results,
            emptyLabel = "",
            state = rememberLazyListState(),
            count = 2,
            header = { FixtureComment(comment(0), parent = true) },
            backLabel = "2 replies",
            onBack = {}
        ) { index ->
            FixtureComment(comment(index + 1))
        }
    }

    @Composable
    private fun FixtureComment(item: CommentsInfoItem, parent: Boolean = false) {
        CommentRow(item, parent, onReplies = {}, onSelect = {}, onAuthor = {})
    }

    private fun comment(index: Int) = CommentsInfoItem(0, "https://example.com/fixture", index.toString()).apply {
        commentId = "thread-$index"
        uploaderName = listOf("Avery", "Morgan", "Riley")[index]
        textualUploadDate = "2 days ago"
        commentText = Description(
            listOf(
                "The set sounds great again. Did you replace the original paper capacitors?",
                "The old ones were leaking, so I changed the whole set.",
                "Thanks for showing the tuning steps."
            )[index],
            Description.PLAIN_TEXT
        )
        likeCount = 16 - index * 7
        isPinned = index == 0
        isHeartedByUploader = index == 0
        if (index == 0) {
            replyCount = 2
            replies = Page("https://example.com/replies")
        }
    }

    private fun capture(
        name: String,
        mode: PvcThemeMode,
        fontScale: Float = 1f,
        content: @Composable () -> Unit
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                PvcTheme(mode, content = content)
            }
        }
    }
}
