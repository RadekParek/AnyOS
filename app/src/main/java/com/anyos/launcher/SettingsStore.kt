package com.anyos.launcher

import android.content.Context

/**
 * One user-adjustable backend option.
 *
 * [values] is what the PS5 UI shows, [wire] is the exact value handed to the
 * backend (intent extra / CLI flag). Index 0 of [values]/[wire] is the default.
 */
data class SettingSpec(
    val key: String,
    val label: String,
    val detail: String,
    val values: List<String>,
    val wire: List<String> = values,
    val defaultIndex: Int = 0
) {
    val default: String get() = wire[defaultIndex.coerceIn(0, wire.lastIndex)]
    val defaultValue: String get() = values[defaultIndex.coerceIn(0, values.lastIndex)]

    fun wireFor(display: String): String {
        val idx = values.indexOf(display)
        return if (idx >= 0) wire[idx] else display
    }

    fun displayFor(wireValue: String?): String {
        if (wireValue == null) return defaultValue
        val idx = wire.indexOf(wireValue)
        return if (idx >= 0) values[idx] else defaultValue
    }
}

/**
 * Per-platform settings catalog for all 6 AnyOS backends.
 *
 * Keys are the exact option names each emulator core understands:
 *  - PS5  -> KytyPS5 Plus `LauncherSettings` (resolution / render_scale / gpu_turbo / HUD / touch).
 *  - PS4  -> Bachata S4+ `emulator_settings` (vulkan_driver) via the AnyOS boot trampoline.
 *  - PC   -> GameHub Lite+ container (FrameGen / DXVK / Vulkan ICD / resolution).
 *  - iOS  -> HyperHLE Reborn real CLI flags (`--landscape-left`, `--scale-hack=`, `--deadzone=` …).
 *  - NSW  -> Eden SX2A (renderer / resolution / docked / vsync / async shaders).
 *  - X360 -> X360 Mobile (resolution / FPS cap / vsync / touch overlay).
 */
object PlatformSettings {

    val ps5 = listOf(
        SettingSpec(
            key = "resolution",
            label = "Output Resolution",
            detail = "Guest render resolution handed to the KytyPS5 Plus core.",
            values = listOf("1080p", "720p"),
            wire = listOf("1080", "720")
        ),
        SettingSpec(
            key = "render_scale",
            label = "Internal Render Scale",
            detail = "Frame targets are allocated at this fraction; output stays at the chosen resolution.",
            values = listOf("Native (100%)", "75%", "50%"),
            wire = listOf("1.0", "0.75", "0.5")
        ),
        SettingSpec(
            key = "gpu_turbo",
            label = "GPU Turbo (~1.85x)",
            detail = "Runs the GPU at a higher clock. Faster, but hotter.",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        ),
        SettingSpec(
            key = "hud",
            label = "Performance HUD",
            detail = "Overlay FPS / GPU telemetry while a game runs.",
            values = listOf("Off", "Compact", "Full"),
            wire = listOf("false", "compact", "full")
        ),
        SettingSpec(
            key = "touch_controls",
            label = "On-screen Controls",
            detail = "Show the touch gamepad overlay (hidden automatically when a controller is connected).",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        )
    )

    val ps4 = listOf(
        SettingSpec(
            key = "vulkan_driver",
            label = "Vulkan Driver",
            detail = "Bachata S4+ renders through Turnip by default; System uses the device driver.",
            values = listOf("Turnip 26.1.0", "System Vulkan"),
            wire = listOf("TURNIP_26_1_0", "SYSTEM")
        ),
        SettingSpec(
            key = "frame_pacing",
            label = "Frame Pacing",
            detail = "Prefers a locked 30 fps or an unlocked frame rate.",
            values = listOf("Unlocked", "Locked 30"),
            wire = listOf("unlocked", "30")
        ),
        SettingSpec(
            key = "touch_overlay",
            label = "On-screen Controls",
            detail = "Show the PS4 touch gamepad overlay.",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        )
    )

    val pc = listOf(
        SettingSpec(
            key = "frame_gen",
            label = "Frame Generation",
            detail = "GameHub Lite+ BhFrameGen multiplier (2x-4x interpolated frames).",
            values = listOf("Off", "2x", "3x", "4x"),
            wire = listOf("0", "2", "3", "4")
        ),
        SettingSpec(
            key = "dxvk_version",
            label = "DXVK Version",
            detail = "Direct3D -> Vulkan translation layer used by the Wine container.",
            values = listOf("DXVK 2.3.1", "DXVK 1.7.2", "WineD3D"),
            wire = listOf("2.3.1", "1.7.2", "wined3d")
        ),
        SettingSpec(
            key = "vulkan_driver",
            label = "Vulkan Driver",
            detail = "Turnip gives Adreno devices newer Vulkan features.",
            values = listOf("Turnip (bundled)", "System Vulkan"),
            wire = listOf("turnip", "system")
        ),
        SettingSpec(
            key = "resolution_scale",
            label = "Resolution Scale",
            detail = "Render scale for the Windows container.",
            values = listOf("100%", "75%", "50%"),
            wire = listOf("1.0", "0.75", "0.5")
        ),
        SettingSpec(
            key = "fps_limit",
            label = "FPS Limit",
            detail = "Caps container frame rate to save battery and heat.",
            values = listOf("60", "30", "Unlimited"),
            wire = listOf("60", "30", "0")
        )
    )

