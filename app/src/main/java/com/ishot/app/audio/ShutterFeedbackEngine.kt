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
    LEICA_M("旁轴布帘 · M", "清脆镁合金释放 + 紧致布帘阻尼"),
    SLR_NIKON("单反反光板 · FM2", "浑厚有力三段式反光板与金属帘幕"),
    HASSELBLAD_LEAF("中画幅镜间 · 500C", "清亮精密钟表级高频镜间叶片"),
    SILENT("静音", "无声，仅保留线性马达触感")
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

        loadSynthSound(ShutterSoundStyle.LEICA_M, synthesizeLeicaM())
        loadSynthSound(ShutterSoundStyle.SLR_NIKON, synthesizeSlrMirror())
        loadSynthSound(ShutterSoundStyle.HASSELBLAD_LEAF, synthesizeLeafShutter())
        filmWindSoundId = loadRawPcm("film_wind_v4.wav", synthesizeSubtleFilmWind())
    }

    /**
     * Plays the primary mechanical shutter sound at full crisp presence.
     * When [includeFilmWind] is enabled, follows up cleanly after the shutter settles
     * with a subtle, low-volume (~32%) compact mechanical film-wind ratchet.
     */
    fun playShutter(
        style: ShutterSoundStyle,
        hapticsEnabled: Boolean,
        includeFilmWind: Boolean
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
                    ShutterSoundStyle.SLR_NIKON -> 230L
                    ShutterSoundStyle.HASSELBLAD_LEAF -> 175L
                    ShutterSoundStyle.LEICA_M -> 185L
                    ShutterSoundStyle.SILENT -> 0L
                }
                val windTask = Runnable {
                    // Keep film-wind subtly below shutter volume so shutter remains the hero
                    lastWindStreamId = soundPool.play(filmWindSoundId, 0.34f, 0.34f, 1, 0, 1.0f)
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
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 20, 42, 16), intArrayOf(0, 240, 0, 165), -1))
            }
            ShutterSoundStyle.HASSELBLAD_LEAF -> {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 12, 20, 10), intArrayOf(0, 210, 0, 130), -1))
            }
            ShutterSoundStyle.LEICA_M, ShutterSoundStyle.SILENT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                } else {
                    v.vibrate(VibrationEffect.createOneShot(17L, 210))
                }
            }
        }
    }

    fun release() {
        cancelPendingWind()
        soundPool.release()
    }

    private fun loadSynthSound(style: ShutterSoundStyle, pcm: ShortArray) {
        soundIds[style] = loadRawPcm("shutter_v4_${style.name.lowercase()}.wav", pcm)
    }

    private fun loadRawPcm(fileName: String, pcm: ShortArray): Int {
        return runCatching {
            val file = File(context.cacheDir, fileName)
            writeWav(file, pcm, SAMPLE_RATE)
            soundPool.load(file.absolutePath, 1)
        }.getOrDefault(0)
    }

    /**
     * Leica M: retains the beloved tight two-stage cloth focal-plane body from v2,
     * enriched with clean 5.8kHz-8.5kHz metallic brass brightness (without hollowing out mids).
     */
    private fun synthesizeLeicaM(): ShortArray {
        val len = (SAMPLE_RATE * 0.140).toInt()
        val buf = DoubleArray(len)
        val rng = Random(101)
        val bpBright = BiquadBandpass(SAMPLE_RATE.toDouble(), 6400.0, 1.7)
        val bpHigh = BiquadBandpass(SAMPLE_RATE.toDouble(), 3600.0, 2.0)
        val bpCloth = BiquadBandpass(SAMPLE_RATE.toDouble(), 1450.0, 1.5)
        val bpBody = BiquadBandpass(SAMPLE_RATE.toDouble(), 330.0, 1.9)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // Stage 1: Crisp metallic release click (0ms) — full mid-high body + bright sheen
            val env1 = exp(-t * 155.0)
            val envBright1 = exp(-t * 210.0)
            val click1 = bpHigh.process(white) * env1 * 2.6 +
                bpBright.process(white) * envBright1 * 2.4 +
                sin(2 * PI * 2650 * t) * env1 * 0.45 +
                sin(2 * PI * 5400 * t) * envBright1 * 0.30

            // Stage 2: Damped cloth curtain stop (26ms)
            val t2 = t - 0.026
            val cloth = if (t2 >= 0.0) {
                val env2 = exp(-t2 * 95.0)
                bpCloth.process(white) * env2 * 2.0 +
                    bpBright.process(white) * exp(-t2 * 185.0) * 1.6 +
                    bpBody.process(white) * exp(-t2 * 78.0) * 1.9 +
                    sin(2 * PI * 225 * t2) * exp(-t2 * 95.0) * 0.55
            } else 0.0

            // Stage 3: Tiny brass settle (60ms)
            val t3 = t - 0.060
            val settle = if (t3 >= 0.0) {
                (bpBright.process(white) * 0.9 + sin(2 * PI * 1850 * t3) * 0.25) * exp(-t3 * 190.0)
            } else 0.0

            buf[i] = click1 + cloth + settle
        }
        return normalizeAndBoost(buf, drive = 2.5)
    }

    /**
     * Classic mechanical SLR (Nikon FM2): unmistakably bold 3-stage mirror slap + bright titanium snap + return.
     */
    private fun synthesizeSlrMirror(): ShortArray {
        val len = (SAMPLE_RATE * 0.215).toInt()
        val buf = DoubleArray(len)
        val rng = Random(202)
        val bpLow = BiquadBandpass(SAMPLE_RATE.toDouble(), 195.0, 1.5)
        val bpMid = BiquadBandpass(SAMPLE_RATE.toDouble(), 1800.0, 1.8)
        val bpCrisp = BiquadBandpass(SAMPLE_RATE.toDouble(), 4800.0, 1.8)
        val bpAir = BiquadBandpass(SAMPLE_RATE.toDouble(), 7600.0, 1.9)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // 1. Heavy mirror slap up (0ms)
            val s1 = (bpLow.process(white) * 3.1 + sin(2 * PI * 155 * t) * 0.85 + bpMid.process(white) * 1.1) *
                exp(-t * 75.0)

            // 2. Bright titanium shutter blade snap (36ms)
            val t2 = t - 0.036
            val s2 = if (t2 >= 0.0) {
                (bpAir.process(white) * 3.0 + bpCrisp.process(white) * 3.2 + bpMid.process(white) * 2.0 +
                    sin(2 * PI * 3600 * t2) * 0.50) * exp(-t2 * 125.0)
            } else 0.0

            // 3. Solid mirror return clack (102ms)
            val t3 = t - 0.102
            val s3 = if (t3 >= 0.0) {
                (bpLow.process(white) * 2.0 + bpMid.process(white) * 1.6 + bpCrisp.process(white) * 1.5 +
                    sin(2 * PI * 245 * t3) * 0.60) * exp(-t3 * 88.0)
            } else 0.0

            buf[i] = s1 + s2 + s3
        }
        return normalizeAndBoost(buf, drive = 2.8)
    }

    /**
     * Hasselblad 500C/M Leaf Shutter: distinctively high-pitched, taut, watch-like metallic snap.
     */
    private fun synthesizeLeafShutter(): ShortArray {
        val len = (SAMPLE_RATE * 0.130).toInt()
        val buf = DoubleArray(len)
        val rng = Random(303)
        val bpBlade = BiquadBandpass(SAMPLE_RATE.toDouble(), 5600.0, 2.3)
        val bpSpark = BiquadBandpass(SAMPLE_RATE.toDouble(), 8600.0, 2.2)
        val bpBox = BiquadBandpass(SAMPLE_RATE.toDouble(), 620.0, 2.2)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // Primary high-speed leaf close (0ms)
            val p1 = (bpSpark.process(white) * 3.2 + bpBlade.process(white) * 3.4 +
                sin(2 * PI * 4400 * t) * 0.60 + bpBox.process(white) * 1.5) * exp(-t * 155.0)

            // Secondary crisp metallic reopen (24ms)
            val t2 = t - 0.024
            val p2 = if (t2 >= 0.0) {
                (bpSpark.process(white) * 2.6 + bpBlade.process(white) * 2.5 +
                    sin(2 * PI * 3150 * t2) * 0.50 + sin(2 * PI * 480 * t2) * 0.45) * exp(-t2 * 120.0)
            } else 0.0

            buf[i] = p1 + p2
        }
        return normalizeAndBoost(buf, drive = 2.6)
    }

    /**
     * Subtle, compact (~175ms) mechanical film-advance ratchet tail.
     */
    private fun synthesizeSubtleFilmWind(): ShortArray {
        val len = (SAMPLE_RATE * 0.175).toInt()
        val buf = DoubleArray(len)
        val rng = Random(444)
        val bpTooth = BiquadBandpass(SAMPLE_RATE.toDouble(), 4200.0, 2.5)
        val bpGlide = BiquadBandpass(SAMPLE_RATE.toDouble(), 1500.0, 1.6)
        val clickTimes = doubleArrayOf(0.000, 0.030, 0.060, 0.092, 0.126)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0
            var clicks = 0.0
            for (tt in clickTimes) {
                val dt = t - tt
                if (dt >= 0.0 && dt < 0.024) {
                    clicks += (bpTooth.process(white) * 2.2 + sin(2 * PI * 3600 * dt) * 0.25) * exp(-dt * 280.0)
                }
            }
            val bedEnv = if (t < 0.15) sin(PI * (t / 0.15)) else 0.0
            buf[i] = clicks + bpGlide.process(white) * bedEnv * 0.45
        }
        return normalizeAndBoost(buf, drive = 1.6)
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
