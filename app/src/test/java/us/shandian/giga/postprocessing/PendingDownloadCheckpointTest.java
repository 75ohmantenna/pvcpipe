/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.postprocessing;

import org.junit.Test;
import org.schabi.newpipe.streams.io.SharpStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;

import us.shandian.giga.get.DownloadMission;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PendingDownloadCheckpointTest {
    private static final long RELEASE_028 = -2944342792490131494L;
    private static final long PREVIEW_032 = -2386128312678100758L;

    @Test
    public void knownReleaseDescriptorsRecoverByAlgorithmNameNotCachedR8Ordinal()
            throws Exception {
        final Map<String, Class<?>> algorithms = Map.of(
                Postprocessing.ALGORITHM_M4A_NO_DASH, M4aNoDash.class,
                Postprocessing.ALGORITHM_MP4_FROM_DASH_MUXER, Mp4FromDashMuxer.class,
                Postprocessing.ALGORITHM_WEBM_MUXER, WebMMuxer.class,
                Postprocessing.ALGORITHM_TTML_CONVERTER, TtmlConverter.class,
                Postprocessing.ALGORITHM_OGG_FROM_WEBM_DEMUXER, OggFromWebmDemuxer.class);
        for (final long uid : new long[]{RELEASE_028, PREVIEW_032}) {
            for (final var entry : algorithms.entrySet()) {
                final Postprocessing algorithm = Postprocessing.getAlgorithm(entry.getKey(),
                        new String[]{"fixture"}, null);
                final LegacyWriter legacy = new LegacyWriter(algorithm.reserveSpace,
                        algorithm.worksOnSameFile, entry.getKey());
                final DownloadMission checkpoint = makeMission(legacy);
                final DownloadMission restored = read(checkpoint, uid, "$r8$classId");
                assertEquals(entry.getValue(), restored.psAlgorithm.getClass());
                assertEquals(checkpoint.done, restored.done);
                assertEquals(checkpoint.length, restored.length);

                // A newly written checkpoint no longer contains a merged class.
                final DownloadMission roundTrip = read(restored, 0L, "");
                assertEquals(entry.getValue(), roundTrip.psAlgorithm.getClass());
            }
        }
    }

    @Test
    public void observedUnmergedDebugTypesAndBaseReadWithoutChangingAlgorithm() throws Exception {
        final DownloadMission original = makeMission(Postprocessing.getAlgorithm(
                Postprocessing.ALGORITHM_WEBM_MUXER, null, null));
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(original);
        }
        final byte[] saved = bytes.toByteArray();
        replaceUid(saved, Postprocessing.class, -5635747758872790451L);
        replaceUid(saved, WebMMuxer.class, -6280396099314300008L);
        final DownloadMission restored =
                PendingDownloadCheckpoint.read(new ByteArrayInputStream(saved));
        assertEquals(WebMMuxer.class, restored.psAlgorithm.getClass());
        assertEquals(original.done, restored.done);
    }

    private static void replaceUid(final byte[] bytes, final Class<?> type, final long value)
            throws IOException {
        final ByteArrayOutputStream header = new ByteArrayOutputStream();
        try (DataOutputStream stream = new DataOutputStream(header)) {
            stream.writeByte(ObjectOutputStream.TC_CLASSDESC);
            stream.writeUTF(type.getName());
            stream.writeLong(ObjectStreamClass.lookup(type).getSerialVersionUID());
        }
        final byte[] expected = header.toByteArray();
        boolean replaced = false;
        for (int i = 0; i <= bytes.length - expected.length; i++) {
            if (Arrays.equals(bytes, i, i + expected.length, expected, 0, expected.length)) {
                ByteBuffer.wrap(bytes).putLong(i + expected.length - Long.BYTES, value);
                replaced = true;
                break;
            }
        }
        assertTrue("Missing checkpoint class descriptor: " + type.getName(), replaced);
    }

    @Test
    public void unrecognizedTypesAndLayoutsAreNeverCoerced() {
        final LegacyWriter wrongName = new LegacyWriter(false, true, "not-an-algorithm");
        assertThrows(InvalidObjectException.class,
                () -> read(makeMission(wrongName), RELEASE_028, "$r8$classId"));
        assertThrows(InvalidObjectException.class,
                () -> read(makeMission(wrongName), RELEASE_028, "differentField"));
        assertThrows(InvalidClassException.class,
                () -> read(makeMission(wrongName), 42L, "$r8$classId"));

        final LegacyWriter wrongFlags = new LegacyWriter(true, false,
                Postprocessing.ALGORITHM_M4A_NO_DASH);
        assertThrows(InvalidObjectException.class,
                () -> read(makeMission(wrongFlags), RELEASE_028, "$r8$classId"));
    }

    private static DownloadMission makeMission(final Postprocessing algorithm) {
        final DownloadMission mission = new DownloadMission(new String[]{"https://fixture.invalid"},
                null, 'v', algorithm);
        mission.done = 200L;
        mission.length = 4000L;
        return mission;
    }

    private static DownloadMission read(final DownloadMission mission, final long uid,
                                        final String wireField) throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes) {
            @Override
            protected void writeClassDescriptor(final ObjectStreamClass descriptor)
                    throws IOException {
                if (!LegacyWriter.class.getName().equals(descriptor.getName())) {
                    super.writeClassDescriptor(descriptor);
                    return;
                }
                // Exact one-byte class layout observed in both Android APKs.
                writeUTF(M4aNoDash.class.getName());
                writeLong(uid);
                writeByte(SC_SERIALIZABLE);
                writeShort(1);
                writeByte('B');
                writeUTF(wireField);
            }
        }) {
            output.writeObject(mission);
        }
        return PendingDownloadCheckpoint.read(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static final class LegacyWriter extends Postprocessing {
        private static final long serialVersionUID = 1L;
        @SuppressWarnings("unused")
        private final byte arbitraryOrdinal = 100;

        private LegacyWriter(final boolean reserveSpace, final boolean worksOnSameFile,
                             final String name) {
            super(reserveSpace, worksOnSameFile, name);
        }

        @Override
        int process(final SharpStream out, final SharpStream... sources) {
            throw new AssertionError("fixture must never run");
        }
    }
}
