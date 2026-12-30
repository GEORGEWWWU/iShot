package com.ishot.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

enum class ShutterSoundStyle(val displayName: String, val subtitle: String) {
    LEICA_M("旁轴布帘 · M", "清脆金属释放 + 干脆布帘阻尼（标配拉卷声）"),
    SLR_NIKON("单反反光板 · FM2", "扎实反光板 + 锋利钛合金帘幕（标配拉卷声）"),
    HASSELBLAD_LEAF("中画幅镜间 · 500C", "高频钟表级镜间叶片脆响（标配拉卷声）"),
    SILENT("静音", "无快门声与拉卷声，仅保留线性马达触感")
}

class ShutterFeedbackEngine(private val context: Context) {

    private val soundPool: SoundPool
    private val soundIds = HashMap<ShutterSoundStyle, Int>()
    private var filmWindSoundId: Int = 0
    private var lastShutterStreamId: Int = 0
    private var lastWindStreamId: Int = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingWindRunnable: Runnable? = null
    private val vibrator: Vibrator?

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attrs)
            .build()

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        loadSynthSound(ShutterSoundStyle.LEICA_M, synthesizeCrispLeicaM())
        loadSynthSound(ShutterSoundStyle.SLR_NIKON, synthesizeCrispSlrMirror())
        loadSynthSound(ShutterSoundStyle.HASSELBLAD_LEAF, synthesizeCrispLeafShutter())
        filmWindSoundId = loadRawPcm("film_wind_v3.wav", synthesizeCompactFilmWind())
    }

    /**
     * Plays crisp mechanical shutter sound and automatically follows up with the standard
     * compact (~200ms) mechanical film-advance wind sound so it finishes cleanly alongside developing.
     * Cancels any previous wind stream immediately so rapid shots never overlap.
     */
    fun playShutter(
        style: ShutterSoundStyle,
        hapticsEnabled: Boolean,
        includeFilmWind: Boolean = true
    ) {
        cancelPendingWind()

        if (style != ShutterSoundStyle.SILENT) {
            if (lastShutterStreamId != 0) {
                soundPool.stop(lastShutterStreamId)
            }
            val id = soundIds[style]
            if (id != null && id > 0) {
                lastShutterStreamId = soundPool.play(id, 1.0f, 1.0f, 2, 0, 1.0f)
            }

            if (includeFilmWind && filmWindSoundId > 0) {
                val delayMs = when (style) {
                    ShutterSoundStyle.SLR_NIKON -> 150L
                    ShutterSoundStyle.HASSELBLAD_LEAF -> 115L
                    ShutterSoundStyle.LEICA_M -> 120L
                    ShutterSoundStyle.SILENT -> 0L
                }
                val windTask = Runnable {
                    lastWindStreamId = soundPool.play(filmWindSoundId, 0.78f, 0.78f, 1, 0, 1.0f)
                    if (hapticsEnabled) {
                        triggerWindTickHaptic()
                    }
                }
                pendingWindRunnable = windTask
                mainHandler.postDelayed(windTask, delayMs)
            }
        }

        if (hapticsEnabled) {
            triggerShutterHaptic(style)
        }
    }

    fun triggerTickHaptic(hapticsEnabled: Boolean) {
        if (!hapticsEnabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } else {
            v.vibrate(VibrationEffect.createOneShot(9L, 75))
        }
    }

    private fun cancelPendingWind() {
        pendingWindRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingWindRunnable = null
        if (lastWindStreamId != 0) {
            soundPool.stop(lastWindStreamId)
            lastWindStreamId = 0
        }
    }

    private fun triggerShutterHaptic(style: ShutterSoundStyle) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        when (style) {
            ShutterSoundStyle.SLR_NIKON -> {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 18, 38, 14), intArrayOf(0, 240, 0, 165), -1))
            }
            ShutterSoundStyle.HASSELBLAD_LEAF -> {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 11, 18, 9), intArrayOf(0, 210, 0, 130), -1))
            }
            ShutterSoundStyle.LEICA_M, ShutterSoundStyle.SILENT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                } else {
                    v.vibrate(VibrationEffect.createOneShot(16L, 210))
                }
            }
        }
    }

    private fun triggerWindTickHaptic() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        v.vibrate(
            VibrationEffect.createWaveform(
                longArrayOf(0, 8, 28, 8, 28, 8),
                intArrayOf(0, 65, 0, 75, 0, 60),
                -1
            )
        )
    }

    fun release() {
        cancelPendingWind()
        soundPool.release()
    }

    private fun loadSynthSound(style: ShutterSoundStyle, pcm: ShortArray) {
        soundIds[style] = loadRawPcm("shutter_v3_${style.name.lowercase()}.wav", pcm)
    }

    private fun loadRawPcm(fileName: String, pcm: ShortArray): Int {
        return runCatching {
            val file = File(context.cacheDir, fileName)
            writeWav(file, pcm, SAMPLE_RATE)
            soundPool.load(file.absolutePath, 1)
        }.getOrDefault(0)
    }

    /**
     * Crisp Leica M: keeps the beloved tight two-stage timing, removes muddiness,
     * and injects razor-sharp 6.5kHz-10.5kHz brass/spring transients for true crispness.
     */
    private fun synthesizeCrispLeicaM(): ShortArray {
        val len = (SAMPLE_RATE * 0.115).toInt()
        val buf = DoubleArray(len)
        val rng = Random(311)
        val hpAir = BiquadHighpass(SAMPLE_RATE.toDouble(), 5800.0, 0.9)
        val bpSnap = BiquadBandpass(SAMPLE_RATE.toDouble(), 7400.0, 2.0)
        val bpMid = BiquadBandpass(SAMPLE_RATE.toDouble(), 2650.0, 1.8)
        val bpBody = BiquadBandpass(SAMPLE_RATE.toDouble(), 380.0, 2.2)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // Stage 1: Razor-sharp metallic release click (0ms)
            val envSharp1 = exp(-t * 340.0)
            val envMid1 = exp(-t * 175.0)
            val s1 = hpAir.process(white) * envSharp1 * 3.8 +
                bpSnap.process(white) * envSharp1 * 3.4 +
                bpMid.process(white) * envMid1 * 1.9 +
                (sin(2 * PI * 6800 * t) * 0.45 + sin(2 * PI * 3200 * t) * 0.35) * envSharp1

            // Stage 2: Damped cloth curtain stop with crisp brass catch (23ms)
            val t2 = t - 0.023
            val s2 = if (t2 >= 0.0) {
                val envSharp2 = exp(-t2 * 260.0)
                val envBody2 = exp(-t2 * 115.0)
                bpSnap.process(white) * envSharp2 * 2.8 +
                    bpMid.process(white) * exp(-t2 * 150.0) * 1.7 +
                    bpBody.process(white) * envBody2 * 1.35 +
                    sin(2 * PI * 4900 * t2) * envSharp2 * 0.35
            } else 0.0

            // Stage 3: Tiny metallic spring settle (54ms)
            val t3 = t - 0.054
            val s3 = if (t3 >= 0.0) {
                (bpSnap.process(white) * 1.2 + sin(2 * PI * 7600 * t3) * 0.25) * exp(-t3 * 360.0)
            } else 0.0

            buf[i] = s1 + s2 + s3
        }
        return normalizeAndBoost(buf, drive = 2.5)
    }

    /**
     * Crisp SLR Mirror (Nikon FM2): punchy mechanical mirror slap + brilliant high-frequency titanium curtain snap.
     */
    private fun synthesizeCrispSlrMirror(): ShortArray {
        val len = (SAMPLE_RATE * 0.165).toInt()
        val buf = DoubleArray(len)
        val rng = Random(322)
        val hpCrisp = BiquadHighpass(SAMPLE_RATE.toDouble(), 5200.0, 0.85)
        val bpBlade = BiquadBandpass(SAMPLE_RATE.toDouble(), 6400.0, 1.9)
        val bpMid = BiquadBandpass(SAMPLE_RATE.toDouble(), 2300.0, 1.7)
        val bpPunch = BiquadBandpass(SAMPLE_RATE.toDouble(), 240.0, 1.7)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // 1. Mirror slap up with crisp initial latch (0ms)
            val s1 = bpPunch.process(white) * exp(-t * 95.0) * 2.2 +
                hpCrisp.process(white) * exp(-t * 280.0) * 2.5 +
                sin(2 * PI * 185 * t) * exp(-t * 100.0) * 0.55

            // 2. Titanium blade crisp snap (30ms)
            val t2 = t - 0.030
            val s2 = if (t2 >= 0.0) {
                hpCrisp.process(white) * exp(-t2 * 240.0) * 4.2 +
                    bpBlade.process(white) * exp(-t2 * 210.0) * 3.6 +
                    bpMid.process(white) * exp(-t2 * 165.0) * 2.0 +
                    sin(2 * PI * 7200 * t2) * exp(-t2 * 300.0) * 0.50
            } else 0.0

            // 3. Mirror return clack (82ms)
            val t3 = t - 0.082
            val s3 = if (t3 >= 0.0) {
                bpPunch.process(white) * exp(-t3 * 110.0) * 1.4 +
                    hpCrisp.process(white) * exp(-t3 * 240.0) * 2.2 +
                    bpMid.process(white) * exp(-t3 * 160.0) * 1.4
            } else 0.0

            buf[i] = s1 + s2 + s3
        }
        return normalizeAndBoost(buf, drive = 2.7)
    }

    /**
     * Crisp Hasselblad Leaf Shutter: surgical high-frequency metallic watchwork double-click.
     */
    private fun synthesizeCrispLeafShutter(): ShortArray {
        val len = (SAMPLE_RATE * 0.110).toInt()
        val buf = DoubleArray(len)
        val rng = Random(333)
        val hpMetal = BiquadHighpass(SAMPLE_RATE.toDouble(), 6200.0, 1.0)
        val bpPing = BiquadBandpass(SAMPLE_RATE.toDouble(), 8800.0, 2.5)
        val bpBox = BiquadBandpass(SAMPLE_RATE.toDouble(), 1100.0, 2.0)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            val p1 = (hpMetal.process(white) * 4.0 + bpPing.process(white) * 3.5 + sin(2 * PI * 8200 * t) * 0.55) *
                exp(-t * 320.0) + bpBox.process(white) * exp(-t * 160.0) * 1.2

            val t2 = t - 0.020
            val p2 = if (t2 >= 0.0) {
                (hpMetal.process(white) * 3.2 + bpPing.process(white) * 2.8 + sin(2 * PI * 6400 * t2) * 0.45) *
                    exp(-t2 * 260.0) + bpBox.process(white) * exp(-t2 * 140.0) * 0.9
            } else 0.0

            buf[i] = p1 + p2
        }
        return normalizeAndBoost(buf, drive = 2.5)
    }

    /**
     * Standard compact (~205ms) mechanical 35mm film-advance ratchet pull.
     * Crisp high-frequency micro-gear clicks + light film glide, short enough to never overlap.
     */
    private fun synthesizeCompactFilmWind(): ShortArray {
        val len = (SAMPLE_RATE * 0.205).toInt()
        val buf = DoubleArray(len)
        val rng = Random(344)
        val hpRatchet = BiquadHighpass(SAMPLE_RATE.toDouble(), 4600.0, 1.0)
        val bpTooth = BiquadBandpass(SAMPLE_RATE.toDouble(), 6200.0, 2.8)
        val bpGlide = BiquadBandpass(SAMPLE_RATE.toDouble(), 1800.0, 1.6)

        // 6 tight mechanical ratchet clicks with realistic acceleration/stop
        val clickTimes = doubleArrayOf(0.000, 0.028, 0.056, 0.086, 0.118, 0.154)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            var clicks = 0.0
            for (idx in clickTimes.indices) {
                val dt = t - clickTimes[idx]
                if (dt >= 0.0 && dt < 0.025) {
                    // Final stop click is slightly firmer
                    val weight = if (idx == clickTimes.lastIndex) 1.35 else 1.0
                    val env = exp(-dt * 340.0)
                    clicks += (hpRatchet.process(white) * 2.4 + bpTooth.process(white) * 2.8 +
                        sin(2 * PI * (5600 + idx * 140) * dt) * 0.35) * env * weight
                }
            }

            // Delicate film-strip transport whisper
            val bedEnv = if (t < 0.17) sin(PI * (t / 0.17)) else 0.0
            val bed = bpGlide.process(white) * bedEnv * 0.55

            buf[i] = clicks + bed
        }
        return normalizeAndBoost(buf, drive = 2.1)
    }

    private fun normalizeAndBoost(samples: DoubleArray, drive: Double): ShortArray {
        var maxAbs = 0.0001
        for (s in samples) {
            val a = abs(s)
            if (a > maxAbs) maxAbs = a
        }
        val out = ShortArray(samples.size)
        val normFactor = drive / maxAbs
        val tanhMax = tanh(drive)
        for (i in samples.indices) {
            val shaped = tanh(samples[i] * normFactor) / tanhMax
            out[i] = (shaped.coerceIn(-0.99, 0.99) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private class BiquadBandpass(sampleRate: Double, freq: Double, q: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w0 = 2.0 * PI * freq / sampleRate
            val alpha = sin(w0) / (2.0 * q)
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = alpha / a0
            b1 = 0.0
            b2 = -alpha / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }
    }

    private class BiquadHighpass(sampleRate: Double, freq: Double, q: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w0 = 2.0 * PI * freq / sampleRate
            val alpha = sin(w0) / (2.0 * q)
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) / 2.0) / a0
            b1 = (-(1.0 + cosW0)) / a0
            b2 = ((1.0 + cosW0) / 2.0) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }
    }

    private fun writeWav(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataSize)
        }
        val body = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) body.putShort(s)
        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(body.array())
        }
    }

    companion object {
        private const val SAMPLE_RATE = 44100
    }
}
