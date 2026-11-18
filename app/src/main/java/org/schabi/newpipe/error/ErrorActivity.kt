/*
 * SPDX-FileCopyrightText: 2015-2026 NewPipe contributors <https://newpipe.net>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.error

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.grack.nanojson.JsonWriter
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.views.StatusBarBackground

/**
 * This activity is used to show error details and allow reporting them in various ways.
 * Use [ErrorUtil.openActivity] to correctly open this activity.
 */
class ErrorActivity : PvcErrorActivity() {
    private lateinit var errorInfo: ErrorInfo
    private lateinit var currentTimeStamp: String

    private var reportDetails by mutableStateOf<ErrorReportDetails?>(null)
    private var comment by mutableStateOf("")
    private var availableDiagnosticLog by mutableStateOf<File?>(null)
    private var selectedDiagnosticLog by mutableStateOf<File?>(null)
    private var reportGeneration by mutableStateOf(0)
    private var diagnosticLogLookup: Job? = null
    private var reportingDialog: AlertDialog? = null

    private val contentCountryString: String
        get() = Localization.getPreferredContentCountry(this).countryCode

    private val contentLanguageString: String
        get() = Localization.getPreferredLocalization(this).localizationCode

    private val appLanguage: String
        get() = Localization.getAppLocale().toString()

    private val osString: String
        get() {
            val name = System.getProperty("os.name")!!
            val osBase = Build.VERSION.BASE_OS.ifEmpty { "Android" }
            return "$name $osBase ${Build.VERSION.RELEASE} - ${Build.VERSION.SDK_INT}"
        }

    // /////////////////////////////////////////////////////////////////////
    // Activity lifecycle
    // /////////////////////////////////////////////////////////////////////

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ThemeHelper.setDayNightMode(this)
        ThemeHelper.setTheme(this)

