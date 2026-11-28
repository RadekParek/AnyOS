package com.anyos.launcher

import java.util.Locale

/**
 * Static catalogue. Package ids for third-party backends change between
 * releases, so every entry is a plain string that can be corrected without
 * touching any other code.
 */
object Catalog {

    val platforms = listOf(
        Platform(
            id = "ps5",
            name = "PlayStation 5",
            backend = "KytyPS5 Plus",
            repo = "https://github.com/erickmendes22/KytyPS5Plus-Android",
            packageName = "com.kytyps5.plus",
            requirements = "Android 12+, arm64, Vulkan GPU (Adreno/Turnip tested). Your own game files; no keys or firmware included.",
            accent = 0xFF4C8DFF.toInt()
        ),
        Platform(
            id = "ps4",
            name = "PlayStation 4",
            backend = "Bachata S4+",
            repo = "https://github.com/erickmendes22/Bachata-S4-Plus",
            packageName = "com.bachata.s4plus",
            requirements = "Android 10+, arm64, Vulkan. Experimental; install the release APK from the repo and set the package id in Catalog.kt if it differs.",
            accent = 0xFF5B8DEF.toInt()
        ),
        Platform(
            id = "ps3",
            name = "PlayStation 3",
            backend = "No Android core yet",
            repo = "https://github.com/Joshingtonn123/gamehub-lite-Plus",
            packageName = "",
            requirements = "The linked project patches the GameHub app; it is not a PS3 emulator. There is no usable PS3 backend for Android, so games stay listed but cannot start.",
            accent = 0xFF7C8BA1.toInt()
        ),
        Platform(
            id = "xbox",
            name = "Xbox 360",
            backend = "X360 Mobile",
            repo = "https://github.com/Ashnar2602/X360-Mobile---OFFICIAL",
            packageName = "com.x360mobile",
            requirements = "Android 11+, arm64, Vulkan, 8 GB RAM recommended. Distribution repo ships signed APKs only; set the package id in Catalog.kt to match yours.",
            accent = 0xFF3FA34D.toInt()
        ),
        Platform(
            id = "switch",
            name = "Nintendo Switch",
            backend = "Eden SX2A",
            repo = "https://github.com/JaviiDeveloper/eden-nx2-android",
            packageName = "dev.eden.nx2",
            requirements = "Android 11+, arm64, Vulkan. Needs your own prod keys and firmware in the backend's folder. Very experimental.",
            accent = 0xFFE05A5A.toInt()
        ),
        Platform(
            id = "ios",
            name = "iPhone OS",
            backend = "HyperHLE Reborn",
            repo = "https://github.com/KlugKlugTG/HyperHLE-Reborn",
            packageName = "org.hyperhle.reborn",
            requirements = "Runs early iPhone OS apps (.app / .ipa) through high-level emulation. No iOS firmware needed. Set the package id in Catalog.kt to match yours.",
            accent = 0xFFB07CFF.toInt()
        ),
        Platform(
            id = "pc",
            name = "PC",
            backend = "Winlator",
            repo = "https://github.com/brunodev85/winlator",
            packageName = "com.winlator",
            requirements = "Windows games through Wine + Box86/Box64. Snapdragon recommended, 8 GB RAM and Vulkan driver advised.",
            accent = 0xFFF0A63C.toInt()
        )
    )

    fun platform(id: String): Platform = platforms.firstOrNull { it.id == id } ?: platforms[0]

    val store = listOf(
        StoreItem("Forza Horizon", "xbox", "Delisted - check your owned library", "https://www.xbox.com/en-US/search?q=Forza%20Horizon"),
        StoreItem("Forza Horizon 2", "xbox", "Delisted - check your owned library", "https://www.xbox.com/en-US/search?q=Forza%20Horizon%202"),
        StoreItem("Grand Theft Auto VI", "xbox", "Publisher page", "https://www.rockstargames.com/VI"),
        StoreItem("Grand Theft Auto IV", "pc", "Steam", "https://store.steampowered.com/search/?term=Grand%20Theft%20Auto%20IV"),
        StoreItem("Grand Theft Auto V", "pc", "Steam", "https://store.steampowered.com/search/?term=Grand%20Theft%20Auto%20V"),
        StoreItem("The Elder Scrolls V: Skyrim", "pc", "Steam", "https://store.steampowered.com/search/?term=Skyrim"),
        StoreItem("Sekiro: Shadows Die Twice", "pc", "Steam", "https://store.steampowered.com/search/?term=Sekiro"),
        StoreItem("BioShock", "ios", "App Store", "https://apps.apple.com/us/search?term=BioShock"),
        StoreItem("LEGO Ninjago: Shadow of Ronin", "ios", "App Store - delisted", "https://apps.apple.com/us/search?term=Ninjago"),
        StoreItem("Minecraft Pocket Edition 0.8.1", "ios", "Legacy build, no longer sold", "https://apps.apple.com/us/app/minecraft/id479516143"),
        StoreItem("Elden Ring", "ps4", "PlayStation Store", "https://store.playstation.com/en-us/search/Elden%20Ring"),
        StoreItem("Sonic Mania", "ps4", "PlayStation Store", "https://store.playstation.com/en-us/search/Sonic%20Mania"),
        StoreItem("Astro Bot", "ps5", "PlayStation Store", "https://store.playstation.com/en-us/search/Astro%20Bot"),
        StoreItem("Dreaming Sarah", "ps5", "PlayStation Store", "https://store.playstation.com/en-us/search/Dreaming%20Sarah"),
        StoreItem("EA Sports FC 27", "switch", "Nintendo eShop", "https://www.nintendo.com/us/search/?q=EA%20Sports%20FC"),
        StoreItem("Dark Souls Remastered", "switch", "Nintendo eShop", "https://www.nintendo.com/us/search/?q=Dark%20Souls")
    )

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val gb = bytes / 1073741824.0
        return if (gb >= 1.0) String.format(Locale.US, "%.1f GB", gb)
        else String.format(Locale.US, "%.0f MB", bytes / 1048576.0)
    }
}
