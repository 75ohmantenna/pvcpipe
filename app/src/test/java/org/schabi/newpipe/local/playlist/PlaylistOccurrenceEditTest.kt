/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.playlist

import android.app.Application
import androidx.room.Room
import io.reactivex.rxjava3.schedulers.TestScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [34])
class PlaylistOccurrenceEditTest {
    private lateinit var database: AppDatabase
    private lateinit var writes: TestScheduler
    private lateinit var manager: LocalPlaylistManager

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        writes = TestScheduler()
        manager = LocalPlaylistManager(database, writes)
    }

    @After
    fun cleanup() = database.close()

    @Test
    fun editTargetsTheChosenDuplicateAndPreservesAnAcceptedAppend() {
        val streams = (1..4).map(::stream)
        val playlist = database.playlistDAO().insert(PlaylistEntity(name = "fixture", isThumbnailPermanent = false, thumbnailStreamId = -1, displayIndex = 0))
        val ids = listOf(streams[0].uid, streams[1].uid, streams[0].uid, streams[2].uid)
        database.playlistStreamDAO().insertAll(ids.mapIndexed { index, id -> PlaylistStreamEntity(playlist, id, index) })
        val visible = read(playlist)
        assertEquals(ids, visible.map(PlaylistStreamEntry::streamId))

        val append = manager.appendToPlaylist(playlist, listOf(streams[3])).test()
        val delete = manager.editOccurrence(playlist, visible, 2, null).test()
        delete.dispose()
        writes.triggerActions()
        append.assertComplete().assertNoErrors()
        assertOrder(playlist, streams)

        val reorderedFrom = read(playlist)
        val move = manager.editOccurrence(playlist, reorderedFrom, 1, 2).test()
        writes.triggerActions()
        move.assertComplete().assertNoErrors()
        val reordered = listOf(streams[0], streams[2], streams[1], streams[3])
        assertOrder(playlist, reordered)

        val stale = manager.editOccurrence(playlist, reorderedFrom, 2, null).test()
        writes.triggerActions()
        stale.assertError(IllegalStateException::class.java)
        assertOrder(playlist, reordered)
    }

    private fun read(playlist: Long) = runBlocking {
        withTimeout(10_000) { database.playlistStreamDAO().observeOrderedStreams(playlist).first() }
    }

    private fun assertOrder(playlist: Long, streams: List<StreamEntity>) {
        val rows = read(playlist)
        assertEquals(streams.map(StreamEntity::uid), rows.map(PlaylistStreamEntry::streamId))
        assertEquals(streams.indices.toList(), rows.map(PlaylistStreamEntry::joinIndex))
    }

    private fun stream(index: Int) = StreamEntity(
        serviceId = 0,
        url = "https://example.invalid/stream/$index",
        title = "stream-$index",
        streamType = StreamType.VIDEO_STREAM,
        duration = 120,
        uploader = "fixture"
    ).apply { uid = database.streamDAO().insert(this) }
}
