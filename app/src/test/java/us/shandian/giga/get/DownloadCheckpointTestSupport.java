/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.get;

import android.os.Handler;
import android.os.Message;

import org.schabi.newpipe.streams.io.StoredFileHelper;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;

import us.shandian.giga.service.DownloadManagerService;
import us.shandian.giga.util.Utility;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

final class DownloadCheckpointTestSupport {
    private DownloadCheckpointTestSupport() {
    }

    static void watchTerminal(final DownloadMission mission,
                                      final CountDownLatch terminal) {
        mission.mHandler = mock(Handler.class);
        when(mission.mHandler.obtainMessage(anyInt(), any())).thenAnswer(call -> {
            final int code = call.getArgument(0);
            if (code == DownloadManagerService.MESSAGE_ERROR
                    || code == DownloadManagerService.MESSAGE_FINISHED) {
                terminal.countDown();
            }
            return mock(Message.class);
        });
    }

    static void pauseAndWriteFallbackCheckpoint(final DownloadMission mission,
                                                        final File checkpoint) {
        // Exercise the real pause/write lock while the HTTP body is still active. Replace only
        // Android AtomicFile and the nonserializable test storage adapter.
        try (var utility = mockStatic(Utility.class)) {
            utility.when(() -> Utility.writeToFile(checkpoint, mission)).thenAnswer(call -> {
                try (ObjectOutputStream out = new ObjectOutputStream(
                        Files.newOutputStream(checkpoint.toPath())) {
                    {
                        enableReplaceObject(true);
                    }

                    @Override
                    protected Object replaceObject(final Object object) {
                        return object instanceof StoredFileHelper ? null : object;
                    }
                }) {
                    out.writeObject(mission);
                }
                return true;
            });
            mission.metadata = checkpoint;
            mission.pause();
            utility.verify(() -> Utility.writeToFile(checkpoint, mission));
        }
    }

    static DownloadMission readRetryCheckpoint(final byte[] snapshot) throws Exception {
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(snapshot))) {
            return (DownloadMission) input.readObject();
        }
    }

}