    val ios = listOf(
        SettingSpec(
            key = "orientation",
            label = "Forced Orientation",
            detail = "touchHLE CLI flag: --landscape-left / --landscape-right.",
            values = listOf("Auto (Info.plist)", "Landscape Left", "Landscape Right"),
            wire = listOf("", "--landscape-left", "--landscape-right")
        ),
        SettingSpec(
            key = "scale_hack",
            label = "Scale Hack",
            detail = "Render at a multiple of the native iPhone resolution (--scale-hack).",
            values = listOf("Original", "2x", "3x", "4x"),
            wire = listOf("", "2", "3", "4")
        ),
        SettingSpec(
            key = "deadzone",
            label = "Analog Deadzone",
            detail = "Controller deadzone for touch/analog input (--deadzone).",
            values = listOf("Default", "Tight 0.05", "Wide 0.20", "Off 0.0"),
            wire = listOf("", "0.05", "0.2", "0")
        ),
        SettingSpec(
            key = "fps_limit",
            label = "FPS Limit",
            detail = "--fps-limit matches the frame rate the original app expects.",
            values = listOf("Unlimited", "60", "30"),
            wire = listOf("", "60", "30")
        ),
        SettingSpec(
            key = "gles2_compat",
            label = "GLES2 Compatibility",
            detail = "Use the desktop OpenGL 2.1 compatibility backend (--gles2-compat).",
            values = listOf("Off", "On"),
            wire = listOf("", "--gles2-compat")
        ),
        SettingSpec(
            key = "fix_movie_player",
            label = "Movie Player Fix",
            detail = "Fixes cutscene playback for some apps (--fix-movie-player).",
            values = listOf("Off", "On"),
            wire = listOf("", "--fix-movie-player")
        ),
        SettingSpec(
            key = "fix_text",
            label = "Text Fix",
            detail = "Corrects broken text rendering (--fix-text).",
            values = listOf("Off", "On"),
            wire = listOf("", "--fix-text")
        ),
        SettingSpec(
            key = "no_gles3",
            label = "Disable GLES3",
            detail = "Force the GLES2 path for apps that break on GLES3 (--no-gles3).",
            values = listOf("Off", "On"),
            wire = listOf("", "--no-gles3")
        )
    )

    val switch = listOf(
        SettingSpec(
            key = "renderer",
            label = "Renderer",
            detail = "Eden SX2A graphics backend.",
            values = listOf("Vulkan", "OpenGL"),
            wire = listOf("vulkan", "opengl")
        ),
        SettingSpec(
            key = "resolution_scale",
            label = "Resolution Scale",
            detail = "Docked-style render multiplier.",
            values = listOf("1x (Native)", "0.75x", "0.5x", "2x"),
            wire = listOf("1", "0.75", "0.5", "2")
        ),
        SettingSpec(
            key = "docked",
            label = "Console Mode",
            detail = "Docked raises clocks and resolution; Handheld favours battery.",
            values = listOf("Handheld", "Docked"),
            wire = listOf("false", "true")
        ),
        SettingSpec(
            key = "vsync",
            label = "V-Sync",
            detail = "Synchronise presentation to the display refresh.",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        ),
        SettingSpec(
            key = "async_shaders",
            label = "Asynchronous Shaders",
            detail = "Compiles shaders in the background to reduce stutter.",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        )
    )

    val xbox = listOf(
        SettingSpec(
            key = "resolution",
            label = "Render Resolution",
            detail = "X360 Mobile output resolution.",
            values = listOf("Native", "1080p", "720p"),
            wire = listOf("native", "1080", "720")
        ),
        SettingSpec(
            key = "fps_limit",
            label = "FPS Limit",
            detail = "Frame cap passed to the X360 core.",
            values = listOf("60", "30", "Unlimited"),
            wire = listOf("60", "30", "0")
        ),
        SettingSpec(
            key = "vsync",
            label = "V-Sync",
            detail = "Synchronise presentation to the display refresh.",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        ),
        SettingSpec(
            key = "touch_overlay",
            label = "On-screen Controls",
            detail = "Show the Xbox touch gamepad overlay.",
            values = listOf("On", "Off"),
            wire = listOf("true", "false")
        )
    )

