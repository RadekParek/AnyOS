package com.anyos.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Explicit BroadcastReceiver for PackageInstaller session status callbacks.
 */
class BackendInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val platformId = intent.getStringExtra(EXTRA_PLATFORM_ID) ?: return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        BackendManager.dispatchReceiverStatus(context, platformId, status, message, confirmIntent)
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.anyos.launcher.ACTION_BACKEND_INSTALL_STATUS"
        const val EXTRA_PLATFORM_ID = "com.anyos.launcher.EXTRA_PLATFORM_ID"
    }
}
