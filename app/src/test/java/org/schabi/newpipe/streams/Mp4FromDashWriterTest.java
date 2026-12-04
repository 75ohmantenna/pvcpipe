/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.streams;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;

import us.shandian.giga.io.FileStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class Mp4FromDashWriterTest {
    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test
    public void fragmentedAacRemuxWritesDurationFromItsSampleTable() throws Exception {
        final String path = "src/androidTest/assets/media3-engine/audio-fmp4.mp4";
        final File packaged = new File(path);
        final File fixture = packaged.isFile() ? packaged : new File("app", path);
        final byte[] original = Files.readAllBytes(fixture.toPath());
        final File input = scratch.newFile("fragmented.mp4");
        final File output = scratch.newFile("flat.m4a");
        Files.write(input.toPath(), original);
        assertEquals(0, atom(original, 0x6d646864).getInt(24));

        try (FileStream source = new FileStream(input);
             FileStream destination = new FileStream(output)) {
            final Mp4FromDashWriter writer = new Mp4FromDashWriter(source);
            writer.setMainBrand(0x4d344120);
            writer.parseSources();
            writer.selectTracks(0);
            writer.build(destination);
        }

        final byte[] result = Files.readAllBytes(output.toPath());
        final ByteBuffer mdhd = atom(result, 0x6d646864);
        final ByteBuffer stts = atom(result, 0x73747473);
        assertEquals(0, mdhd.get(8));
        assertEquals(48000, mdhd.getInt(20));
        assertEquals(1, stts.getInt(12));
        final long expected = (long) stts.getInt(16) * stts.getInt(20);
        assertTrue(expected > 7 * 48000);
        assertEquals(expected, Integer.toUnsignedLong(mdhd.getInt(24)));
    }

    @Test
    public void leavesKnownDurationUnchangedAndFillsVersionOneSentinel() {
        final byte[] known = ByteBuffer.allocate(32).putInt(24, 42).array();
        assertSame(known, Mp4FromDashWriter.withKnownMediaDuration(known, 888));
        final byte[] unknown = ByteBuffer.allocate(44).put(8, (byte) 1).putLong(32, -1).array();
        final byte[] filled = Mp4FromDashWriter.withKnownMediaDuration(unknown, 12345678901L);
        assertEquals(-1, ByteBuffer.wrap(unknown).getLong(32));
        assertEquals(12345678901L, ByteBuffer.wrap(filled).getLong(32));
    }

    @Test
    public void promotesVersionZeroDurationWithoutLosingHeaderFields() {
        final byte[] original = ByteBuffer.allocate(32).putInt(0, 32)
                .putInt(4, 0x6d646864).putInt(12, -2).putInt(16, 123).putInt(20, 48000)
                .putShort(28, (short) 0x55c4).array();
        final long duration = 0x1_0000_0000L;
        final ByteBuffer promoted =
                ByteBuffer.wrap(Mp4FromDashWriter.withKnownMediaDuration(original, duration));
        assertEquals(44, promoted.getInt(0));
        assertEquals(1, promoted.get(8));
        assertEquals(0xffff_fffeL, promoted.getLong(12));
        assertEquals(123, promoted.getLong(20));
        assertEquals(48000, promoted.getInt(28));
        assertEquals(duration, promoted.getLong(32));
        assertEquals(0x55c4, promoted.getShort(40));
    }

    private static ByteBuffer atom(final byte[] bytes, final int type) throws IOException {
        final ByteBuffer source = ByteBuffer.wrap(bytes);
        for (int i = 4; i <= bytes.length - 4; ++i) {
            if (source.getInt(i) == type) {
                final int size = source.getInt(i - 4);
                if (size >= 16 && size <= bytes.length - i + 4) {
                    return ByteBuffer.wrap(bytes, i - 4, size).slice();
                }
            }
        }
        throw new IOException("Missing fixture atom " + Integer.toHexString(type));
    }
}
