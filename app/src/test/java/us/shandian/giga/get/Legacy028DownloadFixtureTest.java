/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.get;

import android.app.Application;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.schabi.newpipe.streams.io.StoredFileHelper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import us.shandian.giga.util.Utility;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNotNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, application = Application.class, sdk = 34)
public class Legacy028DownloadFixtureTest {
    private static final String BASE = "https://download.fixture.invalid/";
    private static final String ETAG = "\"pvcpipe-fixture-b1\"";
    private static final String MIME_TYPE = "application/octet-stream";
    private static final String PARTIAL_URI = "file:///pvcpipe-fixture/partial.bin";
    private static final String DELETION_URI = "file:///pvcpipe-fixture/deletion.bin";
    private static final String PARTIAL_CHECKPOINT = "1700000001000";
    private static final String DELETION_CHECKPOINT = "1700000002000";
    private static final int FIRST_LENGTH = 16;
    private static final int SECOND_LENGTH = 128;
    private static final int SAVED_OFFSET = 37;
    private static final int UNSAVED_LENGTH = 8;
    private static final String RESOURCE_DIRECTORY = "/legacy/0.2.8/downloads/";

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void generateFrozenCheckpoints() throws Exception {
        final String outputPath = System.getenv("PVCPIPE_LEGACY_028_DOWNLOADS");
        assumeNotNull(outputPath);
        final Path output = Path.of(outputPath);
        assertTrue(output.isAbsolute());
        Files.createDirectory(output);

        final DownloadMission partial = new DownloadMission(
                new String[]{BASE + "a", BASE + "b"}, storage(Uri.parse(PARTIAL_URI)), 'v', null);
        partial.timestamp = Long.parseLong(PARTIAL_CHECKPOINT);
        partial.source = BASE + "watch";
        partial.current = 1;
        partial.offsets[1] = FIRST_LENGTH;
        partial.length = SECOND_LENGTH;
        partial.blocks = new int[0];
        partial.threadCount = 1;
        partial.enqueued = false;

        final HttpURLConnection headers = mock(HttpURLConnection.class);
        when(headers.getURL()).thenReturn(URI.create(BASE + "b").toURL());
        when(headers.getHeaderField("ETag")).thenReturn(ETAG);
        partial.bindInitializedRepresentation(headers);
        partial.fallbackResumeOffset = SAVED_OFFSET;
        partial.done = FIRST_LENGTH + SAVED_OFFSET + UNSAVED_LENGTH;
        partial.metadata = output.resolve(PARTIAL_CHECKPOINT).toFile();
        assertTrue(partial.writeThisToFile());
        Files.write(output.resolve("partial.bin"), partialMedia());

        final File deletedMedia = folder.newFile("deletion.bin");
        Files.write(deletedMedia.toPath(), new byte[]{1, 2, 3});
        final DownloadMission deletion = spy(new DownloadMission(
                new String[]{BASE + "deleted"}, storage(Uri.fromFile(deletedMedia)), 'v', null));
        deletion.timestamp = Long.parseLong(DELETION_CHECKPOINT);
        deletion.source = BASE + "watch-deleted";
        deletion.metadata = folder.getRoot().toPath().resolve(DELETION_CHECKPOINT).toFile();
        doReturn(false).when(deletion).deleteMetadata();

        assertFalse(deletion.delete());
        assertFalse(deletedMedia.exists());
        assertTrue(deletion.isDeletionPending());
        assertTrue(deletion.mediaDeleted);
        assertTrue(deletion.metadata.isFile());

        // Keep the deletion state and store a portable path with no local identifiers.
        deletion.storage = storage(Uri.parse(DELETION_URI));
        deletion.metadata = output.resolve(DELETION_CHECKPOINT).toFile();
        assertTrue(deletion.writeThisToFile());
    }

