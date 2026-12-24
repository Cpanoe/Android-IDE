package com.cpanoe.androidide.data

import android.content.Context

/**
 * 编辑器偏好设置。
 *
 * 这里只放"改了就立刻生效、不需要重启"的项，避免引入一套复杂的配置系统。
 */
data class EditorPreferences(
    val fontSize: Float = 13f,
    val tabWidth: Int = 4,
    val wordWrap: Boolean = false,
    val showLineNumbers: Boolean = true,
    /**
     * 是否使用旧版界面（IDEA 配色）。
     *
     * 默认 false = 新版界面。设置里的「切换旧版 UI / 切换新版 UI」改的就是这一项，
     * 改完立即生效并写进 SharedPreferences，下次启动仍然是上次选的界面。
     */
    val legacyUi: Boolean = false,
) {
    companion object {
        val FONT_SIZE_RANGE = 10f..24f
        val TAB_WIDTH_OPTIONS = listOf(2, 4, 8)
    }
}

/** 用 SharedPreferences 持久化编辑偏好，文件很小，不需要 Room。 */
class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("editor-settings", Context.MODE_PRIVATE)

    fun load(): EditorPreferences = EditorPreferences(
        fontSize = prefs.getFloat(KEY_FONT_SIZE, 13f).coerceIn(
            EditorPreferences.FONT_SIZE_RANGE.start,
            EditorPreferences.FONT_SIZE_RANGE.endInclusive,
        ),
        tabWidth = prefs.getInt(KEY_TAB_WIDTH, 4).takeIf { it in EditorPreferences.TAB_WIDTH_OPTIONS } ?: 4,
        wordWrap = prefs.getBoolean(KEY_WORD_WRAP, false),
        showLineNumbers = prefs.getBoolean(KEY_LINE_NUMBERS, true),
        legacyUi = prefs.getBoolean(KEY_LEGACY_UI, false),
    )

    fun save(preferences: EditorPreferences) {
        prefs.edit()
            .putFloat(KEY_FONT_SIZE, preferences.fontSize)
            .putInt(KEY_TAB_WIDTH, preferences.tabWidth)
            .putBoolean(KEY_WORD_WRAP, preferences.wordWrap)
            .putBoolean(KEY_LINE_NUMBERS, preferences.showLineNumbers)
            .putBoolean(KEY_LEGACY_UI, preferences.legacyUi)
            .apply()
    }

    private companion object {
        const val KEY_FONT_SIZE = "fontSize"
        const val KEY_TAB_WIDTH = "tabWidth"
        const val KEY_WORD_WRAP = "wordWrap"
        const val KEY_LINE_NUMBERS = "lineNumbers"
        const val KEY_LEGACY_UI = "legacyUi"
    }
}
