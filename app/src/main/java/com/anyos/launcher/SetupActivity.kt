package com.anyos.launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * First screen of AnyOS.
 *
 * It asks for every permission once (all-files storage, notifications, package
 * installation), then activates the cores that are already embedded in the APK
 * so the user never has to download or sideload an emulator by hand. When that
 * pass is over it hands over to the PS5-style home screen.
 */
class SetupActivity : Activity(), BackendManager.InstallListener {

    private lateinit var store: LibraryStore
    private lateinit var permHost: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView

    private val pending = mutableListOf<Platform>()
    private var installing = false
    private var permStep = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LibraryStore(this)
        BackendManager.activeListener = this
        buildUi()
        if (!store.setupDone()) {
            permHost.post { requestEveryPermission() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshRows()
        when {
            installing -> Unit
            store.setupDone() -> goHome()
            permissionsReady() -> startBuiltInCores()
        }
    }

    // ------------------------------------------------------------- permissions

    private fun hasStorage(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    private fun hasNotifications(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true

    private fun hasInstall(): Boolean = BackendManager.canRequestPackageInstalls(this)

    private fun permissionsReady(): Boolean = hasStorage() && hasNotifications() && hasInstall()

    /** Walks through every permission prompt one at a time. */
    private fun requestEveryPermission() {
        when (permStep) {
            0 -> {
                permStep = 1
                if (!hasNotifications() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_RUNTIME)
                    return
                }
                requestEveryPermission()
            }
            1 -> {
                permStep = 2
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 &&
                    checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_STORAGE)
                    return
                }
                requestEveryPermission()
            }
            2 -> {
                permStep = 3
                if (!hasStorage()) {
                    requestStorageSettings()
                    return
                }
                requestEveryPermission()
            }
            3 -> {
                permStep = 4
                if (!hasInstall()) {
                    BackendManager.openInstallPermissionSettings(this)
                    return
                }
                requestEveryPermission()
            }
            else -> if (permissionsReady()) startBuiltInCores() else refreshRows()
        }
    }

    private fun requestStorageSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        if (runCatching { startActivity(intent) }.isFailure) {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
    }

    // ------------------------------------------------------------- built-in cores

    private fun startBuiltInCores() {
        if (installing) return
        pending.clear()
        Catalog.platforms.forEach { platform ->
            if (BackendManager.hasBundledApk(this, platform) && !Launcher.isInstalled(this, platform)) {
                pending.add(platform)
            }
        }
        if (pending.isEmpty()) {
            goHome()
            return
        }
        installing = true
        progress.visibility = View.VISIBLE
        status.text = "Activating the cores built into AnyOS…"
        installNext()
    }

    private fun installNext() {
        if (pending.isEmpty()) {
            installing = false
            progress.visibility = View.GONE
            status.text = "All built-in cores are ready."
            goHome()
            return
        }
        val next = pending.removeAt(0)
        progress.progress = 0
        status.text = "Installing ${next.backend}…"
        BackendManager.installBundledCore(this, next)
    }

    override fun onProgress(platformId: String, percent: Int, statusText: String) {
        if (!installing) return
        progress.progress = percent.coerceIn(0, 100)
        status.text = statusText
    }

    override fun onAwaitingConfirmation(platformId: String) {
        if (!installing) return
        status.text = "Tap Install on the Android prompt to finish ${Catalog.platform(platformId).backend}…"
    }

    override fun onFinished(platformId: String, success: Boolean, errorMessage: String?) {
        if (!installing) return
        if (!success && !errorMessage.isNullOrBlank()) {
            val label = Catalog.platform(platformId).shortBadge
            Toast.makeText(this, "$label skipped: $errorMessage", Toast.LENGTH_SHORT).show()
        }
        installNext()
    }

    private fun goHome() {
        if (isFinishing) return
        store.markSetupDone()
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    // ------------------------------------------------------------- UI

    private fun buildUi() {
        val frame = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        frame.addView(
            Ps5BackdropView(this),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(20), dpi(30), dpi(20), dpi(30))
        }
        col.addView(text("AnyOS", 34f, Color.WHITE, true, shadow = true))
        col.addView(
            text("One-time setup · everything included, nothing to download", 13f, Palette.SUBTEXT)
                .apply { setPadding(0, dpi(6), 0, dpi(20)) }
        )

        val permCard = glassCard(radiusDp = 22, padDp = 18)
        permCard.addView(text("PERMISSIONS", 10.5f, Palette.PS5_ICE, true))
        permCard.addView(
            text(
                "AnyOS asks for all of them now so game folders, artwork, downloads and cores work later.",
                11.5f,
                Palette.MUTED
            ).apply { setPadding(0, dpi(6), 0, dpi(8)) }
        )
        permHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        permCard.addView(permHost)
        col.addView(permCard)

        val coreCard = glassCard(radiusDp = 22, padDp = 18)
        coreCard.addView(text("BUILT-IN CORES", 10.5f, Palette.PS5_ICE, true))
        status = text("Waiting for permissions…", 12.5f, Palette.SUBTEXT).apply {
            setPadding(0, dpi(6), 0, dpi(10))
        }
        coreCard.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        coreCard.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(6))
        )
        coreCard.addView(
            text(
                "All six emulator cores ship inside this APK. AnyOS activates them itself — nothing to download, no separate install.",
                11f,
                Palette.MUTED
            ).apply { setPadding(0, dpi(10), 0, 0) }
        )
        col.addView(
            coreCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpi(14) }
        )

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpi(22), 0, 0)
        }
        actions.addView(
            ps5PillButton("Continue to AnyOS", primaryWhite = true) {
                if (permissionsReady()) startBuiltInCores() else {
                    permStep = 0
                    requestEveryPermission()
                }
            }
        )
        actions.addView(
            ps5PillButton("Skip for now", primaryWhite = false) { goHome() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dpi(10) }
        )
        col.addView(actions)

        frame.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(col)
            },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(frame)
    }

    private fun refreshRows() {
        if (!this::permHost.isInitialized) return
        permHost.removeAllViews()
        addPermRow(
            "All-files access",
            "Lets AnyOS and every core read your game folders and extract their artwork.",
            hasStorage(),
            if (hasStorage()) null else "Grant"
        ) { requestStorageSettings() }
        addPermRow(
            "Notifications",
            "Used for download and core-install progress.",
            hasNotifications(),
            if (hasNotifications()) null else "Allow"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_RUNTIME)
            }
        }
        addPermRow(
            "Install built-in cores",
            "One-time permission so AnyOS can activate the cores it already carries.",
            hasInstall(),
            if (hasInstall()) null else "Allow"
        ) { BackendManager.openInstallPermissionSettings(this) }
    }

    private fun addPermRow(
        title: String,
        detail: String,
        ok: Boolean,
        actionLabel: String?,
        action: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpi(8), 0, dpi(8))
        }
        row.addView(
            text(if (ok) "●" else "○", 14f, if (ok) Palette.GOOD else Palette.WARN, true),
            LinearLayout.LayoutParams(dpi(20), ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text(title, 13.5f, Color.WHITE, true))
        info.addView(text(detail, 10.5f, Palette.MUTED))
        row.addView(
            info,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (actionLabel != null) {
            row.addView(ps5PillButton(actionLabel, primaryWhite = true) { action() })
        }
        permHost.addView(row)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshRows()
        if (permissionsReady()) startBuiltInCores() else requestEveryPermission()
    }

    private companion object {
        const val REQ_RUNTIME = 9101
        const val REQ_STORAGE = 9102
    }
}
