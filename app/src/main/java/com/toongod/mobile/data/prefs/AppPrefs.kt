package com.toongod.mobile.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.toongod.mobile.data.model.AutoScrollSpeed

/**
 * Minimal persistent settings for ToonGod Mobile.
 */
class AppPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var baseUrl: String
        get() = normalizeBaseUrl(prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL)
        set(value) {
            prefs.edit().putString(KEY_BASE_URL, normalizeBaseUrl(value)).commit()
        }

    var autoScrollSpeed: AutoScrollSpeed
        get() = AutoScrollSpeed.fromName(prefs.getString(KEY_AUTO_SCROLL_SPEED, AutoScrollSpeed.OFF.name))
        set(value) {
            prefs.edit().putString(KEY_AUTO_SCROLL_SPEED, value.name).commit()
        }

    var chapterSortDescending: Boolean
        get() = prefs.getBoolean(KEY_CHAPTER_SORT_DESC, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CHAPTER_SORT_DESC, value).commit()
        }

    /**
     * When false (default), screens stay locked to Portrait. When true, follows sensor rotation.
     */
    var allowAutoRotate: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_AUTO_ROTATE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ALLOW_AUTO_ROTATE, value).commit()
        }

    fun resetBaseUrl() {
        baseUrl = DEFAULT_BASE_URL
    }

    companion object {
        private const val PREFS_NAME = "toongod_mobile_prefs"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_AUTO_SCROLL_SPEED = "auto_scroll_speed"
        private const val KEY_CHAPTER_SORT_DESC = "chapter_sort_desc"
        private const val KEY_ALLOW_AUTO_ROTATE = "allow_auto_rotate"

        const val DEFAULT_BASE_URL = "https://toongod.org"

        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return DEFAULT_BASE_URL
            val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
            return withScheme.trimEnd('/')
        }
    }
}
