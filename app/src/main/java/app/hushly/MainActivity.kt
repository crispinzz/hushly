package app.hushly

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted()) ListenService.listenNow(this) else Engine.say("Libere o microfone")
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun granted() = has(Manifest.permission.RECORD_AUDIO)
    private fun canNotify() = Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS)

    override fun onStart() {
        super.onStart()
        Engine.visible = true
        // o Android encerrou o serviço ou o celular reiniciou: volta à prontidão
        if (Engine.auto && !Engine.armed && granted()) ListenService.arm(this)
    }

    override fun onStop() {
        Engine.visible = false
        super.onStop()
    }

    private fun toggle() {
        when {
            Engine.listening -> ListenService.pause(this)
            !Engine.loaded || Engine.modelError != null -> Engine.say(Engine.modelError ?: "Carregando a voz")
            Engine.words.none { it.on } -> Engine.say("Ative uma palavra")
            granted() && canNotify() -> ListenService.listenNow(this)
            else -> ask.launch(
                if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                else arrayOf(Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    private fun off() {
        if (!Engine.armed) return
        ListenService.off(this)
        Engine.say("Desligado")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bar = SystemBarStyle.light(0, 0)
        enableEdgeToEdge(bar, bar)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        Engine.init(this)
        setContent {
            var screen by rememberSaveable { mutableStateOf("load") }
            BackHandler(screen == "words" || screen == "ambient") { screen = "home" }
            Crossfade(screen, animationSpec = tween(350), label = "screen") {
                when (it) {
                    "load" -> LoadingScreen { screen = "home" }
                    "home" -> HomeScreen(onToggle = ::toggle, onOff = ::off, onWords = { screen = "words" }, onAmbient = { screen = "ambient" })
                    "ambient" -> AmbientScreen(onToggle = ::toggle, onOff = ::off) { screen = "home" }
                    else -> WordsScreen { screen = "home" }
                }
            }
        }
    }
}
