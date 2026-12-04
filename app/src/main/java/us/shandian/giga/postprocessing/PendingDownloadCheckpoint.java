/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.postprocessing;

import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.Nullable;

import org.schabi.newpipe.streams.io.SharpStream;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamField;
import java.util.Map;
import java.util.Objects;

import us.shandian.giga.get.DownloadMission;

/** Reads local pending-mission files, including the known signed-release R8 layout. */
public final class PendingDownloadCheckpoint {
    private static final String MERGED_NAME = "us.shandian.giga.postprocessing.M4aNoDash";
    private static final long RELEASE_028 = -2944342792490131494L;
    private static final long PREVIEW_032_ROLLBACK_034 = -2386128312678100758L;
    // Writer-generated pre-step9 fixture uses a different unmerged base UID.
    private static final long PRE_STEP9_BASE_UID = -4344992362709805132L;
    private static final long UNMERGED_BASE_UID = -5635747758872790451L;
    private static final Map<String, Long> UNMERGED_LEAF_UIDS = Map.of(
            M4aNoDash.class.getName(), 5693741935625511587L,
            Mp4FromDashMuxer.class.getName(), -1566791011632782872L,
            WebMMuxer.class.getName(), -6280396099314300008L,
            TtmlConverter.class.getName(), -5361154394285648292L,
            OggFromWebmDemuxer.class.getName(), 4354352179090657682L);

    private PendingDownloadCheckpoint() {
    }

    @Nullable
    public static DownloadMission read(final File file) {
        try (InputStream raw = new AtomicFile(file).openRead()) {
            return read(raw);
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            Log.e("DownloadCheckpoint", "Unable to read saved download " + file.getName(), e);
            return null;
        }
    }

    static DownloadMission read(final InputStream raw) throws IOException, ClassNotFoundException {
        return (DownloadMission) readStoredObject(raw);
    }

    static Object readStoredObject(final InputStream raw)
            throws IOException, ClassNotFoundException {
        try (ObjectInputStream input = new ObjectInputStream(raw) {
            @Override
            protected ObjectStreamClass readClassDescriptor()
                    throws IOException, ClassNotFoundException {
                final ObjectStreamClass wire = super.readClassDescriptor();
                final long uid = wire.getSerialVersionUID();
                if (MERGED_NAME.equals(wire.getName())
                        && (uid == RELEASE_028 || uid == PREVIEW_032_ROLLBACK_034)) {
                    final ObjectStreamField[] fields = wire.getFields();
                    if (fields.length != 1 || fields[0].getTypeCode() != 'B'
                            || !"$r8$classId".equals(fields[0].getName())) {
                        throw new InvalidObjectException("Unexpected merged postprocessing layout");
                    }
                    return ObjectStreamClass.lookup(LegacyMerged.class);
                }
                if (Postprocessing.class.getName().equals(wire.getName())
                        && (uid == UNMERGED_BASE_UID || uid == PRE_STEP9_BASE_UID)) {
                    return compatibleFields(wire, ObjectStreamClass.lookup(Postprocessing.class));
                }
                final Long unmergedUid = UNMERGED_LEAF_UIDS.get(wire.getName());
                if (unmergedUid != null && uid == unmergedUid) {
                    final Class<?> type = Class.forName(wire.getName(), false,
                            PendingDownloadCheckpoint.class.getClassLoader());
                    return compatibleFields(wire, ObjectStreamClass.lookup(type));
                }
                return wire;
            }
        }) {
            return input.readObject();
        }
    }

    private static ObjectStreamClass compatibleFields(final ObjectStreamClass wire,
                                                       final ObjectStreamClass current)
            throws InvalidObjectException {
        final ObjectStreamField[] saved = wire.getFields();
        final ObjectStreamField[] local = current.getFields();
        if (saved.length != local.length) {
            throw new InvalidObjectException("Unexpected unmerged postprocessing field count");
        }
        for (int i = 0; i < saved.length; i++) {
            if (!saved[i].getName().equals(local[i].getName())
                    || saved[i].getTypeCode() != local[i].getTypeCode()
                    || !Objects.equals(saved[i].getTypeString(), local[i].getTypeString())) {
                throw new InvalidObjectException("Unexpected unmerged postprocessing field");
            }
        }
        return current;
    }

    /** Wire-only stand-in. The persisted name, not R8 class order, selects the algorithm. */
    static final class LegacyMerged extends Postprocessing {
        private static final long serialVersionUID = 1L;
        @SuppressWarnings({"unused", "checkstyle:MemberName"})
        private byte $r8$classId;

        private LegacyMerged() {
            super(false, false, "wire-only");
        }

        private Object readResolve() throws InvalidObjectException {
            return restoreLegacyAlgorithm();
        }

        @Override
        int process(final SharpStream out, final SharpStream... sources) {
            throw new IllegalStateException("Legacy checkpoint data is not an algorithm");
        }
    }
}
