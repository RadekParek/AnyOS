package com.anyos.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import java.util.UUID

/**
 * The library lives in SharedPreferences as JSON. No database, no account,
 * no network - a scanned folder stays a folder the user picked.
 */
class LibraryStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("anyos", Context.MODE_PRIVATE)
    private val resolver get() = context.contentResolver

    var games: MutableList<Game> = load()
        private set

    fun setupDone(): Boolean = prefs.getBoolean("setupDone", false)

    fun markSetupDone() {
        prefs.edit().putBoolean("setupDone", true).apply()
    }

    fun addFolder(uri: Uri): Int {
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val root = DocumentFile.fromTreeUri(context, uri) ?: return 0
        val found = mutableListOf<Game>()
        walk(root, 0, found)
        val known = games.map { it.uri }.toSet()
        var added = 0
        for (game in found) {
            if (game.uri !in known) {
                games.add(game)
                added++
            }
        }
        persist()
        return added
    }

    fun setPlatform(gameId: String, platformId: String) {
        val index = games.indexOfFirst { it.id == gameId }
        if (index < 0) return
        games[index] = games[index].copy(platformId = platformId)
        persist()
    }

    fun removeGame(gameId: String) {
        games.removeAll { it.id == gameId }
        persist()
    }

    private fun walk(dir: DocumentFile, depth: Int, out: MutableList<Game>) {
        if (depth > 5) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        val icon = iconIn(dir)
        for (child in children) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                if (name.endsWith(".app", ignoreCase = true)) {
                    val title = name.substring(0, name.length - 4)
                    out.add(makeGame(title, "ios", child.uri.toString(), sizeOf(child), iconIn(child)?.toString()))
                } else {
                    walk(child, depth + 1, out)
                }
            } else {
                val ext = name.substringAfterLast('.', "").lowercase()
                val platformId = PLATFORM_BY_EXTENSION[ext] ?: continue
                out.add(
                    makeGame(
                        name.substringBeforeLast('.'),
                        platformId,
                        child.uri.toString(),
                        child.length(),
                        icon?.toString()
                    )
                )
            }
        }
    }

    private fun iconIn(dir: DocumentFile): Uri? {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return null
        for (child in children) {
            if (child.isDirectory) continue
            val name = child.name?.lowercase() ?: continue
            if (name in ICON_NAMES) return child.uri
        }
        return null
    }

    private fun sizeOf(dir: DocumentFile): Long {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return 0L
        return children.sumOf { if (it.isDirectory) sizeOf(it) else it.length() }
    }

    private fun makeGame(title: String, platformId: String, uri: String, size: Long, iconUri: String?): Game {
        val cleaned = title.replace('_', ' ').replace('.', ' ').trim()
            .split(" ")
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word -> word.replaceFirstChar(Char::uppercaseChar) }
        return Game(
            id = UUID.randomUUID().toString(),
            title = cleaned.ifEmpty { "Untitled" },
            platformId = platformId,
            uri = uri,
            sizeBytes = size,
            iconUri = iconUri
        )
    }

    private fun load(): MutableList<Game> {
        val raw = prefs.getString("games", "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            MutableList(array.length()) { Game.fromJson(array.getJSONObject(it)) }
        }.getOrElse { mutableListOf<Game>() }
    }

    private fun persist() {
        val array = JSONArray()
        games.forEach { array.put(it.toJson()) }
        prefs.edit().putString("games", array.toString()).apply()
    }

    companion object {
        private val ICON_NAMES = setOf(
            "icon0.png", "icon.png", "icon.jpg", "cover.png", "cover.jpg", "folder.jpg"
        )

        private val PLATFORM_BY_EXTENSION = mapOf(
            "iso" to "xbox",
            "xiso" to "xbox",
            "xex" to "xbox",
            "zar" to "xbox",
            "nsp" to "switch",
            "xci" to "switch",
            "nca" to "switch",
            "nro" to "switch",
            "ipa" to "ios",
            "app" to "ios",
            "pkg" to "ps5",
            "elf" to "ps5",
            "prx" to "ps4",
            "self" to "ps4",
            "exe" to "pc",
            "msi" to "pc"
        )
    }
}
