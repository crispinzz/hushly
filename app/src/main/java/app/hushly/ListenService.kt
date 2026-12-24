package app.hushly

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Fica de prontidão e só ouve o microfone enquanto toca música. O áudio nunca é gravado nem enviado.
 *
 * De prontidão, o microfone fica fechado e nada roda: o Android avisa quando algo começa a tocar.
 * O serviço precisa continuar em primeiro plano, porque o Android não deixa abrir o microfone a partir do zero
 * com o app fechado.
 */
class ListenService : Service() {
    companion object {
        private const val RATE = Whisper.RATE
        private const val ARM = "arm"
        private const val NOW = "now"
        private const val PAUSE = "pause"
        private const val OFF = "off"
        private const val ID = 1
        private const val ID_BOOT = 2
        private const val SILENCE = 15_000L // sem música por este tempo, fecha o microfone
        private const val MANUAL = 60_000L  // ligado à mão, espera a música por este tempo
        private const val NEW_SESSION = 10_000L // pausa que separa uma música da "próxima vez"

        private fun intent(c: Context, action: String) = Intent(c, ListenService::class.java).setAction(action)

        /** De prontidão: ouve sozinho quando tocar música. */
        fun arm(c: Context) { c.startForegroundService(intent(c, ARM)) }
        /** Ouve já, mesmo sem música. */
        fun listenNow(c: Context) { c.startForegroundService(intent(c, NOW)) }
        /** Fecha o microfone até a próxima vez que tocar música. */
        fun pause(c: Context) { c.startService(intent(c, PAUSE)) }
        /** Desliga tudo, inclusive a prontidão. */
        fun off(c: Context) { c.startService(intent(c, OFF)) }

        private fun builder(c: Context, loud: Boolean): Notification.Builder {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel("listen") // canal antigo: a importância de um canal criado não muda
            nm.createNotificationChannel(
                NotificationChannel("active", "Listening", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null) // aparece na tela sem interromper a música
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
            nm.createNotificationChannel(NotificationChannel("ready", "Waiting for music", NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(c, if (loud) "active" else "ready")
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(0xFFF0441E.toInt())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
        }

        /** Depois de reiniciar o celular o Android exige um toque da pessoa para liberar o microfone. */
        fun askAfterBoot(c: Context) {
            val go = PendingIntent.getForegroundService(c, 5, intent(c, ARM), PendingIntent.FLAG_IMMUTABLE)
            c.getSystemService(NotificationManager::class.java).notify(
                ID_BOOT, builder(c, true).setContentTitle("Tap to turn Hushly back on")
                    .setContentText("After that it starts by itself when music plays")
                    .setContentIntent(go).setAutoCancel(true).build()
            )
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var audio: AudioManager

    /** O microfone deve estar aberto. A thread de escuta termina quando isto fica falso. */
    @Volatile private var wanted = false
    @Volatile private var manualUntil = 0L
    private var worker: Thread? = null
    private var destroyed = false

    // "Stop" vale até a música parar e voltar a tocar
    private var skip = false
    private var quietAt = 0L

    private val review = Runnable { startIfPlaying() }
    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            val now = SystemClock.elapsedRealtime()
            val media = configs.any {
                it.audioAttributes.usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)
            }
            if (!media) {
                if (quietAt == 0L) quietAt = now
                return
            }
            if (quietAt != 0L && now - quietAt >= NEW_SESSION) skip = false
            quietAt = 0L
            // espera um pouco: ignora sons curtos e dá tempo de o som começar de fato
            main.removeCallbacks(review)
            main.postDelayed(review, 700)
            main.postDelayed(review, 3000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Engine.init(this)
        audio = getSystemService(AudioManager::class.java)
        audio.registerAudioPlaybackCallback(playback, main)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            OFF -> {
                Engine.auto = false
                stopSelf()
                return START_NOT_STICKY
            }
            PAUSE -> {
                if (Engine.armed) {
                    pauseListening()
                    return START_STICKY
                }
                stopSelf()
                return START_NOT_STICKY
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 30)
                startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(ID, notification())
        } catch (e: Exception) {
            Log.e("Fone", "foreground", e)
            // o Android matou o serviço e tentou religar com o app fechado: só um toque da pessoa libera o microfone
            if (intent == null) askAfterBoot(this) else Engine.say("Could not start listening")
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).cancel(ID_BOOT)
        Engine.armed = true
        Engine.auto = true
        if (intent?.action == NOW) {
            skip = false
            manualUntil = SystemClock.elapsedRealtime() + MANUAL
            open()
        } else startIfPlaying()
        return START_STICKY
    }

    private fun startIfPlaying() {
        if (!destroyed && Engine.armed && !wanted && !skip && audio.isMusicActive && Engine.words.any { it.on }) open()
    }

    private fun pauseListening() {
        // no modo pausar, a música está parada pelo próprio app e volta agora
        skip = audio.isMusicActive || Engine.calledBy != null
        quietAt = if (audio.isMusicActive) 0L else SystemClock.elapsedRealtime()
        manualUntil = 0
        wanted = false
        Engine.release()
        show(false)
        Engine.say(if (skip) "Back next time music plays" else "Microphone off")
    }

    /** Atualiza o botão do app e a notificação. */
    private fun show(on: Boolean) {
        if (destroyed || Engine.listening == on) return
        Engine.listening = on
        if (!on) {
            Engine.level = 0f
            Engine.hearPartial("")
        }
        getSystemService(NotificationManager::class.java).notify(ID, notification())
    }

    @SuppressLint("WakelockTimeout")
    private fun open() {
        wanted = true
        show(true)
        if (worker != null) return // a escuta anterior ainda não terminou: ela segue, ou recomeça em closed()
        worker = thread(name = "listen") {
            val wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fone:listen").also { it.acquire() }
            var idle = false
            var failed = false
            try {
                idle = listen()
            } catch (e: Throwable) {
                Log.e("Fone", "listen", e)
                Engine.say("Microphone unavailable")
                failed = true
            } finally {
                wake.release()
            }
            Log.i("Fone", "microfone fechado")
            main.post { closed(idle || failed, failed) }
        }
    }

    private fun closed(ended: Boolean, failed: Boolean) {
        worker = null
        if (destroyed) return
        if (ended) wanted = false
        if (wanted) return open() // religado enquanto fechava
        show(false)
        if (!failed) startIfPlaying() // a música pode ter voltado enquanto fechava
    }

    override fun onDestroy() {
        destroyed = true
        wanted = false
        audio.unregisterAudioPlaybackCallback(playback)
        main.removeCallbacksAndMessages(null)
        worker?.join(200) // só para o microfone fechar logo; o resto termina sozinho
        Engine.armed = false
        Engine.listening = false
        Engine.level = 0f
        Engine.hearPartial("")
        Engine.release()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val on = Engine.listening
        fun action(code: Int, label: String, name: String) = Notification.Action.Builder(
            null, label, PendingIntent.getService(this, code, intent(this, name), PendingIntent.FLAG_IMMUTABLE)
        ).build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = builder(this, on)
            .setContentTitle(if (on) "Listening for you" else "Waiting for music")
            .setContentText(if (on) "The music drops when someone calls you" else "Microphone off. It turns on by itself when music plays")
            .setContentIntent(open)
            .setOngoing(true)
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (on) b.addAction(action(1, "Stop", PAUSE))
        else b.addAction(action(2, "Listen now", NOW))
        return b.addAction(action(3, "Turn off", OFF)).build()
    }

    /** Alguma palavra ligada não existe para o Vosk. */
    private var unknown = false
    private var doubt: (String, ShortArray) -> Unit = { _, _ -> }

    private fun active() = Engine.words.filter { it.on }.map { it.text }

    /** Segunda opinião, com o Whisper. Também alimenta a tela "Ao redor"; nada é guardado. */
    private fun newWhisper(): Whisper? {
        if (!Engine.loaded) return null
        return Whisper(assets, Engine.asr, ::active, onText = { text, word ->
            // o Whisper pode terminar uma frase depois de a escuta ser desligada
            if (word != null && wanted) Engine.trigger(word)
            if (Engine.watching) Engine.hear(text, if (word != null) Heard.CALLED else Heard.SPEECH)
        })
    }

    /** Ouve de longe, com o Vosk. */
    private fun newSpotter(): Spotter? {
        val model = Engine.vosk ?: return null
        val spellings = Engine.lexicon?.spellings(active()) ?: return null
        unknown = spellings.values.any { it.isEmpty() }
        val alias = LinkedHashMap<String, String>()
        for ((w, forms) in spellings) for (f in forms) alias.putIfAbsent(f, w)
        return if (alias.isEmpty()) null else Spotter(model, alias) { word, pcm -> doubt(word, pcm) }
    }

    /**
     * O microfone, já gravando. Com [echo], o Android subtrai o que sai do alto-falante, para a letra da
     * música não passar por alguém falando. Sem ele o som vem cru, que é melhor para ouvir de longe.
     */
    private inner class Mic(val echo: Boolean) : AutoCloseable {
        @SuppressLint("MissingPermission")
        val rec = AudioRecord(
            if (echo) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE * 2 * 8) // 8 s: em celular lento, conferir uma suspeita demora
        )
        private var canceler: AcousticEchoCanceler? = null
        private var agc: AutomaticGainControl? = null
        private var gate: EchoGate? = null

        init {
            try {
                check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord" }
                if (echo && AcousticEchoCanceler.isAvailable()) canceler = try {
                    AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true }
                } catch (e: RuntimeException) {
                    Log.w("Fone", "eco", e)
                    null
                }
                if (echo) {
                    // o ganho automático do sistema aumentaria a sobra da música
                    if (AutomaticGainControl.isAvailable()) agc = try {
                        AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = false }
                    } catch (e: RuntimeException) {
                        null
                    }
                    gate = EchoGate()
                }
                // microfone do próprio celular: usar o do fone derrubaria a qualidade da música
                getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { rec.preferredDevice = it }
                rec.startRecording()
                check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "startRecording" }
                Log.i("Fone", "microfone eco=$echo cancelador=${canceler?.enabled}")
            } catch (e: Throwable) {
                close()
                throw e
            }
        }

