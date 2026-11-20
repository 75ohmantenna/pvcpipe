/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import android.os.Bundle

/**
 * Tracks deliberate departures from the video activity so system PiP can stay
 * disabled until the matching result or foreground return.
 */
internal class PlaybackExcursions {
    private var nextId = 0L
    private val results = mutableMapOf<Int, ArrayDeque<Long>>()
    private val leaving = linkedMapOf<Long, Boolean>()

    fun isActive() = results.isNotEmpty() || leaving.isNotEmpty()

    fun hasResult(requestCode: Int) = results.containsKey(requestCode)

    fun beginResult(requestCode: Int): Long = (++nextId).also { token -> results.getOrPut(requestCode, ::ArrayDeque).addLast(token) }

    fun finishResult(requestCode: Int) {
        results[requestCode]?.removeFirstOrNull()
        removeEmpty(requestCode)
    }

    fun cancelResult(requestCode: Int, token: Long) {
        results[requestCode]?.remove(token)
        removeEmpty(requestCode)
    }

    fun beginDeparture(): Long = (++nextId).also { leaving[it] = false }

    fun cancelDeparture(token: Long) {
        leaving.remove(token)
    }

    fun onPause() {
        leaving.replaceAll { _, _ -> true }
    }

    fun onResume() {
        leaving.values.removeAll { it }
    }

    fun save(): Bundle = Bundle().apply {
        putLong("nextId", nextId)
        putLongArray(
            "results",
            results.flatMap { (requestCode, tokens) ->
                tokens.flatMap { listOf(requestCode.toLong(), it) }
            }.toLongArray()
        )
        putLongArray(
            "leaving",
            leaving.flatMap { (token, paused) ->
                listOf(token, if (paused) 1L else 0L)
            }.toLongArray()
        )
    }

    fun restore(state: Bundle) {
        nextId = state.getLong("nextId")
        results.clear()
        (state.getLongArray("results") ?: longArrayOf()).asIterable().chunked(2).forEach { pair ->
            if (pair.size == 2) {
                results.getOrPut(pair[0].toInt(), ::ArrayDeque).addLast(pair[1])
            }
        }
        leaving.clear()
        (state.getLongArray("leaving") ?: longArrayOf()).asIterable().chunked(2).forEach { pair ->
            if (pair.size == 2) {
                leaving[pair[0]] = pair[1] == 1L
            }
        }
    }

    private fun removeEmpty(requestCode: Int) {
        if (results[requestCode]?.isEmpty() == true) results.remove(requestCode)
    }
}
