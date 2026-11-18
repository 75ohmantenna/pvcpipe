/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package us.shandian.giga.service

import android.net.Uri
import android.os.Build
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.App
import org.schabi.newpipe.settings.export.PendingDatabaseRestore
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.get.sqlite.FinishedMissionStore
import us.shandian.giga.util.Utility

/** Seeds synthetic download state before restoring the frozen library archive. */
class LegacyRestoreDownloadsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.filesDir, "legacy-restore-media")
    private val pendingDirectory = File(context.filesDir, "pending_downloads")
    private val finishedMedia = File(directory, "legacy-restore-finished.bin")
    private val pendingMedia = File(directory, "legacy-restore-pending.bin")
    private val checkpoint = File(pendingDirectory, "1700000000002")
    private val finishedTimestamp = 1700000000001L
    private val pendingTimestamp = 1700000000002L
    private val finishedBytes = "finished fixture".toByteArray()
    private val pendingBytes = "pending fixture".toByteArray()

    @Test
    fun runPhase() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("restoreDisposable") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(Build.VERSION.SDK_INT in setOf(34, 37))
        check(context.packageName == "org.seventyfiveohmantenna.pvcpipe.debug")
        val nonce = requireNotNull(arguments.getString("restoreNonce"))
        check(nonce.matches(Regex("[a-f0-9]{32}")))
        check(File(context.filesDir, "restore-emulator-allow").readText() == nonce)
        assertTrue(context.applicationContext is App)

        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        when (arguments.getString("restorePhase")) {
            "seed" -> {
                assertFalse(preferences.contains("legacy_fixture_note"))
                seed()
            }

            "verify" -> {
                assertEquals("synthetic-only", preferences.getString("legacy_fixture_note", null))
                assertFalse(PendingDatabaseRestore.hasPending(context.getDatabasePath("newpipe.db").toPath()))
                verify()
            }

            else -> error("Unknown legacy restore phase")
        }
    }

    private fun seed() {
        assertTrue(directory.mkdir())
        assertTrue(pendingDirectory.isDirectory || pendingDirectory.mkdir())
        assertTrue(pendingDirectory.list()!!.isEmpty())
        finishedMedia.writeBytes(finishedBytes)
        pendingMedia.writeBytes(pendingBytes)
        FinishedMissionStore(context).use { store ->
            store.readableDatabase.rawQuery("SELECT COUNT(*) FROM finished_missions", null).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(0, rows.getInt(0))
            }
            assertTrue(store.addFinishedMission(mission(finishedMedia, finishedTimestamp)))
        }
        val pending = mission(pendingMedia, pendingTimestamp)
        pending.errCode = DownloadMission.ERROR_POSTPROCESSING_HOLD
        assertTrue(Utility.writeToFile(checkpoint, pending))
        verify()
    }

    private fun verify() {
        FinishedMissionStore(context).use { store ->
            store.readableDatabase.rawQuery("SELECT timestamp, path, bytes_downloaded FROM finished_missions", null).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(finishedTimestamp, rows.getLong(0))
                assertEquals(Uri.fromFile(finishedMedia).toString(), rows.getString(1))
                assertEquals(finishedBytes.size.toLong(), rows.getLong(2))
                assertFalse(rows.moveToNext())
            }
        }
        val pending = requireNotNull(Utility.readFromFile<DownloadMission>(checkpoint))
        assertEquals(pendingTimestamp, pending.timestamp)
        assertEquals(DownloadMission.ERROR_POSTPROCESSING_HOLD, pending.errCode)
        assertFalse(pending.enqueued)
        assertArrayEquals(finishedBytes, finishedMedia.readBytes())
        assertArrayEquals(pendingBytes, pendingMedia.readBytes())
    }

    private fun mission(media: File, time: Long): DownloadMission {
        val source = "https://fixture.invalid/downloads/$time"
        val storage = StoredFileHelper(context, Uri.fromFile(media), "application/octet-stream")
        return DownloadMission(arrayOf(source), storage, 'v', null).apply {
            timestamp = time
            this.source = source
            length = media.length()
            enqueued = false
        }
    }
}
