package org.schabi.newpipe

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.provider.MediaStore
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.navigation.BrowseDestination
import org.schabi.newpipe.navigation.BrowseIntents

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ExportedLinkCorpusTest {
    @Test
    fun mergedManifestAndTypedDestinationsAgreeWithExportedLinkCorpus() {
        val app = RuntimeEnvironment.getApplication()
        val failures = mutableListOf<String>()
        val ids = mutableSetOf<String>()
        val stream = requireNotNull(javaClass.getResourceAsStream("/routing/exported-links.tsv"))
        stream.bufferedReader().useLines { lines ->
            lines.drop(1).forEach { line ->
                val fields = line.split('\t')
                val (id, action, url, manifest, service) = fields
                val expectedType = fields[5]
                check(ids.add(id)) { "Duplicate fixture ID $id" }
                val intent = if (action == "SEND") {
                    Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Route fixture $url")
                } else {
                    val androidAction = when (action) {
                        "VIEW" -> Intent.ACTION_VIEW
                        "NDEF" -> NfcAdapter.ACTION_NDEF_DISCOVERED
                        "MEDIA_SEARCH" -> MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
                        else -> error("Unknown fixture action $action")
                    }
                    Intent(androidAction, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                }.setPackage(app.packageName)
                val matches = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    .any { it.activityInfo.exported && it.activityInfo.name == RouterActivity::class.java.name }
                if (matches != manifest.toBooleanStrict()) failures += "$id manifest matched=$matches"
                val incoming = BrowseIntents.incomingUrl(intent)
                if (incoming != url) {
                    failures += "$id input URL changed to $incoming"
                    return@forEach
                }
                val destination = try {
                    BrowseIntents.resolveLink(incoming)
                } catch (_: ExtractionException) {
                    null
                }
                val type = when (destination) {
                    is BrowseDestination.Stream -> "STREAM"
                    is BrowseDestination.Channel -> "CHANNEL"
                    is BrowseDestination.RemotePlaylist -> "PLAYLIST"
                    null -> "NONE"
                }
                if (type != expectedType || destination?.serviceId != service.toIntOrNull()) {
                    failures += "$id expected $service/$expectedType but resolved $destination"
                }
                if (destination != null) {
                    val decoded = BrowseIntents.decode(app, BrowseIntents.linkIntent(app, destination))
                    if (decoded != destination || destination.url != url) {
                        failures += "$id lost its original selector or route in the MainActivity intent"
                    }
                }
            }
        }
        check(ids.isNotEmpty())
        assertEquals(emptyList<String>(), failures)
    }
}
