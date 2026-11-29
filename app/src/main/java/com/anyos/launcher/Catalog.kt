package com.anyos.launcher

import java.util.Locale

/**
 * Catalogue of AnyOS's 6 integrated console/OS backends and store directory.
 * Runtime package IDs are automatically overridden by assets/backends/manifest.json
 * when bundled cores are present, with fallback to defaultPackageName / alternatePackages.
 */
object Catalog {

    val platforms = listOf(
        Platform(
            id = "ps5",
            name = "PlayStation 5",
            shortBadge = "PS5",
            backend = "KytyPS5 Plus",
            sourceDir = "backends/kytyps5-plus",
            repo = "https://github.com/erickmendes22/KytyPS5Plus-Android",
            defaultPackageName = "com.kytyps5.plus",
            alternatePackages = listOf("com.kytyps5.android"),
            bundledAssetPath = "backends/ps5.apk",
            formatsHint = "Extracted PS5 folders (sce_sys/param.json + eboot.bin), .zar, .exfat, .elf",
            requirements = "Android 12+, arm64, Vulkan GPU (Adreno 8xx / Turnip V32 bundled). Direct-boots into GameActivity.",
            accent = 0xFF2D7BFF.toInt(),
            glowColor = 0xFF1A4B9C.toInt()
        ),
        Platform(
            id = "ps4",
            name = "PlayStation 4",
            shortBadge = "PS4",
            backend = "Bachata S4+",
            sourceDir = "backends/bachata-s4-plus",
            repo = "https://github.com/erickmendes22/Bachata-S4-Plus",
            defaultPackageName = "com.bachatas4.android",
            alternatePackages = listOf("com.bachata.s4plus", "com.bachatas4.plus"),
            bundledAssetPath = "backends/ps4.apk",
            formatsHint = "PS4 folders (sce_sys/param.sfo + eboot.bin), .pkg, .self, .prx",
            requirements = "Android 10+, arm64, Vulkan GPU, 8 GB+ RAM recommended. Built-in ARM64/FEX PS4 runtime.",
            accent = 0xFF006FCD.toInt(),
            glowColor = 0xFF0D3E8A.toInt()
        ),
        Platform(
            id = "pc",
            name = "PC",
            shortBadge = "PC",
            backend = "GameHub Lite+",
            sourceDir = "backends/gamehub-lite-plus",
            repo = "https://github.com/Joshingtonn123/gamehub-lite-Plus",
            defaultPackageName = "gamehub.lite.Plus",
            alternatePackages = listOf("gamehub.lite", "com.xiaoji.egggame", "com.winlator"),
            bundledAssetPath = "backends/pc.apk",
            formatsHint = ".exe, .msi, .bat, or Windows game folders",
            requirements = "Offline, telemetry-free PC container runtime (Wine + Box64/FEX). Supports Local Game ID direct launch.",
            accent = 0xFFF59E0B.toInt(),
            glowColor = 0xFF78450A.toInt()
        ),
        Platform(
            id = "ios",
            name = "iPhone OS",
            shortBadge = "iOS",
            backend = "HyperHLE Reborn",
            sourceDir = "backends/hyperhle-reborn",
            repo = "https://github.com/KlugKlugTG/HyperHLE-Reborn",
            defaultPackageName = "org.hyperhle.reborn",
            alternatePackages = listOf(
                "org.hyperhle.reborn.unofficial",
                "org.hyperhle.reborn.preview",
                "org.touchhle.android"
            ),
            bundledAssetPath = "backends/ios.apk",
            formatsHint = ".ipa packages and .app bundles",
            requirements = "High-level iOS emulator with bundled ANGLE GLES. Patched to boot .ipa / .app games directly without picker.",
            accent = 0xFFA855F7.toInt(),
            glowColor = 0xFF4C1D95.toInt()
        ),
        Platform(
            id = "xbox",
            name = "Xbox 360",
            shortBadge = "X360",
            backend = "X360 Mobile",
            sourceDir = "backends/x360-mobile",
            repo = "https://github.com/Ashnar2602/X360-Mobile---OFFICIAL",
            defaultPackageName = "emu.x360mobile.com",
            alternatePackages = listOf("com.x360mobile", "emu.x360mobile"),
            bundledAssetPath = "backends/xbox.apk",
            formatsHint = ".iso, .xiso, .xex, .zar, default.xex folders, XBLA packages",
            requirements = "Android 11+, arm64, Vulkan GPU, 8 GB+ RAM. Official signed core with external frontend launch.",
            accent = 0xFF22C55E.toInt(),
            glowColor = 0xFF14532D.toInt()
        ),
        Platform(
            id = "switch",
            name = "Nintendo Switch",
            shortBadge = "NSW",
            backend = "Eden SX2A",
            sourceDir = "backends/eden-nx2-android",
            repo = "https://github.com/JaviiDeveloper/eden-nx2-android",
            defaultPackageName = "dev.eden.nx2",
            alternatePackages = listOf("dev.eden.eden_emulator", "dev.legacy.eden_emulator"),
            bundledAssetPath = "backends/switch.apk",
            formatsHint = "Switch 2 exefs/romfs folders, .nup, .nsp, .xci, .nro, .nca",
            requirements = "Android 13+ recommended, arm64, Adreno Vulkan GPU. Direct-boots via EmulationActivity.",
            accent = 0xFFEF4444.toInt(),
            glowColor = 0xFF7F1D1D.toInt()
        )
    )

