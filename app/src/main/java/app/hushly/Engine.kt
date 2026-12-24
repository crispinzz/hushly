package app.hushly

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import org.vosk.Model
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.roundToInt

data class Keyword(val text: String, val on: Boolean)

/** A phrase that was heard. Kept only in memory and gone in seconds: nothing is saved. */
class Heard(val id: Long, val text: String, val kind: Int) {
    companion object { const val SPEECH = 0; const val CALLED = 1; const val DOUBT = 2 }
}

/** App state and the reaction to a call (lower/pause, then restore). */
@SuppressLint("StaticFieldLeak")
object Engine {
    private const val LEAST_RAM = 2_300_000_000L // phones with 3 GB and up
    private const val SLOW = 1100f               // ms per segment
    private lateinit var ctx: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager
    private val main = Handler(Looper.getMainLooper())
    private var ready = false

    @Volatile var asr: OfflineRecognizer? = null
        private set
    @Volatile var vosk: Model? = null
        private set
    @Volatile var lexicon: Lexicon? = null
        private set
    /** Phone too slow for Whisper to transcribe everything: it only checks Vosk's suspicions. */
    @Volatile var slow = false
        private set
    var loaded by mutableStateOf(false)
        private set
    var modelError by mutableStateOf<String?>(null)
        private set

    /** The microphone is open. */
    var listening by mutableStateOf(false)
    /** Standby: listening starts by itself when music plays. */
    var armed by mutableStateOf(false)
    /** The app is on screen. */
    var visible by mutableStateOf(false)
    /** The user wants standby on; this also survives a phone restart. */
    var auto: Boolean
        get() = prefs.getBoolean("auto", false)
        set(v) { prefs.edit().putBoolean("auto", v).apply() }
    var level by mutableFloatStateOf(0f)
    var calledBy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** The "Around you" screen is open: only then does the app transcribe everything it hears. */
    @Volatile var watching = false
    val heard = androidx.compose.runtime.mutableStateListOf<Heard>()
    var partial by mutableStateOf("")
    private var heardId = 0L

    fun hear(text: String, kind: Int) {
        if (text.isBlank()) return
        main.post {
            heard += Heard(heardId++, text, kind)
            while (heard.size > 8) heard.removeAt(0)
        }
    }

    fun hearPartial(text: String) {
        if (text != partial) main.post { partial = text }
    }

    var words by mutableStateOf(listOf<Keyword>())
        private set
    @Volatile var wordsVersion = 0
        private set
    var duckPercent by mutableIntStateOf(15)
        private set
    var holdSeconds by mutableIntStateOf(10)
        private set
    var pauseMode by mutableStateOf(false)
        private set
    var vibrate by mutableStateOf(true)
        private set
    var relay by mutableStateOf(false)
        private set