        comment = savedInstanceState?.getString(REPORT_COMMENT).orEmpty()
        displayReport(savedInstanceState?.getString(REPORT_TIMESTAMP))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(
            ComposeView(this).apply {
                id = R.id.error_report_compose
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    PvcAppTheme {
                        key(reportGeneration) {
                            ErrorReportScreen(
                                details = checkNotNull(reportDetails),
                                comment = comment,
                                onCommentChanged = { comment = it },
                                logAvailable = availableDiagnosticLog != null,
                                includeLog = selectedDiagnosticLog != null,
                                onIncludeLogChanged = { checked ->
                                    selectedDiagnosticLog = if (checked) availableDiagnosticLog else null
                                    if (checked && selectedDiagnosticLog == null) showDiagnosticLogUnavailable()
                                },
                                actions = ErrorReportActions(
                                    back = { onBackPressedDispatcher.onBackPressed() },
                                    copy = { ShareUtils.copyToClipboard(this@ErrorActivity, buildMarkdown()) },
                                    share = ::shareReport,
                                    inspect = ::inspectReport,
                                    inspectLog = ::inspectDiagnosticLog,
                                    notice = ::showReportingNotice
                                )
                            )
                        }
                    }
                }
            }
        )
        StatusBarBackground.install(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Comments can survive recreation. Attachment consent always starts unchecked.
        outState.putString(REPORT_COMMENT, comment)
        outState.putString(REPORT_TIMESTAMP, currentTimeStamp)
    }

    override fun onResume() {
        super.onResume()
        refreshDiagnosticLog()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        comment = ""
        displayReport()
        refreshDiagnosticLog()
    }

    override fun onDestroy() {
        reportingDialog?.dismiss()
        super.onDestroy()
    }

    private fun displayReport(restoredTimestamp: String? = null) {
        reportGeneration++
        diagnosticLogLookup?.cancel()
        reportingDialog?.dismiss()
        availableDiagnosticLog = null
        selectedDiagnosticLog = null
        errorInfo = IntentCompat.getParcelableExtra(intent, ERROR_INFO, ErrorInfo::class.java)!!
        val fallback = restoredTimestamp ?: ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        currentTimeStamp = pvcGetErrorCreationTimestamp(fallback, errorInfo)

        reportDetails = ErrorReportDetails(
            message = errorInfo.getMessage(this),
            values = buildInfo(errorInfo),
            stackTrace = formErrorText(errorInfo.stackTraces)
        )
        if (!pvcIsDumperEnabled()) {
            errorInfo.stackTraces.forEach { Log.e(TAG, it) }
        }
    }

    private fun showReportingNotice() {
        reportingDialog?.dismiss()
        reportingDialog = AlertDialog.Builder(this)
            .setTitle(R.string.reporting_notice_title)
            .setMessage(R.string.reporting_notice_body)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun inspectReport() {
        val preview = getString(R.string.reporting_copy) + "\n\n" + buildMarkdown() +
            "\n\n" + getString(R.string.reporting_share) + "\n\n" + buildJson()
        showReportPreview(R.string.reporting_report_preview_title, preview)
    }

    private fun refreshDiagnosticLog() {
        val info = errorInfo
        val generation = reportGeneration
        diagnosticLogLookup?.cancel()
        diagnosticLogLookup = lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                ReportingLogFile.find(this@ErrorActivity, info)
            }
            if (generation == reportGeneration) updateDiagnosticLog(file)
        }
    }

    private fun updateDiagnosticLog(file: File?) {
        availableDiagnosticLog = file
        if (file == null || selectedDiagnosticLog != file) {
            selectedDiagnosticLog = null
        }
    }

    private fun showDiagnosticLogUnavailable() {
        Toast.makeText(this, R.string.reporting_log_unavailable, Toast.LENGTH_LONG).show()
        refreshDiagnosticLog()
    }

    private fun inspectDiagnosticLog() {
        val info = errorInfo
        val generation = reportGeneration
        lifecycleScope.launch {
            try {
                val (file, text) = withContext(Dispatchers.IO) {
                    val file = ReportingLogFile.find(this@ErrorActivity, info)
                        ?: throw IOException("No completed diagnostic log for this report")
                    val text = file.readText(Charsets.UTF_8)
                    ReportingLogFile.requireComplete(file)
                    file to text
                }
                if (generation != reportGeneration) return@launch
                updateDiagnosticLog(file)
                showReportPreview(R.string.reporting_log_preview_title, text)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: IOException) {
                if (generation == reportGeneration) showDiagnosticLogUnavailable()
            } catch (_: SecurityException) {
                if (generation == reportGeneration) {
                    Toast.makeText(
                        this@ErrorActivity,
                        R.string.reporting_log_read_failed,
                        Toast.LENGTH_LONG
                    ).show()
                    refreshDiagnosticLog()
                }
            }
        }
    }

    private fun showReportPreview(title: Int, text: String) {
        reportingDialog?.dismiss()
        reportingDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
            .also { dialog ->
                dialog.findViewById<TextView>(android.R.id.message)?.apply {
                    setTextIsSelectable(true)
                    typeface = Typeface.MONOSPACE
                }
            }
    }

    private fun shareReport() {
        val info = errorInfo
        val generation = reportGeneration
        val selectedLog = selectedDiagnosticLog
        val text = buildJson()
        lifecycleScope.launch {
            val sendIntent = try {
                withContext(Dispatchers.IO) {
                    val file = if (selectedLog != null) {
                        val matchingFile = ReportingLogFile.find(this@ErrorActivity, info)
                        if (matchingFile != selectedLog) {
                            throw IOException("The selected diagnostic log is no longer available")
                        }
                        matchingFile
                    } else {
                        null
                    }
                    ReportingShareIntent.create(this@ErrorActivity, text, file)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: IOException) {
                if (generation == reportGeneration) showDiagnosticLogUnavailable()
                return@launch
            } catch (_: IllegalArgumentException) {
                if (generation == reportGeneration) showShareFailed()
                return@launch
            } catch (_: SecurityException) {
                if (generation == reportGeneration) showShareFailed()
                return@launch
            }
            if (generation != reportGeneration || selectedLog != selectedDiagnosticLog) {
                return@launch
            }
            try {
                startActivity(Intent.createChooser(sendIntent, getString(R.string.error_report_title)))
            } catch (_: ActivityNotFoundException) {
                showShareFailed()
            } catch (_: SecurityException) {
                showShareFailed()
            }
        }
    }

    private fun showShareFailed() {
        Toast.makeText(this, R.string.reporting_share_failed, Toast.LENGTH_LONG).show()
    }

    private fun formErrorText(stacktrace: Array<String>): String {
        val separator = "-------------------------------------"
        return stacktrace.joinToString(separator + "\n", separator + "\n", separator)
    }

    private fun buildInfo(info: ErrorInfo): List<String> = listOf(
        info.userAction.message,
        info.request,
        contentLanguageString,
        contentCountryString,
        appLanguage,
        info.getServiceName(this),
        currentTimeStamp,
        packageName,
        BuildConfig.VERSION_NAME,
        osString
    )

    private fun buildJson(): String {
        try {
            return JsonWriter.string()
                .`object`()
                .value("user_action", errorInfo.userAction.message)
                .value("request", errorInfo.request)
                .value("content_language", contentLanguageString)
                .value("content_country", contentCountryString)
                .value("app_language", appLanguage)
                .value("service", errorInfo.getServiceName())
                .value("package", packageName)
                .value("version", BuildConfig.VERSION_NAME)
                .value("os", osString)
                .value("time", currentTimeStamp)
                .array("exceptions", PvcErrorInfoHelper.truncate(errorInfo.stackTraces).toList())
                .value("user_comment", comment)
                .end()
                .done()
        } catch (exception: Exception) {
            Log.e(TAG, "Error while erroring: Could not build json", exception)
        }

        return ""
    }

    private fun buildMarkdown(): String {
        try {
            return buildString(1024) {
                val userComment = comment
                if (userComment.isNotEmpty()) {
                    appendLine(userComment)
                }

                // basic error info
                appendLine("## Exception")
                appendLine("* __User Action:__ ${errorInfo.userAction.message}")
                appendLine("* __Request:__ ${errorInfo.request}")
                appendLine("* __Content Country:__ $contentCountryString")
                appendLine("* __Content Language:__ $contentLanguageString")
                appendLine("* __App Language:__ $appLanguage")
                appendLine("* __Service:__ ${errorInfo.getServiceName()}")
                appendLine("* __Timestamp:__ $currentTimeStamp")
                appendLine("* __Package:__ $packageName")
                appendLine("* __Version:__ ${BuildConfig.VERSION_NAME}")
                appendLine("* __OS:__ $osString")

                // Group multiple traces in an outer collapsible section to keep the report compact.
                if (errorInfo.stackTraces.size > 1) {
                    append("<details><summary><b>Exceptions (")
                    append(errorInfo.stackTraces.size)
                    append(")</b></summary><p>\n")
                }

                // add the logs
                errorInfo.stackTraces.forEachIndexed { index, stacktrace ->
                    append("<details><summary><b>Crash log ")
                    if (errorInfo.stackTraces.size > 1) {
                        append(index + 1)
                    }
                    append("</b>")
                    append("</summary><p>\n")
                    append("\n```\n${stacktrace}\n```\n")
                    append("</details>\n")
                }

                // make sure to close everything
                if (errorInfo.stackTraces.size > 1) {
                    append("</p></details>\n")
                }

                append("<hr>\n")
            }
        } catch (exception: Exception) {
            Log.e(TAG, "Error while erroring: Could not build markdown", exception)
            return ""
        }
    }

    companion object {
        // LOG TAGS
        private val TAG = ErrorActivity::class.java.toString()

        // BUNDLE TAGS
        const val ERROR_INFO = "error_info"
        private const val REPORT_COMMENT = "report_comment"
        private const val REPORT_TIMESTAMP = "report_timestamp"
    }
}
