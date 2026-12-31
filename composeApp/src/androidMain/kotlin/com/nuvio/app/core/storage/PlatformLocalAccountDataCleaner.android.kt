package com.nuvio.app.core.storage

import android.content.Context
import com.nuvio.app.features.addons.AddonHttpClientProvider

internal actual object PlatformLocalAccountDataCleaner {
    // DownloadsStorage is not wiped: the files and the transfers of the system are the device's.
    actual val keepsDownloads: Boolean = true

    /** AccountStoresTest fails for a name that is neither here nor in [staysOnTheDevice]. */
    private val preferenceNames = listOf(
        "episode_shuffle",
        "nuvio_addons",
        "nuvio_library",
        "nuvio_library_display_settings",
        "nuvio_catalog_filters",
        "nuvio_home_catalog_settings",
        "nuvio_player_settings",
        "torrent_settings",
        "nuvio_profile_cache",
        "nuvio_avatar_cache",
        "nuvio_profile_pin_cache",
        "nuvio_theme_settings",
        "nuvio_poster_card_style",
        "nuvio_debrid_settings",
        "nuvio_mdblist_settings",
        "nuvio_mdblist_auth",
        "nuvio_mdblist_sync",
        "nuvio_mdblist_scores",
        "nuvio_mdblist_quota",
        "nuvio_scores_server",
        "nuvio_auth",
        "nuvio_trakt_auth",
        "nuvio_simkl_auth",
        "nuvio_simkl_sync",
        "nuvio_trakt_library",
        "nuvio_trakt_settings",
        "nuvio_watched",
        "nuvio_stream_link_cache",
        "nuvio_stream_badge_settings",
        "nuvio_continue_watching_preferences",
        "nuvio_cw_enrichment",
        "nuvio_episode_release_notifications",
        "nuvio_episode_release_notifications_platform",
        "nuvio_calendar",
        "nuvio_watch_progress",
        "nuvio_discover_selection",
        "nuvio_collection_mobile_settings",
        "nuvio_collections",
        "nuvio_plugins",
        "nuvio_member_access",
        "nuvio_tmdb_settings",
        "nuvio_rpdb_settings",
        "nuvio_custom_poster_url",
        "nuvio_search_history",
        "nuvio_card_depth_style",
        "nuvio_meta_screen_settings",
        "nuvio_season_view_mode",
        "nuvio_autosync_settings",
        "nuvio_trakt_comments",
        "nuvio_trakt_sync",
        "nuvio_trakt_episode_mappings",
        // What was watched, and how.
        "nuvio_audio_sync",
        "nuvio_binge_group_cache",
        "nuvio_player_track_preferences",
        "nuvio_resume_prompt",
        // Their owners clear these too, with what they have in memory.
        "nuvio_server_title_numbers",
        "nuvio_servers",
        "usenet_indexer_state",
        "usenet_source_stats",
        "usenet_sources",
        "usenet_startup_diagnostics",
        "usenet_unplayable_releases",
    )

    /** What belongs to the device, with the reason. */
    internal val staysOnTheDevice = mapOf(
        "nuviodv_byparr" to "the optional relay address is set for this device, not a profile or account",
        "app_icon_settings" to "the launcher shows the icon, whoever is signed in",
        "nuvio_audio_sync_settings" to "how much this device may read and compute, for all profiles",
        "nuvio_download_live_notifications" to "the notifications of the downloads below",
        "nuvio_downloads" to "the files are on the device, and without the list nobody finds or deletes them",
        "nuvio_sentry_settings" to "the consent to crash reports is the device's",
        "nuvio_sync_client_identity" to "a random name of this installation, not of an account",
        "nuvio_updater" to "the updates of the app",
        "server_configuration" to "the server to sign in to, chosen before there is an account",
        "usenet_performance" to "the engine's limits on this device, for all profiles",
    )

    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    actual fun wipe() {
        val context = appContext ?: return
        preferenceNames.forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
        context.filesDir.resolve("nuvio_plugin_scrapers").deleteRecursively()
        // The addresses of addons can hold their keys.
        runCatching { AddonHttpClientProvider.get().cache?.evictAll() }
    }
}
