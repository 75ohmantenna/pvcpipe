/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

/** Policy and dimensions for Android's ordinary picture-in-picture window. */
object PipPolicy {
    private const val MAX_ASPECT_RATIO = 2.39
    private const val MIN_ASPECT_RATIO = 1 / MAX_ASPECT_RATIO

    @JvmStatic
    fun canAutoEnter(
        platformSupported: Boolean,
        permitted: Boolean,
        backgroundPipSelected: Boolean,
        ownsOccurrence: Boolean,
        playingLocalVideo: Boolean,
        videoVisible: Boolean,
        excursionActive: Boolean
    ): Boolean = platformSupported && permitted && backgroundPipSelected && ownsOccurrence &&
        playingLocalVideo && videoVisible && !excursionActive

    /** Returns null when the engine has yet to report usable video dimensions. */
    @JvmStatic
    fun aspectRatio(
        width: Int,
        height: Int,
        pixelWidthHeightRatio: Float,
        unappliedRotationDegrees: Int
    ): Double? {
        if (width <= 0 || height <= 0 ||
            !pixelWidthHeightRatio.isFinite() || pixelWidthHeightRatio <= 0
        ) {
            return null
        }
        val unrotated = width.toDouble() * pixelWidthHeightRatio / height
        val rotated = when (Math.floorMod(unappliedRotationDegrees, 360)) {
            0, 180 -> unrotated
            90, 270 -> 1 / unrotated
            else -> return null
        }
        return rotated.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
    }
}
