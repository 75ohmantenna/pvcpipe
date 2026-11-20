package org.schabi.newpipe.pvc.feature.logcat

import android.os.Process
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Reads the recent app-process buffer on request, without starting a capture or writing a file. */
internal object ForegroundLogcat {
    private const val MAX_LINES = 1_000
    private const val MAX_CHARACTERS = 160_000
    private const val TIMEOUT_SECONDS = 5L
    private val popupRelayout = Regex(".*ViewRootImpl.*PopupWindow.*Relayout.*")

    suspend fun read(): List<String> = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(
            "logcat",
            "--pid=${Process.myPid()}",
            "-d",
            "-t",
            MAX_LINES.toString()
        ).redirectErrorStream(true).start()
        try {
            val output = async {
                process.inputStream.bufferedReader().useLines { retainRecentLines(it) }
            }
            val finished = runInterruptible {
                process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
            if (!finished || process.exitValue() != 0) {
                throw IOException("Unable to read the app log buffer")
            }
            output.await()
        } finally {
            process.destroyForcibly()
        }
    }

    internal fun retainRecentLines(lines: Sequence<String>): List<String> {
        val recent = ArrayDeque<String>()
        var characters = 0
        for (line in lines) {
            if (line.startsWith("--------- beginning of ") || popupRelayout.matches(line)) {
                continue
            }
            val bounded = line.take(MAX_CHARACTERS - 1)
            val size = bounded.length + 1
            while (recent.size >= MAX_LINES || characters + size > MAX_CHARACTERS) {
                characters -= recent.removeFirst().length + 1
            }
            recent.addLast(bounded)
            characters += size
        }
        return recent.toList()
    }

    fun filter(lines: List<String>, query: String): List<String> = if (query.isEmpty()) lines else lines.filter { it.contains(query, ignoreCase = true) }
}
