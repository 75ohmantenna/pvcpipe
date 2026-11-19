package org.schabi.newpipe.pvc.feature.logcat

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import org.schabi.newpipe.R
import org.schabi.newpipe.util.PvcAppTheme

class ForegroundLogcatDialog : DialogFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, 0)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ) = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent { PvcAppTheme { Logcat() } }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    @Composable
    private fun Logcat() {
        var query by rememberSaveable { mutableStateOf("") }
        var refresh by remember { mutableIntStateOf(0) }
        var lines by remember { mutableStateOf<List<String>>(emptyList()) }
        var loading by remember { mutableStateOf(true) }
        var readFailed by remember { mutableStateOf(false) }

        LaunchedEffect(refresh) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                loading = true
                readFailed = false
                try {
                    lines = ForegroundLogcat.read()
                } catch (_: IOException) {
                    readFailed = true
                } catch (_: SecurityException) {
                    readFailed = true
                } finally {
                    loading = false
                }
            }
        }

        val matching = remember(lines, query) { ForegroundLogcat.filter(lines, query) }
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.pvc_settings_debug_logcat_viewer_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.filter)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (loading) {
                    CircularProgressIndicator()
                } else if (readFailed) {
                    Text(stringResource(R.string.foreground_logcat_read_failed))
                } else if (matching.isEmpty()) {
                    Text(stringResource(R.string.foreground_logcat_empty))
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(matching) { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = ::dismiss) {
                        Text(stringResource(R.string.close))
                    }
                    TextButton(onClick = { refresh++ }, enabled = !loading) {
                        Text(stringResource(R.string.foreground_logcat_refresh))
                    }
                    TextButton(onClick = { share(matching) }, enabled = matching.isNotEmpty()) {
                        Text(stringResource(R.string.share))
                    }
                }
            }
        }
    }

    private fun share(lines: List<String>) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
        startActivity(Intent.createChooser(intent, null))
    }

    companion object {
        private const val TAG = "foreground_logcat"

        @JvmStatic
        fun show(fragment: Fragment) {
            val manager = fragment.parentFragmentManager
            if (!manager.isStateSaved && manager.findFragmentByTag(TAG) == null) {
                ForegroundLogcatDialog().showNow(manager, TAG)
            }
        }
    }
}