    fun init(context: Context) {
        if (ready) return
        ready = true
        ctx = context.applicationContext
        prefs = ctx.getSharedPreferences("fone", Context.MODE_PRIVATE)
        audio = ctx.getSystemService(AudioManager::class.java)
        words = prefs.getString("words", "").orEmpty().lines()
            .filter { it.length > 2 }.map { Keyword(it.substring(2), it[0] == '1') }
        duckPercent = prefs.getInt("duck", 15)
        holdSeconds = prefs.getInt("hold", 10)
        pauseMode = prefs.getBoolean("pause", false)
        vibrate = prefs.getBoolean("vibrate", true)
        relay = prefs.getBoolean("relay", false)
        restoreVolume() // in case the app was killed while the volume was lowered
        // headphones disconnected mid-call: their volume can only be restored when they reconnect
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                main.postDelayed({ if (calledBy == null) restoreVolume() }, 1000)
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                main.postDelayed({ if (calledBy == null) restoreVolume() }, 1000)
            }
        }, main)
        thread(name = "model") { loadModel() }
    }

    private fun loadModel() {
        try {
            // Vosk needs its files on disk; Whisper is read straight from the app
            val dir = File(ctx.filesDir, "model-pt")
            val done = File(ctx.filesDir, "model-pt.ok")
            if (!done.exists()) {
                dir.deleteRecursively()
                fun copy(p: String) {
                    val kids = ctx.assets.list(p).orEmpty()
                    if (kids.isEmpty()) {
                        val out = File(ctx.filesDir, p)
                        out.parentFile?.mkdirs()
                        ctx.assets.open(p).use { a -> out.outputStream().use { a.copyTo(it) } }
                    } else kids.forEach { copy("$p/$it") }
                }
                copy("model-pt")
                done.createNewFile()
            }
            lexicon = Lexicon(ctx.assets).also { Whisper.lexicon = it }
            vosk = Model(dir.path)
        } catch (e: Throwable) {
            android.util.Log.e("Fone", "vosk", e)
        }
        // one engine keeps working if the other fails
        val ram = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        if (ram >= LEAST_RAM || vosk == null) try {
            asr = Whisper.whisper(ctx.assets)
        } catch (e: Throwable) {
            android.util.Log.e("Fone", "whisper", e)
        }
        if (vosk == null && asr == null) modelError = "Could not load the voice models"
        loaded = true
        asr?.let {
            try { Whisper.measure(it) } catch (e: Throwable) { android.util.Log.e("Fone", "whisper", e) }
            updateSpeed()
        }
    }

    /** Picks Whisper's mode from the measured speed; the gap between limits avoids flip-flopping. */
    fun updateSpeed() {
        val saving = ctx.getSystemService(PowerManager::class.java).isPowerSaveMode
        slow = saving || Whisper.cost > if (slow) SLOW * 0.7f else SLOW
    }

    // ---- settings ----
    private fun saveWords(list: List<Keyword>) {
        words = list
        wordsVersion++
        prefs.edit().putString("words", list.joinToString("\n") { (if (it.on) "1|" else "0|") + it.text }).apply()
        // a word was turned on while music is already playing: start listening
        if (armed && !listening && list.any { it.on }) ListenService.arm(ctx)
    }

    /** Saves the word and returns null, or returns why it cannot be used. */
    fun putWord(old: String?, new: String): String? {
        val t = new.lowercase().filter { it.isLetter() || it == ' ' }.trim().replace(Regex(" +"), " ")
        if (t.isEmpty()) return "Type a word"
        if (t.length < 2) return "Use at least 2 letters"
        if (words.any { it.text == t && it.text != old }) return "That word already exists"
        saveWords(if (old == null) words + Keyword(t, true) else words.map { if (it.text == old) it.copy(text = t) else it })
        return null
    }

    fun removeWord(t: String) = saveWords(words.filter { it.text != t })
    fun toggleWord(t: String) = saveWords(words.map { if (it.text == t) it.copy(on = !it.on) else it })

    fun changeDuck(v: Int) {
        duckPercent = v.coerceIn(0, 100)
        prefs.edit().putInt("duck", duckPercent).apply()
    }

    fun changeHold(v: Int) {
        holdSeconds = v.coerceIn(3, 60)
        prefs.edit().putInt("hold", holdSeconds).apply()
    }

    fun togglePause() {
        pauseMode = !pauseMode
        prefs.edit().putBoolean("pause", pauseMode).apply()
        say(if (pauseMode) "Pause the music" else "Lower the music")
    }

    fun toggleVibrate() {
        vibrate = !vibrate
        prefs.edit().putBoolean("vibrate", vibrate).apply()
        say(if (vibrate) "Vibration on" else "Vibration off")
    }

    fun toggleRelay() {
        relay = !relay
        prefs.edit().putBoolean("relay", relay).apply()
        say(if (relay) "Hearing through the phone" else "Only lower the sound")
    }

    private val clearMessage = Runnable { message = null }
    fun say(t: String) {
        main.post {
            message = t
            main.removeCallbacks(clearMessage)
            main.postDelayed(clearMessage, 2200)
        }
    }

    fun headphonesConnected() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_HEARING_AID
    }

    /** Sound is coming out of the phone's speaker, which the microphone would also hear. */
    fun speakerPlaying() = audio.isMusicActive && !headphonesConnected()

    fun volumePercent() = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 /
        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    // ---- call ----
    private var focus: AudioFocusRequest? = null
    private var endAt = 0L
    private var hardEnd = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() >= endAt) release() else main.postDelayed(this, 200)
        }
    }

    fun trigger(word: String) {
        main.post { startCall(word) }
    }

    /** People are still talking: delays the return of the music, up to 2 minutes in total. */
    fun speechHeard() {
        main.post {
            if (calledBy != null) endAt = minOf(SystemClock.elapsedRealtime() + holdSeconds * 1000L, hardEnd)
        }
    }

    private fun startCall(word: String) {
        if (calledBy != null) return
        val now = SystemClock.elapsedRealtime()
        endAt = now + holdSeconds * 1000L
        hardEnd = now + 120_000L
        calledBy = word
        if (pauseMode || (relay && headphonesConnected())) {
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                .setOnAudioFocusChangeListener { }
                .build().also { audio.requestAudioFocus(it) }
        } else {
            val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val low = (cur * duckPercent / 100f).roundToInt()
            val out = output()
            prefs.edit().putInt("savedVol$out", cur).putInt("lowVol$out", low).commit()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, low, 0)
        }
        if (vibrate) ctx.getSystemService(Vibrator::class.java)
            ?.vibrate(
                VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE),
                // as an alarm, it also vibrates in silent mode and with battery saver on
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
            )
        main.removeCallbacks(tick)
        main.post(tick)
    }

    fun release() {
        main.removeCallbacks(tick)
        calledBy = null
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        restoreVolume()
    }

    /** Android keeps one volume per output; so does the app, and it only restores the one in use. */
    private fun output() = if (headphonesConnected()) "Fone" else "Celular"

    private fun restoreVolume() {
        val out = output()
        val saved = prefs.getInt("savedVol$out", -1)
        if (saved < 0) return
        // if the user changed the volume during the call, keep their choice
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == prefs.getInt("lowVol$out", -1))
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0)
        prefs.edit().remove("savedVol$out").remove("lowVol$out").apply()
    }
}
