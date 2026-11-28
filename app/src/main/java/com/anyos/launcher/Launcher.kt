package com.anyos.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Everything that touches another app lives here: opening a store page,
 * detecting a backend, and handing a game to it.
 */
object Launcher {

    fun isInstalled(context: Context, platform: Platform): Boolean {
        if (platform.packageName.isBlank()) return false
        return context.packageManager.getLaunchIntentForPackage(platform.packageName) != null
    }

    fun openStore(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openApp(context: Context, platform: Platform): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(platform.packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /**
     * Sends the game file straight to the platform backend, so the backend's
     * own library screen is skipped whenever it accepts a view intent.
     * Falls back to the backend's launcher, and then to its releases page.
     */
    fun launchGame(context: Context, game: Game, platform: Platform): Result<Unit> = runCatching {
        val uri = Uri.parse(game.uri)
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION

        val scoped = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "*/*")
            setPackage(platform.packageName)
            addFlags(flags)
        }
        if (scoped.resolveActivity(context.packageManager) != null) {
            context.startActivity(scoped)
            return@runCatching
        }

        val anyHandler = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "*/*")
            addFlags(flags)
        }
        if (anyHandler.resolveActivity(context.packageManager) != null) {
            context.startActivity(anyHandler)
            return@runCatching
        }

        val app = context.packageManager.getLaunchIntentForPackage(platform.packageName)
            ?: throw IllegalStateException("${platform.backend} is not installed")
        app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(app)
    }
}
