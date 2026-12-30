package app.slap.stickers.data

import android.content.Context
import android.content.SharedPreferences
import app.slap.stickers.model.CanvasBackgroundMode

/**
 * Lightweight SharedPreferences-backed store for SLAP user defaults.
 */
class UserPreferencesStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLastPackAuthor(): String {
        val stored = prefs.getString(KEY_LAST_PACK_AUTHOR, null)?.trim()
        return if (stored.isNullOrEmpty()) DEFAULT_PACK_AUTHOR else stored
    }

    fun setLastPackAuthor(author: String) {
        val clean = author.trim().take(MAX_AUTHOR_LENGTH)
        if (clean.isNotEmpty()) {
            prefs.edit().putString(KEY_LAST_PACK_AUTHOR, clean).apply()
        }
    }

    fun getCanvasBackgroundMode(): CanvasBackgroundMode {
        val raw = prefs.getString(KEY_CANVAS_BACKGROUND, null)
        return CanvasBackgroundMode.entries.firstOrNull { it.name == raw }
            ?: CanvasBackgroundMode.WHATSAPP_DARK
    }

    fun setCanvasBackgroundMode(mode: CanvasBackgroundMode) {
        prefs.edit().putString(KEY_CANVAS_BACKGROUND, mode.name).apply()
    }

    fun getStaticOutlineWidthPx(): Float {
        val raw = prefs.getFloat(KEY_STATIC_OUTLINE_WIDTH, DEFAULT_OUTLINE_WIDTH_PX)
        return raw.coerceIn(0f, 24f)
    }

    fun setStaticOutlineWidthPx(widthPx: Float) {
        prefs.edit().putFloat(KEY_STATIC_OUTLINE_WIDTH, widthPx.coerceIn(0f, 24f)).apply()
    }

    fun getStaticOutlineColorArgb(): Int {
        return prefs.getInt(KEY_STATIC_OUTLINE_COLOR, DEFAULT_OUTLINE_COLOR_ARGB)
    }

    fun setStaticOutlineColorArgb(argb: Int) {
        prefs.edit().putInt(KEY_STATIC_OUTLINE_COLOR, argb).apply()
    }

    fun getPreferSmartCutout(): Boolean {
        return prefs.getBoolean(KEY_PREFER_SMART_CUTOUT, DEFAULT_PREFER_SMART_CUTOUT)
    }

    fun setPreferSmartCutout(preferSmartCutout: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_SMART_CUTOUT, preferSmartCutout).apply()
    }

    internal fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        const val PREFS_NAME = "slap_user_prefs"
        const val DEFAULT_PACK_AUTHOR = "SLAP Studio"
        const val DEFAULT_OUTLINE_WIDTH_PX = 8f
        val DEFAULT_OUTLINE_COLOR_ARGB: Int = 0xFFFFFFFF.toInt()
        const val DEFAULT_PREFER_SMART_CUTOUT = true
        private const val MAX_AUTHOR_LENGTH = 40

        private const val KEY_LAST_PACK_AUTHOR = "last_pack_author"
        private const val KEY_CANVAS_BACKGROUND = "canvas_background_mode"
        private const val KEY_STATIC_OUTLINE_WIDTH = "static_outline_width_px"
        private const val KEY_STATIC_OUTLINE_COLOR = "static_outline_color_argb"
        private const val KEY_PREFER_SMART_CUTOUT = "prefer_smart_cutout"
    }
}