    fun specs(platformId: String): List<SettingSpec> = when (platformId) {
        "ps5" -> ps5
        "ps4" -> ps4
        "pc" -> pc
        "ios" -> ios
        "switch" -> switch
        "xbox" -> xbox
        else -> ps5
    }

    fun spec(platformId: String, key: String): SettingSpec? =
        specs(platformId).firstOrNull { it.key == key }
}

/**
 * Persists two layers of configuration for all 6 platforms:
 *
 *  1. **Per-platform defaults** — every game on PS5 uses the PS5 defaults unless overridden.
 *  2. **Per-game overrides**   — an optional value for one specific title, keyed by the
 *     game id, that shadows the platform default for that title only.
 *
 * `effective()` resolves the override chain and is what [Launcher] forwards to the backend.
 */
class SettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- platform defaults

    fun platformWire(platformId: String, key: String): String {
        val spec = PlatformSettings.spec(platformId, key) ?: return ""
        return prefs.getString("p:$platformId:$key", null) ?: spec.default
    }

    fun platformDisplay(platformId: String, key: String): String {
        val spec = PlatformSettings.spec(platformId, key) ?: return ""
        return spec.displayFor(platformWire(platformId, key))
    }

    fun setPlatformValue(platformId: String, key: String, displayValue: String) {
        val spec = PlatformSettings.spec(platformId, key) ?: return
        prefs.edit().putString("p:$platformId:$key", spec.wireFor(displayValue)).apply()
    }

    fun resetPlatform(platformId: String) {
        val editor = prefs.edit()
        PlatformSettings.specs(platformId).forEach { editor.remove("p:$platformId:${it.key}") }
        editor.apply()
    }

    // ---------------------------------------------------------------- per-game overrides

    fun gameOverrideWire(gameId: String, key: String): String? =
        prefs.getString("g:$gameId:$key", null)

    fun gameOverrideDisplay(gameId: String, key: String): String? {
        val raw = gameOverrideWire(gameId, key) ?: return null
        val platformId = platformOfGame(gameId)
        val spec = PlatformSettings.spec(platformId, key) ?: return raw
        return spec.displayFor(raw)
    }

    fun hasOverride(gameId: String, key: String): Boolean =
        prefs.contains("g:$gameId:$key")

    fun setGameOverride(gameId: String, platformId: String, key: String, displayValue: String) {
        val spec = PlatformSettings.spec(platformId, key) ?: return
        prefs.edit().putString("g:$gameId:$key", spec.wireFor(displayValue)).apply()
    }

    fun clearGameOverride(gameId: String, key: String) {
        prefs.edit().remove("g:$gameId:$key").apply()
    }

    fun clearGameOverrides(gameId: String, platformId: String) {
        val editor = prefs.edit()
        PlatformSettings.specs(platformId).forEach { editor.remove("g:$gameId:${it.key}") }
        editor.apply()
    }

    fun overrideCount(gameId: String, platformId: String): Int =
        PlatformSettings.specs(platformId).count { hasOverride(gameId, it.key) }

    /** Registers which platform a game belongs to so per-game keys can be decoded later. */
    fun bindGame(gameId: String, platformId: String) {
        prefs.edit().putString("gplat:$gameId", platformId).apply()
    }

    fun platformOfGame(gameId: String): String =
        prefs.getString("gplat:$gameId", null) ?: "ps5"

    // ---------------------------------------------------------------- resolution chain

    /** Per-game override -> platform default -> spec default. */
    fun effectiveWire(gameId: String, platformId: String, key: String): String {
        gameOverrideWire(gameId, key)?.let { return it }
        return platformWire(platformId, key)
    }

    fun effectiveDisplay(gameId: String, platformId: String, key: String): String {
        val spec = PlatformSettings.spec(platformId, key) ?: return ""
        return spec.displayFor(effectiveWire(gameId, platformId, key))
    }

    fun effectiveFor(game: Game, platform: Platform, key: String): String =
        effectiveWire(game.id, platform.id, key)

    /** HyperHLE Reborn CLI flags (`--landscape-left`, `--scale-hack=2`, …) for one title. */
    fun iosCliFlags(game: Game): List<String> {
        val flags = mutableListOf<String>()
        PlatformSettings.ios.forEach { spec ->
            val wire = effectiveWire(game.id, "ios", spec.key)
            if (wire.isNotBlank()) {
                flags.add(
                    when (spec.key) {
                        "scale_hack" -> "--scale-hack=$wire"
                        "deadzone" -> "--deadzone=$wire"
                        "fps_limit" -> "--fps-limit=$wire"
                        else -> wire
                    }
                )
            }
        }
        return flags
    }

    private companion object {
        const val PREFS = "anyos_config"
    }
}
