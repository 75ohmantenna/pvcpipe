/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.screenshot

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
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.local.library.LibraryAction
import org.schabi.newpipe.local.library.LibraryData
import org.schabi.newpipe.local.library.LibraryLayout
import org.schabi.newpipe.local.library.LibraryList
import org.schabi.newpipe.local.library.LibraryRow

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class LibraryScreensScreenshotTest {
    @Test
    fun bookmarksLight() = capture("bookmarks-light") { Bookmarks(false) }

    @Test
    fun bookmarksDark() = capture("bookmarks-dark", PvcThemeMode.Dark) { Bookmarks(false) }

    @Test
    fun bookmarksLargeText() = capture("bookmarks-large-text", fontScale = 2f) { Bookmarks(false) }

    @Test
    @Config(qualifiers = TABLET)
    fun bookmarksTablet() = capture("bookmarks-tablet") { Bookmarks(true) }

    @Test
    fun editorLight() = capture("playlist-editor-light") { Editor() }

    @Test
    fun editorDark() = capture("playlist-editor-dark", PvcThemeMode.Dark) { Editor() }

    @Test
    fun editorLargeText() = capture("playlist-editor-large-text", fontScale = 2f) { Editor() }

    @Test
    @Config(qualifiers = TABLET)
    fun editorTablet() = capture("playlist-editor-tablet") { Editor() }

    @Test
    fun historyLight() = capture("history-light") { History() }

    @Test
    fun historyDark() = capture("history-dark", PvcThemeMode.Dark) { History() }

    @Test
    fun historyLargeText() = capture("history-large-text", fontScale = 2f) { History() }

    @Test
    @Config(qualifiers = TABLET)
    fun historyTablet() = capture("history-tablet") { History() }

    @Test
    fun bookmarksEmpty() = capture("bookmarks-empty") {
        LibraryList("Bookmarked playlists", LibraryData.Ready(emptyList()), R.string.no_playlist_bookmarked_yet)
    }

    @Test
    fun historyError() = capture("history-error", PvcThemeMode.Black) {
        LibraryList("Watch history", LibraryData.Failed, R.string.library_empty_history)
    }

    @Composable
    private fun Bookmarks(selection: Boolean) {
        LibraryLayout(
            showDetail = selection,
            primary = { expanded ->
                LibraryList(
                    "Bookmarked playlists",
                    LibraryData.Ready(
                        listOf(
                            LibraryRow("local", "Weekend listening", "3 videos", "Local playlist", playlist = true, selected = selection && expanded, open = {}),
                            LibraryRow("remote", "Studio sessions", "24 tracks", "SoundCloud", playlist = true, open = {}),
                            LibraryRow("archived", "Documentary archive", "12 videos", "YouTube", playlist = true, open = {})
                        ).map { it.copy(actions = listOf(LibraryAction(R.string.delete) {}), sourceAccent = accent(it.source)) }
                    ),
                    R.string.no_playlist_bookmarked_yet,
                    filter = true,
                    primaryActions = listOf(
                        LibraryAction(R.string.enable_watch_history_title) {},
                        LibraryAction(R.string.downloads) {}
                    )
                )
            }
        ) { Editor(closeDetail = {}) }
    }

    @Composable
    private fun Editor(closeDetail: (() -> Unit)? = null) {
        LibraryList(
            "Weekend listening",
            LibraryData.Ready(fixtureStreams),
            R.string.library_empty_playlist,
            summary = "3 videos · 24:08",
            filter = true,
            headerActions = listOf(LibraryAction(R.string.rename_playlist) {}),
            primaryActions = listOf(LibraryAction(R.string.play_all) {}),
            closeDetail = closeDetail
        )
    }

    @Composable
    private fun History() {
        LibraryList(
            "Watch history",
            LibraryData.Ready(
                fixtureStreams.take(2).mapIndexed { index, row ->
                    row.copy(detail = "${row.detail} · ${index + 2} plays")
                }
            ),
            R.string.library_empty_history,
            summary = "Last Played",
            filter = true,
            headerActions = listOf(LibraryAction(R.string.title_most_played) {}),
            primaryActions = listOf(LibraryAction(R.string.play_all) {})
        )
    }

    private fun capture(
        name: String,
        mode: PvcThemeMode = PvcThemeMode.Light,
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

    companion object {
        private const val TABLET = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi"
        private fun accent(source: String?) = when (source) {
            "YouTube" -> Color(0xFFB53435)
            "SoundCloud" -> Color(0xFFAB510C)
            else -> null
        }

        private val fixtureStreams = listOf(
            LibraryRow("0", "An introduction to field recording", "Studio Notes · 8:44", "YouTube", progress = 0.35f),
            LibraryRow("1", "Notes from the harbour", "Coastline Audio · 6:40", "SoundCloud", progress = 1f),
            LibraryRow("2", "An introduction to field recording", "Studio Notes · 8:44", "YouTube", progress = 0.35f)
        ).map { it.copy(open = {}, showOptions = {}, sourceAccent = accent(it.source)) }
    }
}
