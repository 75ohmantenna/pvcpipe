/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.error

import android.content.Context
import android.util.Xml
import java.io.File
import java.io.IOException
import org.acra.ACRA.isACRASenderServiceProcess
import org.schabi.newpipe.settings.SettingsPreferences
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** The crash sender may outlive the main process. It never opens a settings writer. */
internal object DiagnosticFlags {
    fun boolean(context: Context, key: String, default: Boolean): Boolean {
        if (isACRASenderServiceProcess()) {
            val name = "${context.packageName}_preferences"
            return readProjection(File(context.dataDir, "shared_prefs/$name.xml"), key, default)
        }
        return try {
            SettingsPreferences.get(context).getBoolean(key, default)
        } catch (_: ClassCastException) {
            default
        }
    }

    /** SharedPreferences keeps its previous complete XML in .bak until its new file is durable. */
    internal fun readProjection(file: File, key: String, default: Boolean): Boolean {
        val backup = File(file.path + ".bak")
        val readingBackup = backup.exists()
        val consent = key == DiagnosticPrivacy.CAPTURE_OPT_IN_KEY
        if (consent && readingBackup) return false
        val committed = if (readingBackup) backup else file
        return try {
            committed.inputStream().buffered().use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, null)
                if (parser.nextTag() != XmlPullParser.START_TAG || parser.name != "map") return default
                var value = default
                var closed = false
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType == XmlPullParser.END_TAG && parser.depth == 1) closed = true
                    if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2 &&
                        parser.name == "boolean" && parser.getAttributeValue(null, "name") == key
                    ) {
                        value = parser.getAttributeValue(null, "value")?.toBooleanStrictOrNull() ?: default
                    }
                }
                if (closed) value && !(consent && backup.exists()) else default
            }
        } catch (_: IOException) {
            default
        } catch (_: XmlPullParserException) {
            default
        }
    }
}