        /** Tira de [buf] o que for só música do alto-falante. */
        fun clean(buf: ShortArray, n: Int) { gate?.process(buf, n) }

        override fun close() {
            gate?.close()
            agc?.release()
            canceler?.release()
            rec.release()
        }
    }

    /** Ouve até alguém desligar (falso) ou a música acabar (verdadeiro). */
    private fun listen(): Boolean {
        var headphones = Engine.headphonesConnected()
        var spokeAt = 0L
        var searched = true
        var mic = Mic(Engine.speakerPlaying())
        var checkAt = 0L
        var playedAt = 0L
        var neededAt = SystemClock.elapsedRealtime()
        var track: AudioTrack? = null
        var spotter: Spotter? = null
        var whisper: Whisper? = null
        var tried = false
        doubt = { word, pcm -> whisper?.check(word, pcm) }
        var version = Engine.wordsVersion
        try {
            val buf = ShortArray(RATE / 25) // 40 ms
            while (wanted) {
                val now = SystemClock.elapsedRealtime()
                if (now >= checkAt) {
                    checkAt = now + 500
                    // durante um chamado a música pode estar pausada pelo próprio app
                    if (audio.isMusicActive || Engine.calledBy != null || (Engine.watching && Engine.visible)) neededAt = now
                    if (now - neededAt > SILENCE && now > manualUntil) return true
                    headphones = Engine.headphonesConnected()
                    if (active().isEmpty() && !(Engine.watching && Engine.visible)) return true
                    Engine.updateSpeed()
                    val playing = Engine.speakerPlaying()
                    if (playing) playedAt = now
                    // só volta ao som cru após 5 s sem música, para não ficar alternando entre faixas
                    if (playing != mic.echo && (playing || now - playedAt > 5000)) {
                        mic.close()
                        mic = Mic(playing)
                    }
                }
                val n = mic.rec.read(buf, 0, buf.size)
                if (n < 0) error("read $n")
                if (n == 0) continue
                mic.clean(buf, n)
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = (sqrt(sum / n) / 3000.0).coerceIn(0.0, 1.0).toFloat()
                Engine.level = Engine.level * 0.7f + rms * 0.3f

                if (Engine.calledBy != null && Engine.relay && headphones) {
                    val t = track ?: newTrack().also { track = it; it.play() }
                    t.write(buf, 0, n, AudioTrack.WRITE_NON_BLOCKING)
                } else {
                    track?.release()
                    track = null
                }

                if (version != Engine.wordsVersion) {
                    version = Engine.wordsVersion
                    spotter?.close()
                    spotter = null
                    tried = false
                }
                if (!tried && Engine.loaded) {
                    tried = true
                    spotter = newSpotter()
                }
                val wh = whisper ?: newWhisper().also { whisper = it }
                val watching = Engine.watching && Engine.visible
                // durante um chamado basta saber se ainda há conversa
                val searching = Engine.calledBy == null
                if (searching && !searched) spotter?.reset()
                searched = searching
                if (searching) spotter?.process(buf, n)?.let {
                    Engine.trigger(it)
                    if (watching) Engine.hear(it, Heard.CALLED)
                }
                // o Whisper ouve tudo se o celular aguentar ou se o Vosk não conhecer alguma palavra
                wh?.onDemand = Engine.slow && !watching && !unknown && spotter != null
                wh?.process(buf, n, searching || watching)
                val talking = wh?.speech == true
                if (talking && !searching && now - spokeAt > 300) {
                    spokeAt = now
                    Engine.speechHeard()
                }
                Engine.hearPartial(if (Engine.watching && talking) "…" else "")
            }
            return false
        } finally {
            track?.release()
            spotter?.close()
            whisper?.close()
            mic.close()
        }
    }

    private fun newTrack() = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        .setAudioFormat(
            AudioFormat.Builder().setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        )
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .build()
}
