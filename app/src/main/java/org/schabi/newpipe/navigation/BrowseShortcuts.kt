package org.schabi.newpipe.navigation

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import org.schabi.newpipe.R

/** Launcher shortcuts use an explicit component so all installed app variants route correctly. */
object BrowseShortcuts {
    @JvmStatic
    fun publish(context: Context) {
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
        )
        manager.setDynamicShortcuts(shortcuts.take(manager.maxShortcutCountPerActivity))
    }
}
