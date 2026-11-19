package org.schabi.newpipe.navigation

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.UserManager
import androidx.annotation.WorkerThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.schabi.newpipe.R

/** Launcher shortcuts use an explicit component so all installed app variants route correctly. */
object BrowseShortcuts {
    private val scope = CoroutineScope(SupervisorJob())
    private val publication = Mutex()

    @JvmStatic
    fun schedulePublication(context: Context) {
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            publication.withLock {
                publish(app)
            }
        }
    }

    @WorkerThread
    private fun publish(context: Context) {
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked == false) return
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcuts = listOf(
            ShortcutInfo.Builder(context, "browse-search")
                .setShortLabel(context.getString(R.string.search))
                .setIcon(Icon.createWithResource(context, R.drawable.ic_search))
                .setIntent(BrowseIntents.shortcutSearchIntent(context))
                .build(),
            ShortcutInfo.Builder(context, "browse-feed")
                .setShortLabel(context.getString(R.string.fragment_feed_title))
                .setIcon(Icon.createWithResource(context, R.drawable.ic_rss_feed))
                .setIntent(BrowseIntents.feedIntent(context))
                .build(),
            ShortcutInfo.Builder(context, "browse-downloads")
                .setShortLabel(context.getString(R.string.downloads))
                .setIcon(Icon.createWithResource(context, R.drawable.ic_file_download))
                .setIntent(BrowseIntents.downloadsIntent(context))
                .build()
        ).take(manager.maxShortcutCountPerActivity)
        val installed = manager.dynamicShortcuts.associateBy { it.id }
        val current = installed.size == shortcuts.size && shortcuts.all { desired ->
            val existing = installed[desired.id]
            existing != null && existing.shortLabel.toString() == desired.shortLabel.toString() &&
                existing.intent?.filterEquals(desired.intent) == true
        }
        // Recreated activities can refresh localized labels without spending quota on identical shortcuts.
        if (!current && !manager.isRateLimitingActive) {
            manager.setDynamicShortcuts(shortcuts)
        }
    }
}
