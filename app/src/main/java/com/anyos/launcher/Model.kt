package com.anyos.launcher

import org.json.JSONObject

/** A platform AnyOS can hold games for, and the backend that plays them. */
data class Platform(
    val id: String,
    val name: String,
    val backend: String,
    val repo: String,
    val packageName: String,
    val requirements: String,
    val accent: Int
)

/** One game entry, always pointing at a file or folder the user already owns. */
data class Game(
    val id: String,
    val title: String,
    val platformId: String,
    val uri: String,
    val sizeBytes: Long,
    val iconUri: String?
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
        json.put("id", id)
        json.put("title", title)
        json.put("platformId", platformId)
        json.put("uri", uri)
        json.put("sizeBytes", sizeBytes)
        json.put("iconUri", iconUri ?: "")
        return json
    }

    companion object {
        fun fromJson(json: JSONObject) = Game(
            id = json.optString("id"),
            title = json.optString("title"),
            platformId = json.optString("platformId"),
            uri = json.optString("uri"),
            sizeBytes = json.optLong("sizeBytes"),
            iconUri = json.optString("iconUri").takeIf { it.isNotEmpty() }
        )
    }
}

/** A store row: only ever a link to the publisher's own page. */
data class StoreItem(
    val title: String,
    val platformId: String,
    val note: String,
    val url: String
)
