package com.anyos.launcher

import java.util.Locale

/**
 * Catalogue of AnyOS's integrated console/OS backends and the store directory.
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
        ),
        // Not an emulator: Android packages (including 32-bit builds) that the
        // library can hold and the launcher can install and boot directly.
        Platform(
            id = "apk",
            name = "Android APK",
            shortBadge = "APK",
            backend = "AnyOS Installer",
            sourceDir = "",
            repo = "https://apkports.com/games",
            defaultPackageName = "",
            alternatePackages = emptyList(),
            bundledAssetPath = "",
            formatsHint = ".apk (32-bit and 64-bit), .xapk, .apks",
            requirements = "Any Android package. Play installs it through the Android package installer, then opens it.",
            accent = 0xFF16A34A.toInt(),
            glowColor = 0xFF065F46.toInt()
        )
    )

    fun platform(id: String): Platform = platforms.firstOrNull { it.id == id } ?: platforms[0]

    /**
     * Game store directory. Every entry opens inside AnyOS's own store screen
     * (no browser hand-off) and downloads land directly in the game library.
     */
    val store = listOf(
        StoreItem("Browse every port (756)", "apk", "APKPorts", "https://apkports.com/games"),
        StoreItem("Grand Theft Auto V", "apk", "APKPorts · v1.61", "https://apkports.com/game/grand-theft-auto-v-0ed7d4"),
        StoreItem("Grand Theft Auto IV", "apk", "APKPorts · v0.5.9.3", "https://apkports.com/game/grand-theft-auto-iv-0b812f"),
        StoreItem("Counter-Strike: Global Offensive", "apk", "APKPorts · v1.0", "https://apkports.com/game/counter-strikeglobal-offensive-46c692"),
        StoreItem("Call of Duty 4: Modern Warfare", "apk", "APKPorts · v0.5.9", "https://apkports.com/game/call-of-duty-4-modern-warfare-6c0fa5"),
        StoreItem("God of War Collection", "apk", "APKPorts · v0.1.2", "https://apkports.com/game/god-of-war-collection-595ca9"),
        StoreItem("Need for Speed: Most Wanted", "apk", "APKPorts · v0.5.7", "https://apkports.com/game/need-for-speed-most-wanted-386519"),
        StoreItem("Need for Speed: Underground 2", "apk", "APKPorts · v0.14.17", "https://apkports.com/game/need-for-speed-underground-2-c1888a"),
        StoreItem("Red Dead Revolver", "apk", "APKPorts · v1.0", "https://apkports.com/game/red-dead-revolver-07b16c"),
        StoreItem("GoldenEye 007", "apk", "APKPorts · v0.1.0", "https://apkports.com/game/goldeneye-007-1eac81"),
        StoreItem("BioShock", "apk", "APKPorts · v0.2-dev", "https://apkports.com/game/bioshock-34643c"),
        StoreItem("Far Cry 1", "apk", "APKPorts · v1.0.0", "https://apkports.com/game/far-cry-1-ed2e6f"),
        StoreItem("Celeste", "apk", "APKPorts · v1.5.0", "https://apkports.com/game/celeste-536a5f"),
        StoreItem("Shovel Knight: Treasure Trove", "apk", "APKPorts · v1.0.1", "https://apkports.com/game/shovel-knight-treasure-trove-bf35d1"),
        StoreItem("Pikmin", "apk", "APKPorts · v1.0.0", "https://apkports.com/game/pikmin-b2bcc9"),
        StoreItem("i love katamari", "apk", "APKPorts · v1.0.2", "https://apkports.com/game/i-love-katamari-6a4f20"),
        StoreItem("NARUTO SHIPPUDEN: Ultimate Ninja STORM 4", "apk", "APKPorts · v1.2", "https://apkports.com/game/naruto-shippuden-ultimate-ninja-storm-4-ce65b1"),
        StoreItem("Pro Evolution Soccer 2018", "apk", "APKPorts · v0.3.0", "https://apkports.com/game/pro-evolution-soccer-2018-e4484a"),
        StoreItem("Painkiller: Hell Wars", "apk", "APKPorts · v1.0", "https://apkports.com/game/painkiller-hell-wars-686e8e"),
        StoreItem("ZERO Sievert", "apk", "APKPorts · v2.7-experimental", "https://apkports.com/game/zero-sievert-31dd3f"),
        StoreItem("Everything is Crab", "apk", "APKPorts · v1.3.0", "https://apkports.com/game/everything-is-crab-203449"),
        StoreItem("James Bond 007: From Russia with Love", "apk", "APKPorts · v1.1", "https://apkports.com/game/james-bond-007-from-russia-with-love-49be18"),
        StoreItem("Mahou Shoujo Madoka Magica: Grief Syndrome", "apk", "APKPorts · v1.0", "https://apkports.com/game/mahou-shoujo-madoka-magica-grief-syndrome-41e42e"),
        StoreItem("The Coma 3: Bloodlines", "apk", "APKPorts · v1.0", "https://apkports.com/game/the-coma-3-bloodlines-26a499"),
        StoreItem("Search APKPorts", "apk", "APKPorts", "https://apkports.com/search")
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
