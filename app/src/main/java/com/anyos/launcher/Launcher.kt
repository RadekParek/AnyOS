package com.anyos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.io.File

/**
 * Direct-game-boot router for AnyOS's integrated backends.
 * Translates each platform's game entry into the exact Activity / Intent / URI
 * contract expected by its backend so clicking Play skips intermediate pickers.
 */
object Launcher {

    private val APK_EXTS = setOf("apk", "xapk", "apks")

    fun isInstalled(context: Context, platform: Platform): Boolean =
        BackendManager.findInstalledPackage(context, platform) != null

    /** Opens a store page inside AnyOS. Never hands the user off to a browser. */
    fun openStore(context: Context, url: String) {
        val inApp = Intent(context, StoreActivity::class.java)
            .putExtra(StoreActivity.EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(inApp) }.isSuccess) return
        val external = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(external) }
    }

    fun openBackendSettings(context: Context, platform: Platform): Boolean {
        val pkg = BackendManager.findInstalledPackage(context, platform) ?: return false
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun isApkGame(game: Game): Boolean {
        val name = game.realPath ?: Uri.parse(game.uri).lastPathSegment ?: return false
        return name.substringAfterLast('.', "").lowercase() in APK_EXTS
    }

    fun launchGame(
        context: Context,
        game: Game,
        platform: Platform,
        settings: SettingsStore? = null
    ): Result<Unit> {
        if (isApkGame(game)) return launchApk(context, game)

        return runCatching {
            val pkg = BackendManager.findInstalledPackage(context, platform)
                ?: throw IllegalStateException("${platform.backend} is not activated yet")
            settings?.bindGame(game.id, platform.id)
            val tuned = settings?.let { tunedExtras(it, game, platform) } ?: Bundle()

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

            val baseFlags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_GRANT_READ_URI_PERMISSION

            val candidates: List<Intent> = when (platform.id) {
                "ios" -> buildIosIntents(pkg, shareableUri, realPath, baseFlags, tuned)
                "ps5" -> buildPs5Intents(pkg, shareableUri, realPath, baseFlags, tuned)
                "switch" -> buildSwitchIntents(pkg, game, shareableUri, realPath, baseFlags, tuned)
                "pc" -> buildPcIntents(pkg, game, shareableUri, realPath, baseFlags, tuned)
                "xbox" -> buildGenericViewIntents(context, platform.id, pkg, shareableUri, realPath, baseFlags, tuned)
                "ps4" -> buildPs4Intents(context, pkg, shareableUri, realPath, baseFlags, tuned)
                else -> buildGenericViewIntents(context, platform.id, pkg, shareableUri, realPath, baseFlags, tuned)
            }

            for (candidate in candidates) {
                if (tryStart(context, candidate)) return@runCatching
            }

            val fallback = context.packageManager.getLaunchIntentForPackage(pkg)
                ?: throw IllegalStateException("Unable to start ${platform.backend} ($pkg)")
            fallback.addFlags(baseFlags)
            fallback.putExtras(tuned)
            if (shareableUri.scheme == "content") fallback.data = shareableUri
            realPath?.let {
                fallback.putExtra("game_path", it)
                fallback.putExtra("path", it)
            }
            context.startActivity(fallback)
        }
    }

    /**
     * Android packages (including 32-bit builds) are installed through the system
     * package installer straight from AnyOS's library, then opened.
     */
    private fun launchApk(context: Context, game: Game): Result<Unit> = runCatching {
        val file = game.realPath?.let { File(it) }?.takeIf { it.isFile }
        val uri = file?.let { AnyOSFileProvider.uriForFile(context, it) } ?: Uri.parse(game.uri)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    private fun buildIosIntents(
        pkg: String,
        uri: Uri,
        realPath: String?,
        flags: Int,
        tuned: Bundle
    ): List<Intent> {
        val direct = Intent("org.hyperhle.reborn.LAUNCH_GAME").apply {
            component = ComponentName(pkg, "org.touchhle.android.MainActivity")
            if (uri.scheme == "content" || uri.scheme == "file") data = uri
            putExtras(tuned)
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
        flags: Int,
        tuned: Bundle
    ): List<Intent> {
        val direct = Intent("com.kytyps5.plus.LAUNCH_GAME").apply {
            component = ComponentName(pkg, "com.kytyps5.android.MainActivity")
            putExtras(tuned)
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
        flags: Int,
        tuned: Bundle
    ): List<Intent> {
        val emuComp = ComponentName(pkg, "org.yuzu.yuzu_emu.activities.EmulationActivity")
        if ((game.isDirectory || (realPath != null && File(realPath).isDirectory)) && realPath != null) {
            val folderIntent = Intent(Intent.ACTION_VIEW).apply {
                component = emuComp
                putExtras(tuned)
                putExtra("exefs_path", realPath)
                addFlags(flags)
            }
            return listOf(folderIntent)
        }
        val romIntent = Intent(Intent.ACTION_VIEW).apply {
            component = emuComp
            putExtras(tuned)
            setDataAndType(uri, "application/octet-stream")
            realPath?.let { putExtra("game_path", it) }
            addFlags(flags)
        }
        val pkgScopedView = Intent(Intent.ACTION_VIEW).apply {
            setPackage(pkg)
            putExtras(tuned)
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
        flags: Int,
        tuned: Bundle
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
                    putExtras(tuned)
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
                putExtras(tuned)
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
        flags: Int,
        tuned: Bundle
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        list.add(
            Intent("com.anyos.bridge.PS4_DIRECT_BOOT").apply {
                component = ComponentName(pkg, "com.anyos.bridge.Ps4DirectBootActivity")
                putExtras(tuned)
                data = uri
                realPath?.let {
                    putExtra("game_path", it)
                    putExtra("game_id", it)
                }
                putExtra("pkg_uri", uri.toString())
                addFlags(flags)
            }
        )
        list.add(
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                putExtras(tuned)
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
                putExtras(tuned)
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
        flags: Int,
        tuned: Bundle
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        val info = BackendManager.bundledInfo(context, platformId)

        info?.activities.orEmpty()
            .filter { act ->
                act.contains("emulat", ignoreCase = true) ||
                    act.contains("game", ignoreCase = true) ||
                    act.contains("play", ignoreCase = true)
            }
            .filter { act -> !act.endsWith("MainActivity") }
            .take(3)
            .forEach { act ->
                list.add(
                    Intent(Intent.ACTION_VIEW).apply {
                        component = ComponentName(pkg, act)
                        putExtras(tuned)
                        setDataAndType(uri, "*/*")
                        realPath?.let {
                            putExtra("path", it)
                            putExtra("game_path", it)
                            putExtra("game_uri", it)
                        }
                        putExtra("uri", uri.toString())
                        addFlags(flags)
                    }
                )
            }

        list.add(
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                putExtras(tuned)
                setDataAndType(uri, "*/*")
                realPath?.let {
                    putExtra("path", it)
                    putExtra("game_path", it)
                }
                putExtra("uri", uri.toString())
                addFlags(flags)
            }
        )
        val actName = info?.launchActivity?.takeIf { it.isNotBlank() }
        if (actName != null) {
            list.add(
                Intent(Intent.ACTION_VIEW).apply {
                    component = ComponentName(pkg, actName)
                    putExtras(tuned)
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

    /** Resolves the effective per-game -> per-platform configuration for a backend. */
    private fun tunedExtras(settings: SettingsStore, game: Game, platform: Platform): Bundle =
        Bundle().apply {
            PlatformSettings.specs(platform.id).forEach { spec ->
                val effective = settings.effectiveWire(game.id, platform.id, spec.key)
                putString(spec.key, effective)
                if (settings.hasOverride(game.id, spec.key)) {
                    putString("game_" + spec.key, effective)
                }
            }
            if (platform.id == "ps5") {
                putString("hud_mode", settings.effectiveWire(game.id, "ps5", "hud"))
            }
            if (platform.id == "ios") {
                putString("anyos_flags", settings.iosCliFlags(game).joinToString("\n"))
                putString("launch_flags", settings.iosCliFlags(game).joinToString(" "))
            }
            if (platform.id == "pc") {
                putString("bh_frame_gen", settings.effectiveWire(game.id, "pc", "frame_gen"))
                putString("bh_vulkan_driver", settings.effectiveWire(game.id, "pc", "vulkan_driver"))
                putString("bh_dxvk", settings.effectiveWire(game.id, "pc", "dxvk_version"))
            }
            putBoolean("anyos_direct_boot", true)
        }

    private fun tryStart(context: Context, intent: Intent): Boolean =
        runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
}
