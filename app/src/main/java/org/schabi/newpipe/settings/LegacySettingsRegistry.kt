package org.schabi.newpipe.settings

import android.content.Context
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.error.DiagnosticPrivacy
import org.schabi.newpipe.player.notification.NotificationConstants
import org.schabi.newpipe.pvc.feature.savesearchpresets.data.EntryDbKeys
import org.schabi.newpipe.settings.migration.MigrationManager
import org.schabi.newpipe.util.KEY_MAIN_PAGE_CHANGE
import org.schabi.newpipe.util.KEY_THEME_CHANGE
import org.seventyfiveohmantenna.pvcpipe.domain.settings.SettingKey
import org.seventyfiveohmantenna.pvcpipe.domain.settings.SettingType
import org.seventyfiveohmantenna.pvcpipe.domain.settings.SettingsRegistry
import org.xmlpull.v1.XmlPullParser

/** Collect widget types from their schema and declare the settings read directly by app code. */
internal object LegacySettingsRegistry {
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
    private const val APP = "http://schemas.android.com/apk/res-auto"

    fun create(context: Context): SettingsRegistry {
        val version = context.getString(R.string.last_used_preferences_version)
        val keys = buildList {
            SettingsResourceRegistry.getInstance().allEntries.forEach { entry ->
                addAll(widgetKeys(context, entry.preferencesResId))
            }
            fun add(type: SettingType, vararg ids: Int) {
                ids.forEach { add(SettingKey(context.getString(it), type)) }
            }
            add(
                SettingType.INT,
                R.string.last_used_preferences_version,
                R.string.default_download_threads,
                R.string.popup_saved_x_key,
                R.string.popup_saved_y_key,
                R.string.last_resize_mode,
                R.string.disabled_media_tunneling_automatically_key,
                R.string.media_tunneling_device_blacklist_version,
                *NotificationConstants.SLOT_PREF_KEYS
            )
            add(SettingType.LONG, R.string.screen_brightness_timestamp_key)
            add(
                SettingType.FLOAT,
                R.string.playback_speed_key,
                R.string.playback_pitch_key,
                R.string.adjustment_step_key,
                R.string.screen_brightness_key,
                R.string.popup_saved_width_key
            )
            add(
                SettingType.STRING,
                R.string.saved_tabs_key,
                R.string.current_service_key,
                R.string.preferred_open_action_last_selected_key,
                R.string.last_used_download_type,
                R.string.download_path_audio_key,
                R.string.download_path_video_key,
                R.string.import_export_data_path,
                R.string.caption_user_set_key,
                R.string.stream_info_selected_tab_key,
                R.string.subscriptions_filter_service_key,
                R.string.subscriptions_sort_order_key,
                R.string.subscriptions_manual_order_key
            )
            add(
                SettingType.BOOLEAN,
                R.string.playback_skip_silence_key,
                R.string.popup_remember_size_pos_key,
                R.string.playback_adjust_by_semitones_key,
                R.string.feed_show_watched_items_key,
                R.string.feed_show_partially_watched_items_key,
                R.string.feed_show_future_items_key,
                R.string.library_history_sort_key,
                R.string.browse_hide_live_key
            )
            add(SettingType.STRING_SET, R.string.sponsor_block_whitelist_key)
            add(SettingKey(EntryDbKeys.PREF_KEY_JSON_DB, SettingType.STRING))
            add(SettingKey(EntryDbKeys.PREF_KEY_JSON_DB_RECOVERY, SettingType.STRING_SET))
            add(SettingKey(MainActivity.KEY_IS_IN_BACKGROUND, SettingType.BOOLEAN))
            add(SettingKey(KEY_MAIN_PAGE_CHANGE, SettingType.BOOLEAN))
            add(SettingKey(KEY_THEME_CHANGE, SettingType.BOOLEAN))
            add(SettingKey("linear", SettingType.BOOLEAN))
            add(SettingKey(DiagnosticPrivacy.CAPTURE_OPT_IN_KEY, SettingType.BOOLEAN))
            add(
                SettingKey(
                    context.getString(R.string.show_search_suggestions_key),
                    SettingType.STRING_SET,
                    typeSince = 4
                )
            )
        }
        return SettingsRegistry(version, MigrationManager.LEGACY_VERSION, keys)
    }

    private fun widgetKeys(context: Context, resource: Int): List<SettingKey> = buildList {
        context.resources.getXml(resource).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                val type = when (xml.name.substringAfterLast('.')) {
                    "SwitchPreferenceCompat", "SwitchPreference", "CheckBoxPreference" -> SettingType.BOOLEAN

                    "MultiSelectListPreference" -> SettingType.STRING_SET

                    "ListPreference", "DurationListPreference", "EditTextPreference",
                    "EditColorPreference", "SponsorBlockApiUrlPreference" -> SettingType.STRING

                    "SeekBarPreference" -> SettingType.INT

                    else -> continue
                }
                val key = sequenceOf(APP, ANDROID).firstNotNullOfOrNull { namespace ->
                    val id = xml.getAttributeResourceValue(namespace, "key", 0)
                    if (id != 0) context.getString(id) else xml.getAttributeValue(namespace, "key")
                } ?: continue
                add(SettingKey(key, type))
            }
        }
    }
}
