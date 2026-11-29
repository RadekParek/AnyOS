package com.anyos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File

/**
 * Direct-game-boot router for AnyOS's 6 integrated backends.
 * Translates each platform's game entry into the exact Activity / Intent / URI
 * contract expected by its backend so clicking Play skips intermediate pickers.
 */
object Launcher {

    fun isInstalled(context: Context, platform: Platform): Boolean =
        BackendManager.findInstalledPackage(context, platform) != null

    fun openStore(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openBackendSettings(context: Context, platform: Platform): Boolean {
        val pkg = BackendManager.findInstalledPackage(context, platform) ?: return false
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun launchGame(context: Context, game: Game, platform: Platform): Result<Unit> = runCatching {
        val pkg = BackendManager.findInstalledPackage(context, platform)
            ?: throw IllegalStateException("${platform.backend} is not activated yet")

        val realPath = game.realPath?.takeIf { it.isNotBlank() }
        val realFile = realPath?.let { File(it) }
        val rawUri = Uri.parse(game.uri)
        val shareableUri = if (rawUri.scheme == "content") {
            rawUri
        } else if (realFile != null && realFile.isFile) {
            AnyOSFileProvider.uriForFile(context, realFile)
        } else {
            rawUri
        }

        if (shareableUri.scheme == "content") {
            runCatching {
                context.grantUriPermission(
                    pkg,
                    shareableUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        val baseFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION

        val candidates: List<Intent> = when (platform.id) {
            "ios" -> buildIosIntents(pkg, shareableUri, realPath, baseFlags)
            "ps5" -> buildPs5Intents(pkg, shareableUri, realPath, baseFlags)
            "switch" -> buildSwitchIntents(pkg, game, shareableUri, realPath, baseFlags)
            "pc" -> buildPcIntents(pkg, game, shareableUri, realPath, baseFlags)
            "xbox" -> buildGenericViewIntents(context, platform.id, pkg, shareableUri, realPath, baseFlags)
            "ps4" -> buildPs4Intents(context, pkg, shareableUri, realPath, baseFlags)
            else -> buildGenericViewIntents(context, platform.id, pkg, shareableUri, realPath, baseFlags)
        }

        for (candidate in candidates) {
            if (tryStart(context, candidate)) return@runCatching
        }

        // Final fallback: package launch intent with game extras attached
        val fallback = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: throw IllegalStateException("Unable to start ${platform.backend} ($pkg)")
        fallback.addFlags(baseFlags)
        if (shareableUri.scheme == "content") fallback.data = shareableUri
        realPath?.let {
            fallback.putExtra("game_path", it)
            fallback.putExtra("path", it)
        }
        context.startActivity(fallback)
    }

    private fun buildIosIntents(
        pkg: String,
        uri: Uri,
        realPath: String?,
        flags: Int
    ): List<Intent> {
        val direct = Intent("org.hyperhle.reborn.LAUNCH_GAME").apply {
            component = ComponentName(pkg, "org.touchhle.android.MainActivity")
            if (uri.scheme == "content" || uri.scheme == "file") data = uri
            realPath?.let {
                putExtra("org.hyperhle.reborn.extra.GAME_PATH", it)
                putExtra("game_path", it)
            }
            addFlags(flags)
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setPackage(pkg)
            setDataAndType(uri, "*/*")
            realPath?.let {
                putExtra("org.hyperhle.reborn.extra.GAME_PATH", it)
                putExtra("game_path", it)
            }
            addFlags(flags)
        }
        return listOf(direct, view)
    }

    private fun buildPs5Intents(
        pkg: String,
        uri: Uri,
        realPath: String?,
        flags: Int
    ): List<Intent> {
        val direct = Intent("com.kytyps5.plus.LAUNCH_GAME").apply {
            component = ComponentName(pkg, "com.kytyps5.android.MainActivity")
            realPath?.let {
                putExtra("com.kytyps5.android.extra.GAME_PATH", it)
                putExtra("game_path", it)
            }
            data = uri
            addFlags(flags)
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setPackage(pkg)
            setDataAndType(uri, "*/*")
            realPath?.let {
                putExtra("com.kytyps5.android.extra.GAME_PATH", it)
                putExtra("game_path", it)
            }
            addFlags(flags)
        }
        return listOf(direct, view)
    }

    private fun buildSwitchIntents(
        pkg: String,
        game: Game,
        uri: Uri,
        realPath: String?,
        flags: Int
    ): List<Intent> {
        val emuComp = ComponentName(pkg, "org.yuzu.yuzu_emu.activities.EmulationActivity")
        if ((game.isDirectory || (realPath != null && File(realPath).isDirectory)) && realPath != null) {
            val folderIntent = Intent(Intent.ACTION_VIEW).apply {
                component = emuComp
                putExtra("exefs_path", realPath)
                addFlags(flags)
            }
            return listOf(folderIntent)
        }
        val romIntent = Intent(Intent.ACTION_VIEW).apply {
            component = emuComp
            setDataAndType(uri, "application/octet-stream")
            realPath?.let { putExtra("game_path", it) }
            addFlags(flags)
        }
        val pkgScopedView = Intent(Intent.ACTION_VIEW).apply {
            setPackage(pkg)
            setDataAndType(uri, "application/octet-stream")
            addFlags(flags)
        }
        return listOf(romIntent, pkgScopedView)
    }

    private fun buildPcIntents(
        pkg: String,
        game: Game,
        uri: Uri,
        realPath: String?,
        flags: Int
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        val localId = game.localGameId
        if (!localId.isNullOrBlank()) {
            list.add(
                Intent("$pkg.LAUNCH_GAME").apply {
                    component = ComponentName(
                        pkg,
                        "com.xj.landscape.launcher.ui.gamedetail.GameDetailActivity"
                    )
                    putExtra("localGameId", localId)
                    putExtra("id", localId)
                    putExtra("type", "0")
                    realPath?.let { putExtra("game_path", it) }
                    addFlags(flags)
                }
            )
        }
        list.add(
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                setDataAndType(uri, "*/*")
                realPath?.let {
                    putExtra("game_path", it)
                    putExtra("exe_path", it)
                }
                addFlags(flags)
            }
        )
        return list
    }

    private fun buildPs4Intents(
        context: Context,
        pkg: String,
        uri: Uri,
        realPath: String?,
        flags: Int
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        list.add(
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                setDataAndType(uri, "*/*")
                realPath?.let { putExtra("game_path", it) }
                putExtra("pkg_uri", uri.toString())
                addFlags(flags)
            }
        )
        val actName = BackendManager.bundledInfo(context, "ps4")?.launchActivity
            ?.takeIf { it.isNotBlank() }
            ?: "com.bachatas4.android.MainActivity"
        list.add(
            Intent(Intent.ACTION_MAIN).apply {
                component = ComponentName(pkg, actName)
                data = uri
                realPath?.let { putExtra("game_path", it) }
                putExtra("pkg_uri", uri.toString())
                addFlags(flags)
            }
        )
        return list
    }

    private fun buildGenericViewIntents(
        context: Context,
        platformId: String,
        pkg: String,
        uri: Uri,
        realPath: String?,
        flags: Int
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        list.add(
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                setDataAndType(uri, "*/*")
                realPath?.let {
                    putExtra("path", it)
                    putExtra("game_path", it)
                }
                putExtra("uri", uri.toString())
                addFlags(flags)
            }
        )
        val actName = BackendManager.bundledInfo(context, platformId)?.launchActivity
            ?.takeIf { it.isNotBlank() }
        if (actName != null) {
            list.add(
                Intent(Intent.ACTION_VIEW).apply {
                    component = ComponentName(pkg, actName)
                    setDataAndType(uri, "*/*")
                    realPath?.let {
                        putExtra("path", it)
                        putExtra("game_path", it)
                    }
                    putExtra("uri", uri.toString())
                    addFlags(flags)
                }
            )
        }
        return list
    }

    private fun tryStart(context: Context, intent: Intent): Boolean =
        runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
}
