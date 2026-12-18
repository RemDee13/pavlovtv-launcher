package io.github.remdee13.pavlovtv.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import io.github.remdee13.pavlovtv.graph

/** Hears back from Android's package installer about an update PavlovTV handed over. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = context.graph.updates
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's own "Install this update?" screen.
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                val shown = confirm != null && runCatching {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (!shown) {
                    // Nothing can confirm it now: free the staged APK instead of leaving it to time out.
                    val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                    if (id >= 0) runCatching { context.packageManager.packageInstaller.abandonSession(id) }
                    updates.onInstallResult(success = false)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> updates.onInstallResult(success = true)
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.onInstallResult(success = false, aborted = true)
            else -> updates.onInstallResult(success = false)
        }
    }
}
