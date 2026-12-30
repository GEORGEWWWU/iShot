package com.ishot.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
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
    LEICA_M("旁轴布帘 · M", "干脆克制的镁合金轻扣与布帘阻尼"),
    SLR_NIKON("单反反光板 · FM2", "浑厚有力三段式反光板与金属帘幕"),
    HASSELBLAD_LEAF("中画幅镜间 · 500C", "精密钟表级高频镜间叶片瞬态"),
    FILM_WIND("机械快门 + 过片", "经典咔嚓声与细腻棘轮卷片声"),
    SILENT("静音", "无声，仅保留线性马达触感")
}

class ShutterFeedbackEngine(private val context: Context) {

    private val soundPool: SoundPool
    private val soundIds = HashMap<ShutterSoundStyle, Int>()
    private val vibrator: Vibrator?

    init {
        // Use USAGE_MEDIA so ColorOS does not attenuate shutter volume on quiet notification channels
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
        loadSynthSound(ShutterSoundStyle.FILM_WIND, synthesizeShutterWithFilmWind())
    }

    fun playShutter(style: ShutterSoundStyle, hapticsEnabled: Boolean) {
        if (style != ShutterSoundStyle.SILENT) {
            val id = soundIds[style]
            if (id != null && id > 0) {
                soundPool.play(id, 1.0f, 1.0f, 1, 0, 1.0f)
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
            v.vibrate(VibrationEffect.createOneShot(10L, 80))
        }
    }

    private fun triggerShutterHaptic(style: ShutterSoundStyle) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        when (style) {
            ShutterSoundStyle.SLR_NIKON -> {
                val timings = longArrayOf(0, 20, 44, 16)
                val amps = intArrayOf(0, 240, 0, 165)
                v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            }
            ShutterSoundStyle.FILM_WIND -> {
                val timings = longArrayOf(0, 18, 45, 14, 40, 10, 22, 10, 22, 10)
                val amps = intArrayOf(0, 230, 0, 150, 0, 90, 0, 95, 0, 85)
                v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            }
            ShutterSoundStyle.HASSELBLAD_LEAF -> {
                val timings = longArrayOf(0, 12, 20, 10)
                val amps = intArrayOf(0, 210, 0, 130)
                v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            }
            ShutterSoundStyle.LEICA_M, ShutterSoundStyle.SILENT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                } else {
                    v.vibrate(VibrationEffect.createOneShot(18L, 210))
                }
            }
        }
    }

    fun release() {
        soundPool.release()
    }

    private fun loadSynthSound(style: ShutterSoundStyle, pcm: ShortArray) {
        runCatching {
            val file = File(context.cacheDir, "shutter_v2_${style.name.lowercase()}.wav")
            writeWav(file, pcm, SAMPLE_RATE)
            val id = soundPool.load(file.absolutePath, 1)
            soundIds[style] = id
        }
    }

    /**
     * Leica M: crisp brass release click + damped cloth focal-plane travel + magnesium body resonance.
     */
    private fun synthesizeLeicaM(): ShortArray {
        val len = (SAMPLE_RATE * 0.135).toInt()
        val buf = DoubleArray(len)
        val rng = Random(101)
        val bpHigh = BiquadBandpass(SAMPLE_RATE.toDouble(), 3400.0, 2.2)
        val bpBody = BiquadBandpass(SAMPLE_RATE.toDouble(), 320.0, 1.8)
        val bpCloth = BiquadBandpass(SAMPLE_RATE.toDouble(), 1350.0, 1.4)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // Stage 1: Crisp metallic release click (0ms)
            val env1 = exp(-t * 175.0)
            val metal1 = bpHigh.process(white) * env1 * 2.6 +
                sin(2 * PI * 2450 * t) * exp(-t * 240.0) * 0.45

            // Stage 2: Damped cloth curtain slide & stop (24ms)
            val t2 = t - 0.024
            val cloth = if (t2 >= 0.0) {
                val env2 = exp(-t2 * 95.0)
                bpCloth.process(white) * env2 * 1.9 +
                    bpBody.process(white) * exp(-t2 * 70.0) * 2.4 +
                    sin(2 * PI * 210 * t2) * exp(-t2 * 90.0) * 0.65
            } else 0.0

            // Stage 3: Tiny mechanical settle (58ms)
            val t3 = t - 0.058
            val settle = if (t3 >= 0.0) {
                sin(2 * PI * 1480 * t3) * exp(-t3 * 220.0) * 0.25
            } else 0.0

            buf[i] = metal1 + cloth + settle
        }
        return normalizeAndBoost(buf, drive = 2.4)
    }

    /**
     * Classic mechanical SLR (Nikon FM2 / Pentax K1000): bold mirror thump + crisp titanium curtain + mirror return.
     */
    private fun synthesizeSlrMirror(): ShortArray {
        val len = (SAMPLE_RATE * 0.210).toInt()
        val buf = DoubleArray(len)
        val rng = Random(202)
        val bpLow = BiquadBandpass(SAMPLE_RATE.toDouble(), 195.0, 1.5)
        val bpMid = BiquadBandpass(SAMPLE_RATE.toDouble(), 1650.0, 1.9)
        val bpCrisp = BiquadBandpass(SAMPLE_RATE.toDouble(), 4200.0, 2.0)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // 1. Mirror slap up (0ms): punchy low-mid body resonance + foam hit
            val s1 = (bpLow.process(white) * 3.2 + sin(2 * PI * 155 * t) * 0.9 + sin(2 * PI * 480 * t) * 0.45) *
                exp(-t * 78.0)

            // 2. Titanium shutter blade snap (34ms): bright crisp transient
            val t2 = t - 0.034
            val s2 = if (t2 >= 0.0) {
                (bpCrisp.process(white) * 3.0 + bpMid.process(white) * 2.0 + sin(2 * PI * 3100 * t2) * 0.5) *
                    exp(-t2 * 135.0)
            } else 0.0

            // 3. Mirror return clack (96ms): satisfying solid mechanical close
            val t3 = t - 0.096
            val s3 = if (t3 >= 0.0) {
                (bpLow.process(white) * 2.1 + bpMid.process(white) * 1.4 + sin(2 * PI * 240 * t3) * 0.65) *
                    exp(-t3 * 88.0)
            } else 0.0

            buf[i] = s1 + s2 + s3
        }
        return normalizeAndBoost(buf, drive = 2.8)
    }

    /**
     * Hasselblad 500C/M medium-format leaf shutter: tight metallic watchwork snap + hollow box resonance.
     */
    private fun synthesizeLeafShutter(): ShortArray {
        val len = (SAMPLE_RATE * 0.145).toInt()
        val buf = DoubleArray(len)
        val rng = Random(303)
        val bpBlade = BiquadBandpass(SAMPLE_RATE.toDouble(), 4800.0, 2.8)
        val bpBox = BiquadBandpass(SAMPLE_RATE.toDouble(), 420.0, 2.1)

        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0

            // Primary leaf closure (0ms)
            val p1 = (bpBlade.process(white) * 3.2 + sin(2 * PI * 3900 * t) * 0.55 + bpBox.process(white) * 1.8) *
                exp(-t * 160.0)

            // Secondary leaf reopen & auxiliary barn-door (22ms)
            val t2 = t - 0.022
            val p2 = if (t2 >= 0.0) {
                (bpBlade.process(white) * 2.4 + sin(2 * PI * 2750 * t2) * 0.45 + sin(2 * PI * 340 * t2) * 0.55) *
                    exp(-t2 * 115.0)
            } else 0.0

            buf[i] = p1 + p2
        }
        return normalizeAndBoost(buf, drive = 2.5)
    }

    /**
     * Mechanical shutter followed by crisp 35mm film advance ratchet ticks.
     */
    private fun synthesizeShutterWithFilmWind(): ShortArray {
        val shutterPart = synthesizeSlrMirror()
        val windStartSample = (SAMPLE_RATE * 0.19).toInt()
        val totalLen = (SAMPLE_RATE * 0.46).toInt()
        val buf = DoubleArray(totalLen)

        // Copy shutter normalized back to -1..1
        for (i in shutterPart.indices) {
            if (i < totalLen) buf[i] = shutterPart[i].toDouble() / Short.MAX_VALUE * 0.95
        }

        // Add crisp mechanical film-advance ratchet clicks (7 micro-gear teeth over ~210ms)
        val rng = Random(404)
        val bpGear = BiquadBandpass(SAMPLE_RATE.toDouble(), 2850.0, 2.6)
        val bpRoll = BiquadBandpass(SAMPLE_RATE.toDouble(), 780.0, 1.5)
        val tickTimes = doubleArrayOf(0.0, 0.032, 0.062, 0.091, 0.122, 0.154, 0.188, 0.222)

        for (i in windStartSample until totalLen) {
            val wt = (i - windStartSample).toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0
            var gear = 0.0
            for (tt in tickTimes) {
                val dt = wt - tt
                if (dt >= 0.0 && dt < 0.028) {
                    val env = exp(-dt * 230.0)
                    gear += (bpGear.process(white) * 1.4 + sin(2 * PI * 2200 * dt) * 0.35) * env
                }
            }
            // Subtle film sprockets glide bed
            val bedEnv = if (wt < 0.23) sin(PI * (wt / 0.23)) else 0.0
            val bed = bpRoll.process(white) * bedEnv * 0.42
            buf[i] += (gear * 0.62 + bed)
        }
        return normalizeAndBoost(buf, drive = 1.9)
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
            // Soft saturation brings up perceived loudness substantially without harsh digital clipping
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
