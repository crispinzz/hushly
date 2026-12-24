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
 * Stays on standby and only listens to the microphone while music plays. Audio is never recorded or sent anywhere.
 *
 * On standby the microphone is closed and nothing runs: Android tells us when something starts playing.
 * The service must stay in the foreground, because Android does not allow opening the microphone from scratch
 * while the app is closed.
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
        private const val SILENCE = 15_000L // no music for this long closes the microphone
        private const val MANUAL = 60_000L  // when started by hand, waits this long for music
        private const val NEW_SESSION = 10_000L // gap that separates one song from the "next time"

        private fun intent(c: Context, action: String) = Intent(c, ListenService::class.java).setAction(action)

        /** Standby: listens by itself when music plays. */
        fun arm(c: Context) { c.startForegroundService(intent(c, ARM)) }
        /** Listens now, even without music. */
        fun listenNow(c: Context) { c.startForegroundService(intent(c, NOW)) }
        /** Closes the microphone until the next time music plays. */
        fun pause(c: Context) { c.startService(intent(c, PAUSE)) }
        /** Turns everything off, standby included. */
        fun off(c: Context) { c.startService(intent(c, OFF)) }

        private fun builder(c: Context, loud: Boolean): Notification.Builder {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel("listen") // old channel: the importance of an existing channel cannot change
            nm.createNotificationChannel(
                NotificationChannel("active", "Listening", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null) // shows on screen without interrupting the music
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

        /** After a restart, Android requires a tap from the user to release the microphone. */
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

    /** The microphone should be open. The listening thread ends when this becomes false. */
    @Volatile private var wanted = false
    @Volatile private var manualUntil = 0L
    private var worker: Thread? = null
    private var destroyed = false

    // "Stop" lasts until the music stops and plays again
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
            // waits a little: ignores short sounds and lets playback really start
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
            // Android killed the service and tried to restart it with the app closed: only a tap releases the microphone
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
        // in pause mode, the app itself paused the music and it resumes now
        skip = audio.isMusicActive || Engine.calledBy != null
        quietAt = if (audio.isMusicActive) 0L else SystemClock.elapsedRealtime()
        manualUntil = 0
        wanted = false
        Engine.release()
        show(false)
        Engine.say(if (skip) "Back next time music plays" else "Microphone off")
    }

    /** Updates the app's button and the notification. */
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
        if (worker != null) return // the previous session has not ended yet: it carries on, or restarts in closed()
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
            Log.i("Fone", "microphone closed")
            main.post { closed(idle || failed, failed) }
        }
    }

    private fun closed(ended: Boolean, failed: Boolean) {
        worker = null
        if (destroyed) return
        if (ended) wanted = false
        if (wanted) return open() // turned back on while closing
        show(false)
        if (!failed) startIfPlaying() // music may have resumed while closing
    }

    override fun onDestroy() {
        destroyed = true
        wanted = false
        audio.unregisterAudioPlaybackCallback(playback)
        main.removeCallbacksAndMessages(null)
        worker?.join(200) // just so the microphone closes promptly; the rest ends by itself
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

    /** Some active word does not exist for Vosk. */
    private var unknown = false
    private var doubt: (String, ShortArray) -> Unit = { _, _ -> }

    private fun active() = Engine.words.filter { it.on }.map { it.text }

    /** Second opinion, with Whisper. Also feeds the "Around you" screen; nothing is stored. */
    private fun newWhisper(): Whisper? {
        if (!Engine.loaded) return null
        return Whisper(assets, Engine.asr, ::active, onText = { text, word ->
            // Whisper may finish a phrase after listening was turned off
            if (word != null && wanted) Engine.trigger(word)
            if (Engine.watching) Engine.hear(text, if (word != null) Heard.CALLED else Heard.SPEECH)
        })
    }

    /** Hears from afar, with Vosk. */
    private fun newSpotter(): Spotter? {
        val model = Engine.vosk ?: return null
        val spellings = Engine.lexicon?.spellings(active()) ?: return null
        unknown = spellings.values.any { it.isEmpty() }
        val alias = LinkedHashMap<String, String>()
        for ((w, forms) in spellings) for (f in forms) alias.putIfAbsent(f, w)
        return if (alias.isEmpty()) null else Spotter(model, alias) { word, pcm -> doubt(word, pcm) }
    }

    /**
     * The microphone, already capturing. With [echo], Android subtracts what comes out of the speaker, so that lyrics
     * are not mistaken for someone speaking. Without it the sound is raw, which is better for hearing from afar.
     */
    private inner class Mic(val echo: Boolean) : AutoCloseable {
        @SuppressLint("MissingPermission")
        val rec = AudioRecord(
            if (echo) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE * 2 * 8) // 8 s: on a slow phone, checking a suspicion takes time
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
                    Log.w("Fone", "echo", e)
                    null
                }
                if (echo) {
                    // the system's automatic gain would amplify the music residue
                    if (AutomaticGainControl.isAvailable()) agc = try {
                        AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = false }
                    } catch (e: RuntimeException) {
                        null
                    }
                    gate = EchoGate()
                }
                // the phone's own microphone: using the headset's would ruin music quality
                getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { rec.preferredDevice = it }
                rec.startRecording()
                check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "startRecording" }
                Log.i("Fone", "microphone echo=$echo canceller=${canceler?.enabled}")
            } catch (e: Throwable) {
                close()
                throw e
            }
        }

        /** Removes from [buf] whatever is only music from the speaker. */
        fun clean(buf: ShortArray, n: Int) { gate?.process(buf, n) }

        override fun close() {
            gate?.close()
            agc?.release()
            canceler?.release()
            rec.release()
        }
    }

    /** Listens until someone turns it off (false) or the music ends (true). */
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
                    // during a call the music may have been paused by the app itself
                    if (audio.isMusicActive || Engine.calledBy != null || (Engine.watching && Engine.visible)) neededAt = now
                    if (now - neededAt > SILENCE && now > manualUntil) return true
                    headphones = Engine.headphonesConnected()
                    if (active().isEmpty() && !(Engine.watching && Engine.visible)) return true
                    Engine.updateSpeed()
                    val playing = Engine.speakerPlaying()
                    if (playing) playedAt = now
                    // only returns to raw sound after 5 s without music, to avoid switching between tracks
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
                // during a call it is enough to know whether people are still talking
                val searching = Engine.calledBy == null
                if (searching && !searched) spotter?.reset()
                searched = searching
                if (searching) spotter?.process(buf, n)?.let {
                    Engine.trigger(it)
                    if (watching) Engine.hear(it, Heard.CALLED)
                }
                // Whisper hears everything if the phone can handle it or if Vosk does not know some word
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
