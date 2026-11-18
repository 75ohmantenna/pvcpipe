/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.testUtil

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.nio.file.Files
import java.util.Collections
import org.schabi.newpipe.settings.SettingsPreferences

/** Gives a test its own authoritative settings and private preference files. */
internal open class IsolatedSettingsContext(context: Context) : ContextWrapper(context), AutoCloseable {
    private val settingsDirectory = Files.createTempDirectory(context.cacheDir.toPath(), "test-settings-").toFile()
    private val preferenceNames = Collections.synchronizedSet(mutableSetOf<String>())

    override fun getFilesDir() = settingsDirectory

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        val isolatedName = "${settingsDirectory.name}-$name"
        preferenceNames.add(isolatedName)
        return super.getSharedPreferences(isolatedName, mode)
    }

    fun openSettings(): SharedPreferences {
        SettingsPreferences.initialize(this)
        return SettingsPreferences.get(this)
    }

    override fun close() {
        SettingsPreferences.closeForTest(this)
        synchronized(preferenceNames) {
            preferenceNames.forEach { baseContext.deleteSharedPreferences(it) }
        }
        settingsDirectory.deleteRecursively()
    }
}
