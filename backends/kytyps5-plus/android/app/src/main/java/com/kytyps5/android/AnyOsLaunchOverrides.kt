package com.kytyps5.android

import android.content.Intent
import com.kytyps5.android.hud.HudMode
import com.kytyps5.android.library.GameSettings

/**
 * AnyOS direct-boot overrides (AnyOS integration patch).
 *
 * AnyOS launches PS5 titles straight into [GameActivity] with
 * `com.kytyps5.plus.LAUNCH_GAME` + `game_path`. Alongside the game path it sends the
 * user's per-platform defaults and — when the user overrode something on a single
 * game's detail screen — matching `game_*` extras.
 *
 * Applies them here, before [MainActivity.launch], so the session boots with the
 * requested settings and the emulator UI is shown exactly once, already in-game.
 */
object AnyOsLaunchOverrides {

    private fun text(intent: Intent, key: String): String? =
        intent.getStringExtra(key)?.takeIf { it.isNotBlank() }

    private fun bool(intent: Intent, key: String): Boolean? =
        if (intent.hasExtra(key)) intent.getBooleanExtra(key, false) else null

    fun apply(settings: LauncherSettings, intent: Intent, gamePath: String) {
        // ----- per-platform defaults (AnyOS Settings > PlayStation 5)
        text(intent, "resolution")?.let { raw ->
            val digits = raw.filter { it.isDigit() }
            if (digits.isNotEmpty()) settings.resolution = Resolution.fromStorage(digits)
        }
        text(intent, "render_scale")?.let { raw ->
            settings.renderScale = RenderScale.fromStorage(
                when {
                    raw.endsWith("%") -> raw.dropLast(1).trim().toDoubleOrNull()?.div(100.0)?.toString() ?: raw
                    else -> raw
                }
            )
        }
        bool(intent, "gpu_turbo")?.let { settings.gpuTurbo = it }
        bool(intent, "touch_controls")?.let { settings.touchControlsEnabled = it }
        text(intent, "hud_mode")?.let { mode ->
            when (mode.lowercase()) {
                "full", "detailed", "true", "on" -> {
                    settings.hudEnabled = true
                    settings.hudMode = HudMode.FULL
                }
                "compact" -> {
                    settings.hudEnabled = true
                    settings.hudMode = HudMode.COMPACT
                }
                "minimal" -> {
                    settings.hudEnabled = true
                    settings.hudMode = HudMode.MINIMAL
                }
                else -> settings.hudEnabled = false
            }
        }

        // ----- per-game overrides (AnyOS game detail > Per-Game Config)
        val existing = settings.gameSettings(gamePath)
        var updated: GameSettings = existing

        text(intent, "game_resolution")?.let { raw ->
            val digits = raw.filter { it.isDigit() }
            if (digits.isNotEmpty()) updated = updated.copy(resolution = Resolution.fromStorage(digits))
        }
        text(intent, "game_render_scale")?.let { raw ->
            updated = updated.copy(renderScale = RenderScale.fromStorage(raw))
        }
        bool(intent, "game_gpu_turbo")?.let { updated = updated.copy(gpuTurbo = it) }
        bool(intent, "game_touch_controls")?.let { updated = updated.copy(touchControls = it) }
        text(intent, "game_hud_mode")?.let { mode ->
            updated = when (mode.lowercase()) {
                "full", "detailed", "true", "on" -> updated.copy(hud = true, hudMode = HudMode.FULL)
                "compact" -> updated.copy(hud = true, hudMode = HudMode.COMPACT)
                "minimal" -> updated.copy(hud = true, hudMode = HudMode.MINIMAL)
                else -> updated.copy(hud = false)
            }
        }

        if (updated != existing) settings.setGameSettings(gamePath, updated)
    }
}
