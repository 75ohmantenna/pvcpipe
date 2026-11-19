/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.navigation

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.R

/** Observes focus set by TalkBack after the guarded host sends touchscreen input. */
class BrowseTalkBackDeviceTest {
    @Test
    fun exploresAndActivatesLibrary() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        val context = instrumentation.targetContext
        val nonce = arguments.getString("phase4AccessibilityNonce")
        assumeTrue("Run through the disposable Phase 4 host driver", nonce != null)
        check(nonce != null && nonce.matches(Regex("[a-f0-9]{32}")))
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(context.packageName == "org.seventyfiveohmantenna.pvcpipe.debug")
        val exchange = File(context.filesDir, "phase4-accessibility-$nonce")
        check(File(exchange, "allow").isFile)
        publish(exchange, "runner-started", JSONObject())
        val manager = checkNotNull(context.getSystemService(AccessibilityManager::class.java))
        awaitCondition("TalkBack touch exploration", timeoutMillis = 120_000) {
            manager.isTouchExplorationEnabled &&
                manager.getEnabledAccessibilityServiceList(-1).any {
                    it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback"
                }
        }

        publish(exchange, "talkback-bound", JSONObject())

        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        publish(exchange, "automation-connected", JSONObject())
        var recoveries = 0
        fun activeRoot(stage: String, phase: String): AccessibilityNodeInfo? {
            val root = automation.rootInActiveWindow ?: return null
            if (root.packageName?.toString() != "android" || recoveries >= 2) return root
            val title = nodes(root).firstOrNull {
                it.packageName?.toString() == "android" && it.isVisibleToUser &&
                    it.viewIdResourceName == "android:id/alertTitle"
            }?.text?.toString()
            if (title != "Pixel Launcher isn't responding" && title != "System UI isn't responding") return root
            val wait = nodes(root).firstOrNull {
                it.packageName?.toString() == "android" && it.isVisibleToUser && it.isEnabled && it.isClickable &&
                    it.viewIdResourceName == "android:id/aerr_wait"
            } ?: return root
            val attempt = ++recoveries
            val clicked = wait.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val event = JSONObject().put("title", title).put("stage", stage).put("phase", phase)
                .put("attempt", attempt).put("clicked", clicked)
            try {
                if (clicked) {
                    await("app after $title", timeoutMillis = 15_000) {
                        automation.rootInActiveWindow?.takeIf { it.packageName?.toString() == context.packageName }
                    }
                    event.put("appRestored", true)
                }
            } finally {
                publish(exchange, "dialog-recovery-$attempt", event)
            }
            return null
        }

        fun probe(stage: String, label: Int, heading: Boolean, resourceId: String? = null) {
            val text = context.getString(label)
            fun hasLabel(node: AccessibilityNodeInfo) = node.text?.toString() == text || node.contentDescription?.toString() == text

            fun matches(node: AccessibilityNodeInfo): Boolean {
                if (!node.isVisibleToUser || node.packageName?.toString() != context.packageName ||
                    node.isHeading != heading
                ) {
                    return false
                }
                if (heading) return hasLabel(node)
                if (!node.isEnabled || !node.isClickable) return false
                if (resourceId != null && node.viewIdResourceName?.substringAfterLast('/') != resourceId) {
                    return false
                }
                return nodes(node).any { it.isVisibleToUser && !it.isHeading && hasLabel(it) }
            }

            val failureDetails = {
                val root = automation.rootInActiveWindow
                publish(
                    exchange,
                    "failure-tree",
                    JSONObject().put("stage", stage)
                        .put("nodes", JSONArray(root?.let { nodes(it).take(250).map(::describeNode).toList() }.orEmpty()))
                )
                "active window was ${root?.packageName}/${root?.className}"
            }
            val node = await("visible $text", failureDetails = failureDetails) {
                activeRoot(stage, "target")?.let { root -> nodes(root).firstOrNull(::matches) }
            }
            val bounds = Rect().also(node::getBoundsInScreen)
            check(!bounds.isEmpty) { "Empty touch-exploration bounds for $text" }
            val target = describeNode(node).put("label", text).put("x", bounds.centerX())
                .put("y", bounds.centerY()).put("activate", !heading)
            publish(exchange, "$stage-ready", target)
            val focused = await("TalkBack focus on $text", failureDetails = failureDetails) {
                val root = activeRoot(stage, "focus") ?: return@await null
                val focus = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: return@await null
                val currentTarget = nodes(root).firstOrNull(::matches) ?: return@await null
                if (!focus.isAccessibilityFocused) return@await null
                val matchesFocus = if (heading) {
                    focus == currentTarget
                } else {
                    nodes(currentTarget).any { it == focus && !it.isHeading }
                }
                focus.takeIf { matchesFocus }
            }
            publish(exchange, "$stage-focused", describeNode(focused).put("label", text))
        }

        probe("library", R.string.browse_library, heading = false, resourceId = "browse_library")
        probe("bookmarks-heading", R.string.tab_bookmarks, heading = true)
        probe("history-button", R.string.enable_watch_history_title, heading = false)
        probe("history-heading", R.string.enable_watch_history_title, heading = true)
    }

    private fun describeNode(node: AccessibilityNodeInfo): JSONObject = JSONObject()
        .put("package", node.packageName?.toString())
        .put("class", node.className?.toString())
        .put("resourceId", node.viewIdResourceName)
        .put("childCount", node.childCount)
        .put("text", node.text?.toString())
        .put("contentDescription", node.contentDescription?.toString())
        .put("bounds", Rect().also(node::getBoundsInScreen).toShortString())
        .put("visible", node.isVisibleToUser)
        .put("clickable", node.isClickable)
        .put("heading", node.isHeading)
        .put("accessibilityFocused", node.isAccessibilityFocused)

    private fun nodes(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { yieldAll(nodes(it)) }
        }
    }

    private fun publish(directory: File, name: String, value: JSONObject) {
        val staged = File(directory, "$name.tmp")
        staged.writeText(value.toString())
        check(staged.renameTo(File(directory, "$name.json")))
    }

    private fun awaitCondition(label: String, timeoutMillis: Long, condition: () -> Boolean) {
        await(label, timeoutMillis) { Unit.takeIf { condition() } }
    }

    private fun <T : Any> await(
        label: String,
        timeoutMillis: Long = 80_000,
        failureDetails: () -> String = { "" },
        probe: () -> T?
    ): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (SystemClock.uptimeMillis() < deadline) {
            probe()?.let { return it }
            SystemClock.sleep(250)
        }
        error("Timed out waiting for $label ${failureDetails()}".trimEnd())
    }
}
