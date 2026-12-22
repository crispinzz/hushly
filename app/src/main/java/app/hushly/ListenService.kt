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
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlin.concurrent.thread
import kotlin.math.sqrt

/** Ouve o microfone do celular em segundo plano. O áudio nunca é gravado nem enviado. */
class ListenService : Service() {
    companion object {
        private const val RATE = Whisper.RATE
        private const val STOP = "stop"
        fun start(c: Context) { c.startForegroundService(Intent(c, ListenService::class.java)) }
        fun stop(c: Context) { c.stopService(Intent(c, ListenService::class.java)) }
    }

    @Volatile private var running = false
    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        Engine.init(this)
        try {
            if (Build.VERSION.SDK_INT >= 30)
                startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(1, notification())
        } catch (e: Exception) {
            Log.e("Fone", "foreground", e)
            Engine.say("Não foi possível ouvir")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fone:listen").also { it.acquire() }
            Engine.listening = true
            worker = thread(name = "listen") {
                try {
                    listen()
                } catch (e: Throwable) {
                    Log.e("Fone", "listen", e)
                    Engine.say("Microfone indisponível")
                }
                if (running) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.join(1500)
        wake?.let { if (it.isHeld) it.release() }
        Engine.listening = false
        Engine.level = 0f
        Engine.hearPartial("")
        Engine.release()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("listen", "Escuta ativa", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ListenService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "listen")
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFFF0441E.toInt())
            .setContentTitle("Ouvindo por você")
            .setContentText("A música abaixa quando alguém te chamar")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Parar", stop).build())
            .build()
    }

    private fun active() = Engine.words.filter { it.on }.map { it.text }

    /** Segunda opinião, com o Whisper. Também alimenta a tela "Ao redor"; nada é guardado. */
    private fun newWhisper(): Whisper? {
        val asr = Engine.asr ?: return null
        return Whisper(assets, asr, ::active, onText = { text, word ->
            // o Whisper pode terminar uma frase depois de a escuta ser desligada
            if (word != null && running) Engine.trigger(word)
            if (Engine.watching) Engine.hear(text, if (word != null) Heard.CALLED else Heard.SPEECH)
        })
    }

    /** Ouve de longe, com o Vosk. */
    private fun newSpotter(): Spotter? {
        val model = Engine.vosk ?: return null
        val words = active()
        return if (words.isEmpty()) null else Spotter(model, words) { word, ok, heard ->
            if (Engine.watching && ok) Engine.hear(word, Heard.CALLED)
        }
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 4)
        )
        var track: AudioTrack? = null
        var spotter: Spotter? = null
        var whisper: Whisper? = null
        var version = Engine.wordsVersion
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord" }
            // microfone do próprio celular: usar o do fone derrubaria a qualidade da música
            getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { rec.preferredDevice = it }
            rec.startRecording()
            val buf = ShortArray(RATE / 25) // 40 ms
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n < 0) error("read $n")
                if (n == 0) continue
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = (sqrt(sum / n) / 3000.0).coerceIn(0.0, 1.0).toFloat()
                Engine.level = Engine.level * 0.7f + rms * 0.3f

                if (Engine.calledBy != null && Engine.relay && Engine.headphonesConnected()) {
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
                }
                val sp = spotter ?: newSpotter().also { spotter = it }
                val wh = whisper ?: newWhisper().also { whisper = it }
                sp?.process(buf, n)?.let { Engine.trigger(it) }
                wh?.process(buf, n)
                val talking = wh?.speech == true || sp?.speech == true
                if (talking && Engine.calledBy != null) Engine.speechHeard()
                Engine.hearPartial(if (Engine.watching && talking) "…" else "")
            }
        } finally {
            track?.release()
            spotter?.close()
            whisper?.close()
            rec.release()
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
