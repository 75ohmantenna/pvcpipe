package org.schabi.newpipe.error

import org.acra.ReportField
import org.acra.config.CoreConfigurationBuilder
import org.schabi.newpipe.BuildConfig

/** Local collection consent is deliberately not transferable through a settings backup. */
object DiagnosticPrivacy {
    const val CAPTURE_OPT_IN_KEY = "pvc_diagnostic_log_capture_opt_in_v1"

    /** ACRA adds required bookkeeping fields even when callers select only STACK_TRACE. */
    fun crashConfiguration(): CoreConfigurationBuilder = CoreConfigurationBuilder()
        .withBuildConfigClass(BuildConfig::class.java)
        .withReportContent(ReportField.STACK_TRACE, ReportField.REPORT_ID, ReportField.IS_SILENT, ReportField.USER_CRASH_DATE)

    internal fun captureTimestamp(enabled: Boolean, now: Long, capture: (Long) -> Unit): Long {
        if (enabled) capture(now)
        return now
    }
}