    @Test
    public void partialReadbackUsesSavedPositionsAndValidator() throws Exception {
        final DownloadMission mission = readCheckpoint(PARTIAL_CHECKPOINT);
        assertEquals(Long.parseLong(PARTIAL_CHECKPOINT), mission.timestamp);
        assertEquals(PARTIAL_URI, StoredFileHelper.deserialize(
                mission.storage, RuntimeEnvironment.getApplication()).getUri().toString());
        assertEquals(BASE + "b", mission.urls[mission.current]);
        assertEquals(1, mission.current);
        assertArrayEquals(new long[]{0, FIRST_LENGTH}, mission.offsets);
        assertEquals(SECOND_LENGTH, mission.length);
        assertArrayEquals(new int[0], mission.blocks);
        assertEquals(SAVED_OFFSET, mission.fallbackResumeOffset);
        assertEquals(61, mission.done);
        assertFalse(mission.running);
        assertFalse(mission.enqueued);
        assertFalse(mission.isDeletionPending());

        mission.restoreProgress();
        assertEquals(53, mission.done);
        assertArrayEquals(partialMedia(), verifiedResource("partial.bin"));

        final HttpURLConnection request =
                mission.openConnection(false, mission.fallbackResumeOffset, -1);
        assertEquals("bytes=37-", request.getRequestProperty("Range"));
        assertEquals(ETAG, request.getRequestProperty("If-Range"));
    }

    @Test
    public void deletionRetryRetiresCheckpointAndPreservesReusedPath() throws Exception {
        final DownloadMission mission = readCheckpoint(DELETION_CHECKPOINT);
        assertEquals(Long.parseLong(DELETION_CHECKPOINT), mission.timestamp);
        assertEquals(DELETION_URI, StoredFileHelper.deserializeForDeletion(
                mission.storage, RuntimeEnvironment.getApplication()).getUri().toString());
        assertTrue(mission.isDeletionPending());
        assertTrue(mission.mediaDeleted);
        assertFalse(mission.enqueued);

        // A new file can reuse the path after the previous file was deleted.
        final File reused = folder.newFile("deletion.bin");
        final byte[] replacement = new byte[]{7, 8, 9};
        Files.write(reused.toPath(), replacement);
        mission.storage = storage(Uri.fromFile(reused));
        mission.metadata = new File(folder.getRoot(), DELETION_CHECKPOINT);
        mission.threads = new Thread[0];
        mission.mHandler = new Handler(Looper.getMainLooper());
        final File checkpoint = mission.metadata;
        assertTrue(mission.delete());
        assertFalse(checkpoint.exists());
        assertArrayEquals(replacement, Files.readAllBytes(reused.toPath()));
    }

    private DownloadMission readCheckpoint(final String filename) throws Exception {
        final File checkpoint = new File(folder.getRoot(), filename);
        Files.write(checkpoint.toPath(), verifiedResource(filename));
        final DownloadMission mission = Utility.readFromFile(checkpoint);
        assertNotNull(mission);
        return mission;
    }

    private byte[] verifiedResource(final String filename) throws Exception {
        final byte[] bytes = resource(filename);
        final String digest = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
        final String sums = new String(resource("SHA256SUMS"), StandardCharsets.UTF_8);
        assertTrue("Unexpected checksum for " + filename,
                sums.lines().anyMatch((digest + "  " + filename)::equals));
        return bytes;
    }

    private byte[] resource(final String filename) throws IOException {
        try (InputStream input = getClass().getResourceAsStream(RESOURCE_DIRECTORY + filename)) {
            assertNotNull(filename, input);
            return input.readAllBytes();
        }
    }

    private static StoredFileHelper storage(final Uri uri) {
        return new StoredFileHelper(null, uri, MIME_TYPE);
    }

    private static byte[] partialMedia() {
        final byte[] bytes = new byte[FIRST_LENGTH + SAVED_OFFSET + UNSAVED_LENGTH];
        for (int index = 0; index < bytes.length; index++) {
            if (index < FIRST_LENGTH) {
                bytes[index] = (byte) (0x10 + index);
            } else if (index < FIRST_LENGTH + SAVED_OFFSET) {
                bytes[index] = (byte) (0x40 + index - FIRST_LENGTH);
            } else {
                bytes[index] = (byte) 0xff;
            }
        }
        return bytes;
    }
}
