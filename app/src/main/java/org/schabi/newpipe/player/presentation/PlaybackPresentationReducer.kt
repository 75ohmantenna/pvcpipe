/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import kotlin.math.abs

enum class PlaybackPresentation { MAXIMIZED, MINIMIZED, CLOSED }

enum class PresentationEvent { OPEN, MINIMIZE, RESTORE, CLOSE }

/** Reduces in-app presentation independently of the playback output and Android window state. */
object PlaybackPresentationReducer {
    @JvmStatic
    fun transition(state: PlaybackPresentation, event: PresentationEvent): PlaybackPresentation =
        when (event) {
            PresentationEvent.OPEN -> PlaybackPresentation.MAXIMIZED
            PresentationEvent.MINIMIZE ->
                if (state == PlaybackPresentation.MAXIMIZED) PlaybackPresentation.MINIMIZED else state
            PresentationEvent.RESTORE ->
                if (state == PlaybackPresentation.MINIMIZED) PlaybackPresentation.MAXIMIZED else state
            PresentationEvent.CLOSE -> PlaybackPresentation.CLOSED
        }

    /**
     * Settles a vertical drag between the expanded player and the bar. Positive velocity points
     * toward the target; velocity and the fling threshold must use the same units.
     */
    @JvmStatic
    fun settleDrag(
        origin: PlaybackPresentation,
        progressToTarget: Float,
        velocityToTarget: Float,
        minimumFlingVelocity: Float
    ): PlaybackPresentation {
        val event = when (origin) {
            PlaybackPresentation.MAXIMIZED -> PresentationEvent.MINIMIZE
            PlaybackPresentation.MINIMIZED -> PresentationEvent.RESTORE
            PlaybackPresentation.CLOSED -> return origin
        }
        val flung = velocityToTarget.isFinite() && minimumFlingVelocity.isFinite() &&
            minimumFlingVelocity > 0 && abs(velocityToTarget) >= minimumFlingVelocity
        val commit = if (flung) {
            velocityToTarget > 0
        } else {
            progressToTarget.isFinite() && progressToTarget > 0.5f
        }
        return if (commit) transition(origin, event) else origin
    }
}
