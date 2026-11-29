package com.anyos.launcher

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Manages the 6 emulator backends built into AnyOS's assets/backends/ directory.
 * Streams embedded APKs offline into Android's PackageInstaller and triggers
 * automatic game launch as soon as activation completes.
 */
object BackendManager {

    enum class CoreState {
        ACTIVE,
        UPDATE_READY,
        BUNDLED_READY,
        EXTERNAL_ONLY
    }

    interface InstallListener {
        fun onProgress(platformId: String, percent: Int, statusText: String)
        fun onAwaitingConfirmation(platformId: String)
        fun onFinished(platformId: String, success: Boolean, errorMessage: String?)
    }

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var manifestCache: Map<String, BundledCoreInfo>? = null

    @Volatile
    private var assetListCache: Set<String>? = null

    @Volatile
    var activeListener: InstallListener? = null

    fun bundledInfo(context: Context, platformId: String): BundledCoreInfo? {
        ensureLoaded(context)
        return manifestCache?.get(platformId)
    }

    fun hasBundledApk(context: Context, platform: Platform): Boolean {
        ensureLoaded(context)
        if (manifestCache?.containsKey(platform.id) == true) return true
        val fileName = platform.bundledAssetPath.substringAfterLast('/')
        return assetListCache?.contains(fileName) == true
    }

    fun candidatePackages(context: Context, platform: Platform): List<String> {
        val bundledPkg = bundledInfo(context, platform.id)?.packageName
        return buildList {
            if (!bundledPkg.isNullOrBlank()) add(bundledPkg)
            if (platform.defaultPackageName.isNotBlank()) add(platform.defaultPackageName)
            addAll(platform.alternatePackages)
        }.distinct()
    }

    fun findInstalledPackage(context: Context, platform: Platform): String? {
        val pm = context.packageManager
        for (pkg in candidatePackages(context, platform)) {
            val installed = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.getOrNull()
            if (installed != null) return pkg
        }
        return null
    }

    fun installedVersion(context: Context, platform: Platform): Pair<String, Long>? {
        val pkg = findInstalledPackage(context, platform) ?: return null
        val info: PackageInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    pkg,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
        }.getOrNull() ?: return null
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return Pair(info.versionName ?: "1.0", code)
    }

    fun state(context: Context, platform: Platform): CoreState {
        val installed = installedVersion(context, platform)
        val bundled = bundledInfo(context, platform.id)
        val hasApk = hasBundledApk(context, platform)
        return when {
            installed != null && bundled != null && bundled.versionCode > installed.second ->
                CoreState.UPDATE_READY
            installed != null ->
                CoreState.ACTIVE
            hasApk ->
                CoreState.BUNDLED_READY
            else ->
                CoreState.EXTERNAL_ONLY
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }

    /**
     * Streams the built-in backend APK directly from AnyOS's uncompressed assets
     * into Android's PackageInstaller session with O(1) memory usage.
     */
    fun installBundledCore(context: Context, platform: Platform) {
        val appCtx = context.applicationContext
        val info = bundledInfo(appCtx, platform.id)
        val assetPath = info?.assetPath ?: platform.bundledAssetPath
        val totalBytes = info?.sizeBytes ?: runCatching {
            appCtx.assets.openFd(assetPath).use { it.length }
        }.getOrDefault(-1L)

        ioExecutor.execute {
            var session: PackageInstaller.Session? = null
            try {
                postProgress(platform.id, 2, "Preparing ${platform.backend} core…")
                val installer = appCtx.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (totalBytes > 0L) params.setSize(totalBytes)
                info?.packageName?.takeIf { it.isNotBlank() }?.let { params.setAppPackageName(it) }

                val sessionId = installer.createSession(params)
                val activeSession = installer.openSession(sessionId)
                session = activeSession

                appCtx.assets.open(assetPath).use { input ->
                    activeSession.openWrite("${platform.id}.apk", 0, totalBytes).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var copied = 0L
                        var lastPct = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (totalBytes > 0L) {
                                val pct = ((copied * 94L) / totalBytes).toInt().coerceIn(3, 95)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    postProgress(
                                        platform.id,
                                        pct,
                                        "Staging built-in ${platform.backend} (${Catalog.formatSize(copied)} / ${Catalog.formatSize(totalBytes)})…"
                                    )
                                }
                            }
                        }
                        activeSession.fsync(output)
                    }
                }

                postProgress(platform.id, 98, "Requesting Android confirmation for ${platform.backend}…")
                val callbackIntent = Intent(appCtx, BackendInstallReceiver::class.java).apply {
                    action = BackendInstallReceiver.ACTION_INSTALL_STATUS
                    putExtra(BackendInstallReceiver.EXTRA_PLATFORM_ID, platform.id)
                }
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pending = PendingIntent.getBroadcast(
                    appCtx,
                    platform.id.hashCode() and 0x7FFFFFFF,
                    callbackIntent,
                    flags
                )
                activeSession.commit(pending.intentSender)
                activeSession.close()
                session = null
            } catch (t: Throwable) {
                runCatching { session?.abandon() }
                mainHandler.post {
                    activeListener?.onFinished(
                        platform.id,
                        false,
                        t.message ?: "Failed to stage built-in core"
                    )
                }
            }
        }
    }

    internal fun dispatchReceiverStatus(
        context: Context,
        platformId: String,
        status: Int,
        message: String?,
        confirmIntent: Intent?
    ) {
        mainHandler.post {
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    if (confirmIntent != null) {
                        activeListener?.onAwaitingConfirmation(platformId)
                        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(confirmIntent) }.onFailure { err ->
                            activeListener?.onFinished(platformId, false, err.message)
                        }
                    } else {
                        activeListener?.onFinished(platformId, false, "Missing confirmation intent")
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    activeListener?.onFinished(platformId, true, null)
                }
                PackageInstaller.STATUS_FAILURE_ABORTED -> {
                    activeListener?.onFinished(platformId, false, "Activation cancelled")
                }
                else -> {
                    activeListener?.onFinished(
                        platformId,
                        false,
                        message ?: "Android PackageInstaller error ($status)"
                    )
                }
            }
        }
    }

    private fun postProgress(platformId: String, pct: Int, statusText: String) {
        mainHandler.post {
            activeListener?.onProgress(platformId, pct, statusText)
        }
    }

    private fun ensureLoaded(context: Context) {
        if (manifestCache != null && assetListCache != null) return
        synchronized(this) {
            if (manifestCache == null) {
                manifestCache = runCatching {
                    val raw = context.assets.open("backends/manifest.json")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                    val root = JSONObject(raw)
                    val arr = root.optJSONArray("cores")
                    val map = mutableMapOf<String, BundledCoreInfo>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = BundledCoreInfo.fromJson(arr.getJSONObject(i))
                            if (item.platformId.isNotEmpty()) map[item.platformId] = item
                        }
                    }
                    map.toMap()
                }.getOrDefault(emptyMap())
            }
            if (assetListCache == null) {
                assetListCache = runCatching {
                    context.assets.list("backends")?.toSet() ?: emptySet()
                }.getOrDefault(emptySet())
            }
        }
    }
}
