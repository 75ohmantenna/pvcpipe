/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Activity
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jakewharton.processphoenix.ProcessPhoenix
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R

/** This is never exported separately and never consumes the replaced activity's input or state. */
internal class SettingsUnavailableActivity(private val failure: SettingsStartup.Failure) : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val theme = if (dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar
        // A replaced ActivityInfo can carry a translucent theme. Set ours before creating content.
        setTheme(theme)
        super.onCreate(null)
        val spacing = (24 * resources.displayMetrics.density).toInt()
        val title = TextView(this).apply {
            setText(R.string.settings_startup_title)
            setTextAppearance(android.R.style.TextAppearance_Material_Headline)
            isAccessibilityHeading = true
        }
        val message = TextView(this).apply {
            setText(failure.message)
            setTextAppearance(android.R.style.TextAppearance_Material_Body1)
            setPadding(0, spacing, 0, spacing)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(message)
            if (failure == SettingsStartup.Failure.UNAVAILABLE) {
                addView(
                    Button(context).apply {
                        setText(R.string.settings_startup_retry)
                        setOnClickListener {
                            isEnabled = false
                            // Do not flush the unavailable store or replay an incoming deep link.
                            ProcessPhoenix.triggerRebirth(this@SettingsUnavailableActivity, Intent(context, MainActivity::class.java))
                        }
                    }
                )
            }
            addView(
                Button(context).apply {
                    setText(R.string.settings_startup_close)
                    setOnClickListener { finish() }
                }
            )
        }
        val container = ScrollView(this).apply {
            setBackgroundColor(resolveBackground())
            addView(column)
        }
        container.setPadding(spacing, spacing, spacing, spacing)
        container.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(spacing + bars.left, spacing + bars.top, spacing + bars.right, spacing + bars.bottom)
            insets
        }
        setContentView(container)
        container.requestApplyInsets()
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        // Do not revive app views, fragments, or playback state from an old task.
    }

    private fun resolveBackground(): Int {
        val colors = obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
        return try {
            colors.getColor(0, 0xff202124.toInt())
        } finally {
            colors.recycle()
        }
    }
}

/** Reject media/download work without constructing either normal service. */
internal class SettingsUnavailableService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A queued foreground-service start still has an Android deadline, even though
        // we cannot run its mission. Inherit the declared type of the replaced service.
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.settings_startup_title), NotificationManager.IMPORTANCE_LOW)
            )
            startForeground(
                NOTIFICATION_ID,
                Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_newpipe_triangle_white)
                    .setContentTitle(getString(R.string.settings_startup_title))
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setOnlyAlertOnce(true)
                    .build()
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: ForegroundServiceStartNotAllowedException) {
            // A stale background start may not be permitted to enter the foreground at all.
        } catch (_: SecurityException) {
            // Android's foreground-service permission checks still apply.
        } finally {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private companion object {
        const val CHANNEL = "pvcpipe_settings_recovery"
        const val NOTIFICATION_ID = 28301
    }
}
