package com.jaivu.ads.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Après un redémarrage ou une mise à jour d'ADS, relance le processus shell sans intervention. */
class ShellBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                ShellAutostart.ensure(context, "broadcast")
        }
    }
}
