package dev.scarlet.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives Android PackageInstaller session results (`ACTION_INSTALL_STATUS`)
 * and automatic post-update `ACTION_MY_PACKAGE_REPLACED` broadcasts so Scarlet
 * can update smoothly in-app and relaunch cleanly after self-update.
 */
class ScarletInstallReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INSTALL_STATUS = "dev.scarlet.shell.ACTION_INSTALL_STATUS"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_INSTALL_STATUS -> handleInstallStatus(context, intent)
            Intent.ACTION_MY_PACKAGE_REPLACED -> handlePackageReplaced(context)
        }
    }

    private fun handleInstallStatus(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }
                        .onFailure { t -> ScarletUpdater.notifyInstallStatus("[err] confirm prompt failed: ${t.message}") }
                } else {
                    ScarletUpdater.notifyInstallStatus("[err] missing installer confirmation intent")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                ScarletUpdater.notifyInstallStatus("[ok] update installed — relaunching...")
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    ?.takeIf { it.isNotBlank() } ?: "status $status"
                runCatching { ScarletPrefs(context).lastAttemptedUpdateCode = 0L }
                ScarletUpdater.notifyInstallStatus("[err] install aborted ($msg)")
            }
        }
    }

    private fun handlePackageReplaced(context: Context) {
        runCatching {
            val prefs = ScarletPrefs(context)
            ScarletUpdater.cleanupUpdateCache(context, prefs)
            // Attempt automatic relaunch into Scarlet (safely caught on Android 12+ if not default HOME)
            val relaunch = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(relaunch)
        }
    }
}
