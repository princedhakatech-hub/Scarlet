package dev.scarlet.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Low-latency mechanical keyboard click engine powered 100% by Blood's native
 * integer-only DSP (`scarlet_synth_click`)! Zero bundled audio assets.
 *
 * v0.0.31 lag fixes:
 * - Caches `ringerMode` via BroadcastReceiver (0 Binder IPC on keypress!).
 * - Dispatches `soundPool.play()` on single-thread `worker` (drops stale plays if backlog > 2)
 *   so audio mixer contention can NEVER stall the UI touch thread.
 */
class ScarletSoundEngine(private val context: Context) {

    companion object {
        const val SAMPLE_RATE = 22050
        private const val PCM_MAX_BYTES = 4096
        private const val MAX_PLAY_BACKLOG = 2

        const val KEY_NORMAL = 0
        const val KEY_SPACE = 1
        const val KEY_ENTER = 2
        const val KEY_BACKSPACE = 3

        val PRESETS: List<String> = listOf("off", "blood", "mech", "type", "pulse", "soft")

        fun presetId(name: String): Int = when (name.lowercase()) {
            "blood" -> 1
            "mech" -> 2
            "type" -> 3
            "pulse" -> 4
            "soft" -> 5
            else -> 0
        }
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val worker = Executors.newSingleThreadExecutor()
    private val playBacklog = AtomicInteger(0)
    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    @Volatile private var cachedRingerMode: Int =
        runCatching { audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL }
            .getOrDefault(AudioManager.RINGER_MODE_NORMAL)
    @Volatile private var activePreset: String = "off"
    @Volatile private var loadedIds: IntArray = IntArray(4) { 0 }
    @Volatile private var released = false
    private var ringerReceiverRegistered = false

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val mode = intent?.getIntExtra(AudioManager.EXTRA_RINGER_MODE, AudioManager.RINGER_MODE_NORMAL)
                ?: AudioManager.RINGER_MODE_NORMAL
            cachedRingerMode = mode
        }
    }

    init {
        runCatching {
            val filter = IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION)
            context.applicationContext.registerReceiver(ringerReceiver, filter)
            ringerReceiverRegistered = true
        }
    }

    fun setPreset(presetName: String) {
        val clean = if (presetName.lowercase() in PRESETS) presetName.lowercase() else "blood"
        if (clean == activePreset && (clean == "off" || loadedIds.any { it != 0 })) return
        activePreset = clean
        val id = presetId(clean)
        if (id == 0) {
            clearLoaded()
            return
        }
        worker.execute {
            if (released || activePreset != clean) return@execute
            val next = IntArray(4) { 0 }
            val pcmBuf = ByteArray(PCM_MAX_BYTES)
            for (kind in 0..3) {
                val wavFile = File(context.cacheDir, "kb_snd_${clean}_${kind}.wav")
                if (!wavFile.exists() || wavFile.length() <= 44L) {
                    val bytesWritten = ScarletNative.synthClick(id, SAMPLE_RATE, kind, pcmBuf)
                    if (bytesWritten <= 0) continue
                    writeWav(wavFile, pcmBuf, bytesWritten, SAMPLE_RATE)
                }
                if (released || activePreset != clean) return@execute
                runCatching { next[kind] = soundPool.load(wavFile.absolutePath, 1) }
            }
            val old = loadedIds
            loadedIds = next
            for (sid in old) {
                if (sid != 0) runCatching { soundPool.unload(sid) }
            }
        }
    }

    private fun clearLoaded() {
        val old = loadedIds
        loadedIds = IntArray(4) { 0 }
        for (sid in old) {
            if (sid != 0) runCatching { soundPool.unload(sid) }
        }
    }

    fun playKey(keyKind: Int, forcePreview: Boolean = false) {
        if (released || activePreset == "off") return
        if (!forcePreview && cachedRingerMode != AudioManager.RINGER_MODE_NORMAL) return
        val k = keyKind.coerceIn(0, 3)
        val sid = loadedIds[k]
        if (sid == 0) return
        // Non-blocking worker dispatch with stale-play shedding during rapid bursts
        if (playBacklog.incrementAndGet() > MAX_PLAY_BACKLOG) {
            playBacklog.decrementAndGet()
            return
        }
        val vol = if (k == KEY_NORMAL) 0.65f else 0.78f
        runCatching {
            worker.execute {
                try {
                    if (!released && loadedIds[k] == sid) {
                        soundPool.play(sid, vol, vol, 1, 0, 1.0f)
                    }
                } finally {
                    playBacklog.decrementAndGet()
                }
            }
        }.onFailure {
            playBacklog.decrementAndGet()
        }
    }

    fun release() {
        released = true
        if (ringerReceiverRegistered) {
            ringerReceiverRegistered = false
            runCatching { context.applicationContext.unregisterReceiver(ringerReceiver) }
        }
        worker.shutdownNow()
        runCatching { soundPool.release() }
    }

    private fun writeWav(dest: File, pcm: ByteArray, pcmLen: Int, sampleRate: Int) {
        val totalDataLen = pcmLen + 36
        val byteRate = sampleRate * 2 // mono 16-bit
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        writeLe32(header, 4, totalDataLen)
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        writeLe32(header, 16, 16)
        writeLe16(header, 20, 1)
        writeLe16(header, 22, 1)
        writeLe32(header, 24, sampleRate)
        writeLe32(header, 28, byteRate)
        writeLe16(header, 32, 2)
        writeLe16(header, 34, 16)
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        writeLe32(header, 40, pcmLen)

        runCatching {
            FileOutputStream(dest).use { out ->
                out.write(header)
                out.write(pcm, 0, pcmLen)
                out.flush()
            }
        }
    }

    private fun writeLe16(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun writeLe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }
}
