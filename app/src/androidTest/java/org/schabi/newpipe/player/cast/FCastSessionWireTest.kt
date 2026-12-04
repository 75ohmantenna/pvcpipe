/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.cast

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FCastSessionWireTest {
    @Test
    fun v2SenderUsesReceiverUnitsAndStopsTheOwnedSource() = verifyLegacyTransport(2)

    @Test
    fun v3SenderUsesReceiverUnitsAndStopsTheOwnedSource() = verifyLegacyTransport(3)

    private fun verifyLegacyTransport(version: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(
            Build.HARDWARE in setOf("ranchu", "goldfish") &&
                context.packageName == "org.seventyfiveohmantenna.pvcpipe.verification.phase6cast.debug" &&
                InstrumentationRegistry.getArguments().getString("disposableFcastEmulator") == "true"
        ) { "Use only the disposable FCast verification package on an emulator" }

        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 20_000
            val failure = AtomicReference<String?>()
            val listener = object : FCastSession.Listener {
                override fun onConnectionChanged() = Unit
                override fun onPlaybackChanged(state: Int, positionMs: Long, durationMs: Long, speed: Double) = Unit
                override fun onVolumeChanged(volume: Double) = Unit
                override fun onError(message: String) = failure.set(message)
                override fun onEnded() = Unit
                override fun onStopped() = Unit
            }
            FCastSession(context, listener).use { session ->
                session.connect("127.0.0.1", server.localPort)
                server.accept().use { socket ->
                    socket.soTimeout = 20_000
                    val peer = Peer(socket)
                    peer.send(11, JSONObject().put("version", version))
                    if (version == 3) {
                        peer.read(14)
                        assertEquals(1, peer.read(17).getJSONObject("event").getInt("type"))
                        peer.send(14, JSONObject().put("displayName", "Disposable receiver"))
                    }
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                    while (session.connectionState != 2 && failure.get() == null && System.nanoTime() < deadline) {
                        Thread.sleep(25)
                    }
                    assertNull(failure.get())
                    assertEquals(2, session.connectionState)

                    val media = CastMedia("video/mp4", "http://127.0.0.1/disposable.mp4", null, emptyMap())
                    session.load(media, 12_500, 1f, true, "Synthetic clip", null)
                    assertEquals(12.5, peer.read(1).getDouble("time"), 0.0)
                    session.pause()
                    peer.read(2)
                    session.seek(34_250)
                    assertEquals(34.25, peer.read(5).getDouble("time"), 0.0)
                    session.setVolume(0.35)
                    assertEquals(0.35, peer.read(8).getDouble("volume"), 0.001)
                    session.setSpeed(1.5f)
                    assertEquals(1.5, peer.read(10).getDouble("speed"), 0.0)
                    session.resume()
                    peer.read(3)
                    session.stopPlayback()
                    peer.read(4)
                    assertEquals(2, session.connectionState)
                    assertNull(failure.get())
                }
            }
        }
    }

    private class Peer(socket: Socket) {
        private val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())

        fun send(opcode: Int, body: JSONObject? = null) {
            val payload = body?.toString()?.toByteArray(Charsets.UTF_8) ?: byteArrayOf()
            output.writeInt(Integer.reverseBytes(payload.size + 1))
            output.writeByte(opcode)
            output.write(payload)
            output.flush()
        }

        fun read(expected: Int): JSONObject {
            repeat(12) {
                val size = Integer.reverseBytes(input.readInt())
                check(size in 1..32_000) { "Invalid FCast fixture frame length" }
                val opcode = input.readUnsignedByte()
                val payload = ByteArray(size - 1)
                input.readFully(payload)
                when (opcode) {
                    expected -> return if (payload.isEmpty()) JSONObject() else JSONObject(payload.toString(Charsets.UTF_8))
                    12 -> send(13)
                    11, 13 -> Unit
                    else -> error("Unexpected FCast opcode $opcode while waiting for $expected")
                }
            }
            error("FCast opcode $expected did not arrive")
        }
    }
}
