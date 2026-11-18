/*
 * SPDX-FileCopyrightText: 2018-2025 NewPipe contributors <https://newpipe.net>
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.database.playlist.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import io.reactivex.rxjava3.core.Flowable
import kotlinx.coroutines.flow.Flow
import org.schabi.newpipe.database.BasicDAO
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity

@Dao
interface PlaylistRemoteDAO : BasicDAO<PlaylistRemoteEntity> {

    @Query("SELECT * FROM remote_playlists")
    override fun getAll(): Flowable<List<PlaylistRemoteEntity>>

    @Query("DELETE FROM remote_playlists")
    override fun deleteAll(): Int

    @Query("SELECT * FROM remote_playlists WHERE service_id = :serviceId")
    override fun listByService(serviceId: Int): Flowable<List<PlaylistRemoteEntity>>

    @Query("SELECT * FROM remote_playlists WHERE uid = :playlistId")
    fun getPlaylist(playlistId: Long): Flowable<PlaylistRemoteEntity>

    @Query("SELECT * FROM remote_playlists WHERE url = :url AND service_id = :serviceId")
    fun getPlaylist(serviceId: Long, url: String?): Flowable<MutableList<PlaylistRemoteEntity>>

    @get:Query(ORDERED_REMOTE_PLAYLISTS)
    val playlists: Flowable<MutableList<PlaylistRemoteEntity>>

    @Query(ORDERED_REMOTE_PLAYLISTS)
    fun observePlaylists(): Flow<List<PlaylistRemoteEntity>>

    @Query(ORDERED_REMOTE_PLAYLISTS)
    fun getPlaylistsSync(): List<PlaylistRemoteEntity>

    @Query("SELECT uid FROM remote_playlists WHERE url = :url AND service_id = :serviceId")
    fun getPlaylistIdInternal(serviceId: Long, url: String?): Long?

    @Transaction
    fun upsert(playlist: PlaylistRemoteEntity): Long {
        val playlistId = getPlaylistIdInternal(playlist.serviceId.toLong(), playlist.url)

        if (playlistId == null) {
            return insert(playlist)
        } else {
            playlist.uid = playlistId
            update(playlist)
            return playlistId
        }
    }

    @Query("DELETE FROM remote_playlists WHERE uid = :playlistId")
    fun deletePlaylist(playlistId: Long): Int

    /** Refresh remote-owned fields without overwriting the user's bookmark order. */
    @Query(
        """
        UPDATE remote_playlists SET service_id = :serviceId, name = :name, url = :url,
            thumbnail_url = :thumbnailUrl, uploader = :uploader, stream_count = :streamCount
        WHERE uid = :playlistId
        """
    )
    fun updateMetadata(
        playlistId: Long,
        serviceId: Int,
        name: String?,
        url: String?,
        thumbnailUrl: String?,
        uploader: String?,
        streamCount: Long?
    ): Int

    @Query("UPDATE remote_playlists SET display_index = :displayIndex WHERE uid = :playlistId")
    fun updateDisplayIndex(playlistId: Long, displayIndex: Long): Int
}

private const val ORDERED_REMOTE_PLAYLISTS = "SELECT * FROM remote_playlists ORDER BY display_index"
