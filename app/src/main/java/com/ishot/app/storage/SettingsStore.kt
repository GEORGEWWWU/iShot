package com.ishot.app.storage

import android.content.Context
import com.ishot.app.audio.ShutterSoundStyle
import com.ishot.app.render.AspectRatioMode
import com.ishot.app.render.FilmFilterParams
import com.ishot.app.render.FilmPreset
import com.ishot.app.render.FrameStyle
import com.ishot.app.render.SignatureAnchor
import com.ishot.app.render.SignatureConfig
import com.ishot.app.render.SignatureFont
import com.ishot.app.render.StudioConfig

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("ishot_prefs_v1", Context.MODE_PRIVATE)

    fun loadStudioConfig(): StudioConfig {
        val presetName = prefs.getString(KEY_FILM_PRESET, FilmPreset.FUJI_CLASSIC_NEG.name)
        val preset = runCatching { FilmPreset.valueOf(presetName ?: "") }.getOrDefault(FilmPreset.FUJI_CLASSIC_NEG)

        val frameName = prefs.getString(KEY_FRAME_STYLE, FrameStyle.NONE.name)
        val frame = runCatching { FrameStyle.valueOf(frameName ?: "") }.getOrDefault(FrameStyle.NONE)

        val aspectName = prefs.getString(KEY_ASPECT_RATIO, AspectRatioMode.RATIO_3_4.name)
        val aspect = runCatching { AspectRatioMode.valueOf(aspectName ?: "") }.getOrDefault(AspectRatioMode.RATIO_3_4)

        val fontName = prefs.getString(KEY_SIG_FONT, SignatureFont.SACRAMENTO.name)
        val font = runCatching { SignatureFont.valueOf(fontName ?: "") }.getOrDefault(SignatureFont.SACRAMENTO)

        val anchorName = prefs.getString(KEY_SIG_ANCHOR, SignatureAnchor.BOTTOM_RIGHT.name)
        val anchor = runCatching { SignatureAnchor.valueOf(anchorName ?: "") }.getOrDefault(SignatureAnchor.BOTTOM_RIGHT)

        val soundName = prefs.getString(KEY_SHUTTER_SOUND, ShutterSoundStyle.LEICA_M.name)
        val sound = runCatching { ShutterSoundStyle.valueOf(soundName ?: "") }.getOrDefault(ShutterSoundStyle.LEICA_M)

        return StudioConfig(
            filter = FilmFilterParams(
                preset = preset,
                intensity = prefs.getFloat(KEY_FILM_INTENSITY, 0.85f),
                grain = prefs.getFloat(KEY_FILM_GRAIN, 0.18f),
                vignette = prefs.getFloat(KEY_FILM_VIGNETTE, 0.22f),
                warmth = prefs.getFloat(KEY_FILM_WARMTH, 0.0f)
            ),
            frame = frame,
            aspectRatio = aspect,
            signature = SignatureConfig(
                enabled = prefs.getBoolean(KEY_SIG_ENABLED, false),
                text = prefs.getString(KEY_SIG_TEXT, "Shot on iShot") ?: "Shot on iShot",
                font = font,
                anchor = anchor,
                offsetX = prefs.getFloat(KEY_SIG_OFFSET_X, 0f),
                offsetY = prefs.getFloat(KEY_SIG_OFFSET_Y, 0f),
                scale = prefs.getFloat(KEY_SIG_SCALE, 1.0f),
                alpha = prefs.getFloat(KEY_SIG_ALPHA, 0.88f)
            ),
            shutterSound = sound,
            filmWindSoundEnabled = prefs.getBoolean(KEY_FILM_WIND, false),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
            showGrid = prefs.getBoolean(KEY_SHOW_GRID, false)
        )
    }

    fun saveStudioConfig(config: StudioConfig) {
        prefs.edit()
            .putString(KEY_FILM_PRESET, config.filter.preset.name)
            .putFloat(KEY_FILM_INTENSITY, config.filter.intensity)
            .putFloat(KEY_FILM_GRAIN, config.filter.grain)
            .putFloat(KEY_FILM_VIGNETTE, config.filter.vignette)
            .putFloat(KEY_FILM_WARMTH, config.filter.warmth)
            .putString(KEY_FRAME_STYLE, config.frame.name)
            .putString(KEY_ASPECT_RATIO, config.aspectRatio.name)
            .putBoolean(KEY_SIG_ENABLED, config.signature.enabled)
            .putString(KEY_SIG_TEXT, config.signature.text)
            .putString(KEY_SIG_FONT, config.signature.font.name)
            .putString(KEY_SIG_ANCHOR, config.signature.anchor.name)
            .putFloat(KEY_SIG_OFFSET_X, config.signature.offsetX)
            .putFloat(KEY_SIG_OFFSET_Y, config.signature.offsetY)
            .putFloat(KEY_SIG_SCALE, config.signature.scale)
            .putFloat(KEY_SIG_ALPHA, config.signature.alpha)
            .putString(KEY_SHUTTER_SOUND, config.shutterSound.name)
            .putBoolean(KEY_FILM_WIND, config.filmWindSoundEnabled)
            .putBoolean(KEY_HAPTICS, config.hapticsEnabled)
            .putBoolean(KEY_SHOW_GRID, config.showGrid)
            .apply()
    }

    fun loadProXdrEnabled(): Boolean = prefs.getBoolean(KEY_PRO_XDR, true)

    fun saveProXdrEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PRO_XDR, enabled).apply()
    }

    companion object {
        private const val KEY_FILM_PRESET = "film_preset"
        private const val KEY_FILM_INTENSITY = "film_intensity"
        private const val KEY_FILM_GRAIN = "film_grain"
        private const val KEY_FILM_VIGNETTE = "film_vignette"
        private const val KEY_FILM_WARMTH = "film_warmth"
        private const val KEY_FRAME_STYLE = "frame_style"
        private const val KEY_ASPECT_RATIO = "aspect_ratio"
        private const val KEY_SIG_ENABLED = "sig_enabled"
        private const val KEY_SIG_TEXT = "sig_text"
        private const val KEY_SIG_FONT = "sig_font"
        private const val KEY_SIG_ANCHOR = "sig_anchor"
        private const val KEY_SIG_OFFSET_X = "sig_offset_x"
        private const val KEY_SIG_OFFSET_Y = "sig_offset_y"
        private const val KEY_SIG_SCALE = "sig_scale"
        private const val KEY_SIG_ALPHA = "sig_alpha"
        private const val KEY_SHUTTER_SOUND = "shutter_sound"
        private const val KEY_FILM_WIND = "film_wind_sound"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_SHOW_GRID = "show_grid"
        private const val KEY_PRO_XDR = "pro_xdr_enabled"
    }
}
