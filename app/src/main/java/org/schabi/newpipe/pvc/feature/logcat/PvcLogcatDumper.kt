package org.schabi.newpipe.pvc.feature.logcat

import android.content.Context
import com.github.logviewer.LogcatDumper
import java.util.Date
import org.schabi.newpipe.App
import org.schabi.newpipe.error.DiagnosticFlags
import org.schabi.newpipe.error.DiagnosticPrivacy
import org.schabi.newpipe.pvc.feature.logcat.PvcLogcatDumper.Companion.CAPTURE_PERIOD_BEFORE_TIMESTAMP

/**
 * Dump the logcat entries for [CAPTURE_PERIOD_BEFORE_TIMESTAMP] ms before a given timestamp.
 *
 * [triggerLogCapture] records the current wall-clock time when an ErrorInfo is constructed
 * and returns it even if capture is disabled. For stored ACRA reports this can be later than
 * the original crash; ACRA's sender constructs a new ErrorInfo when converting the report.
 *
 * Enabled capture can help explain errors shown in [org.schabi.newpipe.error.ErrorActivity].
 */
class PvcLogcatDumper {

    /**
     * we want the timestamp to set the filename.
     */
    class PvcLogFileNameErrorInfo : PvcLogFileName(), LogcatDumper.LogFileNameFromTimestamp {

        private var timestamp: Long = 0

        override fun getLogFileName(): String {
            return dateFormat.format(Date(timestamp))
        }

        override fun setTimestamp(timestamp: Long) {
            this.timestamp = timestamp
        }
    }

    companion object {
        val logcatDump by lazy {
            LogcatDumper(
                App.instance,
                PvcLogFileNameErrorInfo(),
                PvcLogFileFormat(),
                logCleanupStrategy = commonCleanupStrategy(),
                logStorageLocation = commonStorageLocation()
            )
        }

        private const val CAPTURE_PERIOD_BEFORE_TIMESTAMP: Long = 30 * 1000

        fun triggerLogCapture(): Long = triggerLogCapture(null)

        fun triggerLogCapture(context: Context?): Long {
            return DiagnosticPrivacy.captureTimestamp(
                isLogcatDumperEnabled(context ?: App.instance),
                System.currentTimeMillis()
            ) { time -> logcatDump.dump(time, CAPTURE_PERIOD_BEFORE_TIMESTAMP) }
        }

        fun isLogcatDumperEnabled(context: Context = App.instance) = DiagnosticFlags.boolean(context, DiagnosticPrivacy.CAPTURE_OPT_IN_KEY, false)
    }
}
