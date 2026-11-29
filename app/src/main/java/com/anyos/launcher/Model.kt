package com.anyos.launcher

import org.json.JSONObject

/** A console/OS platform AnyOS manages, paired with its integrated backend core. */
data class Platform(
    val id: String,
    val name: String,
    val shortBadge: String,
    val backend: String,
    val sourceDir: String,
    val repo: String,
    val defaultPackageName: String,
    val alternatePackages: List<String>,
    val bundledAssetPath: String,
    val formatsHint: String,
    val requirements: String,
    val accent: Int,
    val glowColor: Int
)

/** Verified metadata written into assets/backends/manifest.json during build. */
data class BundledCoreInfo(
    val platformId: String,
    val assetPath: String,
    val packageName: String,
    val launchActivity: String,
    val versionCode: Long,
    val versionName: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Every <activity> declared by the bundled backend APK (used to auto-detect
     *  a dedicated emulation/game Activity for cores without a public launch Intent,
     *  e.g. X360 Mobile). */
    val activities: List<String> = emptyList()
) {
    companion object {
        fun fromJson(json: JSONObject) = BundledCoreInfo(
            platformId = json.optString("platformId"),
            assetPath = json.optString("assetPath"),
            packageName = json.optString("packageName"),
            launchActivity = json.optString("launchActivity"),
            versionCode = json.optLong("versionCode", 1L),
            versionName = json.optString("versionName", "1.0"),
            sizeBytes = json.optLong("sizeBytes", 0L),
            sha256 = json.optString("sha256"),
            activities = json.optJSONArray("activities")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            } ?: emptyList()
        )
    }
}

/** One game entry in the user's library, with extracted/custom icon & hero art. */
data class Game(
    val id: String,
    val title: String,
    val platformId: String,
    val uri: String,
    val realPath: String? = null,
    val sizeBytes: Long = 0L,
    val iconUri: String? = null,
    val heroUri: String? = null,
    val titleId: String? = null,
    val localGameId: String? = null,
    val isDirectory: Boolean = false,
    val lastPlayedMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("platformId", platformId)
        put("uri", uri)
        put("realPath", realPath ?: "")
        put("sizeBytes", sizeBytes)
        put("iconUri", iconUri ?: "")
        put("heroUri", heroUri ?: "")
        put("titleId", titleId ?: "")
        put("localGameId", localGameId ?: "")
        put("isDirectory", isDirectory)
        put("lastPlayedMs", lastPlayedMs)
    }

    companion object {
        fun fromJson(json: JSONObject) = Game(
            id = json.optString("id"),
            title = json.optString("title"),
            platformId = json.optString("platformId"),
            uri = json.optString("uri"),
            realPath = json.optString("realPath").takeIf { it.isNotEmpty() },
            sizeBytes = json.optLong("sizeBytes"),
            iconUri = json.optString("iconUri").takeIf { it.isNotEmpty() },
            heroUri = json.optString("heroUri").takeIf { it.isNotEmpty() },
            titleId = json.optString("titleId").takeIf { it.isNotEmpty() },
            localGameId = json.optString("localGameId").takeIf { it.isNotEmpty() },
            isDirectory = json.optBoolean("isDirectory", false),
            lastPlayedMs = json.optLong("lastPlayedMs", 0L)
        )
    }
}

/** Official publisher store page link. */
data class StoreItem(
    val title: String,
    val platformId: String,
    val note: String,
    val url: String
)