    fun platform(id: String): Platform = platforms.firstOrNull { it.id == id } ?: platforms[0]

    val store = listOf(
        StoreItem("Astro Bot", "ps5", "PlayStation Store", "https://store.playstation.com/en-us/search/Astro%20Bot"),
        StoreItem("Dreaming Sarah", "ps5", "PlayStation Store", "https://store.playstation.com/en-us/search/Dreaming%20Sarah"),
        StoreItem("Elden Ring", "ps4", "PlayStation Store", "https://store.playstation.com/en-us/search/Elden%20Ring"),
        StoreItem("Sonic Mania", "ps4", "PlayStation Store", "https://store.playstation.com/en-us/search/Sonic%20Mania"),
        StoreItem("Bloodborne", "ps4", "PlayStation Store", "https://store.playstation.com/en-us/search/Bloodborne"),
        StoreItem("Grand Theft Auto V", "pc", "Steam", "https://store.steampowered.com/search/?term=Grand%20Theft%20Auto%20V"),
        StoreItem("The Elder Scrolls V: Skyrim", "pc", "Steam", "https://store.steampowered.com/search/?term=Skyrim"),
        StoreItem("Sekiro: Shadows Die Twice", "pc", "Steam", "https://store.steampowered.com/search/?term=Sekiro"),
        StoreItem("Cyberpunk 2077", "pc", "Steam", "https://store.steampowered.com/search/?term=Cyberpunk%202077"),
        StoreItem("BioShock", "ios", "App Store (Legacy 32-bit)", "https://apps.apple.com/us/search?term=BioShock"),
        StoreItem("Infinity Blade", "ios", "App Store (Legacy)", "https://apps.apple.com/us/search?term=Infinity%20Blade"),
        StoreItem("Geometry Dash", "ios", "App Store", "https://apps.apple.com/us/search?term=Geometry%20Dash"),
        StoreItem("Forza Horizon 2", "xbox", "Xbox Marketplace", "https://www.xbox.com/en-US/search?q=Forza%20Horizon%202"),
        StoreItem("Fable II", "xbox", "Xbox Marketplace", "https://www.xbox.com/en-US/search?q=Fable%20II"),
        StoreItem("Red Dead Redemption", "xbox", "Xbox Marketplace", "https://www.xbox.com/en-US/search?q=Red%20Dead%20Redemption"),
        StoreItem("Mario Kart World", "switch", "Nintendo eShop", "https://www.nintendo.com/us/search/?q=Mario%20Kart"),
        StoreItem("The Legend of Zelda: Breath of the Wild", "switch", "Nintendo eShop", "https://www.nintendo.com/us/search/?q=Breath%20of%20the%20Wild")
    )

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "Folder / Mounted"
        val gb = bytes / 1073741824.0
        val mb = bytes / 1048576.0
        val kb = bytes / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", kb)
        }
    }
}
