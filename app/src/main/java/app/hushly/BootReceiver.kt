package app.hushly

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After a restart or an app update, offers to go back to standby with one tap. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Engine.armed) return // the app was opened before the event arrived
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // reads directly, without Engine.init, which would load the voice models
        if (context.getSharedPreferences("fone", Context.MODE_PRIVATE).getBoolean("auto", false)) ListenService.askAfterBoot(context)
    }
}
