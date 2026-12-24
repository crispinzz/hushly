package app.hushly

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Depois de reiniciar o celular ou atualizar o app, oferece voltar à prontidão com um toque. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Engine.armed) return // o app foi aberto antes de o evento chegar
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // lê direto, sem Engine.init, que carregaria os modelos de voz
        if (context.getSharedPreferences("fone", Context.MODE_PRIVATE).getBoolean("auto", false)) ListenService.askAfterBoot(context)
    }
}
