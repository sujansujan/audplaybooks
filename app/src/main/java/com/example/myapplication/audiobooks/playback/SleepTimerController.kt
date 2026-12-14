package com.example.myapplication.audiobooks.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.sqrt

/** Counts listening time in the service, pauses at zero, and fades the final ten seconds. */
internal class SleepTimerController(
    private val player: ExoPlayer,
    private val context: Context? = null,
    private val onRemainingChanged: (Long?) -> Unit,
    private val onExpired: () -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private var countdown: ListeningTimeCountdown? = null
    private var lastTickMs = SystemClock.elapsedRealtime()
    private var lastPublishedSecond = Long.MIN_VALUE
    private var shakeEnabled = true
    private var sensorRegistered = false
    private var lastShakeAtMs = 0L

    private val sensorManager: SensorManager? by lazy {
        context?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!shakeEnabled || countdown == null) return
            val x = event.values.getOrNull(0) ?: return
            val y = event.values.getOrNull(1) ?: return
            val z = event.values.getOrNull(2) ?: return
            val gForce = sqrt((x * x + y * y + z * z).toDouble()) / SensorManager.GRAVITY_EARTH
            if (gForce < SHAKE_THRESHOLD_G) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastShakeAtMs < SHAKE_COOLDOWN_MS) return
            lastShakeAtMs = now
            handler.post { extend(SHAKE_EXTEND_MS) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val timer = countdown ?: return
            val playing = player.isPlaying
            val next = timer.advance(now - lastTickMs, playing)
            lastTickMs = now
            if (next == 0L) {
                player.pause()
                onExpired()
                cancel()
                return
            }
            player.volume = timer.volume
            publish()
            if (playing) {
                handler.postDelayed(this, nextTickDelayMs(next))
            }
        }
    }

    private fun nextTickDelayMs(remainingMs: Long): Long =
        if (remainingMs <= FADE_WINDOW_MS) FADE_TICK_MS else NORMAL_TICK_MS

    fun setShakeEnabled(enabled: Boolean) {
        shakeEnabled = enabled
        updateShakeSensor()
    }

    fun start(minutes: Int) {
        require(minutes in 1..240)
        countdown = ListeningTimeCountdown(minutes * 60_000L)
        lastTickMs = SystemClock.elapsedRealtime()
        lastPublishedSecond = Long.MIN_VALUE
        player.volume = 1f
        publish()
        updateShakeSensor()
        handler.removeCallbacks(tick)
        if (player.isPlaying) {
            handler.postDelayed(tick, NORMAL_TICK_MS)
        }
    }

    fun extend(extraMs: Long = SHAKE_EXTEND_MS) {
        val timer = countdown ?: return
        timer.extend(extraMs)
        player.volume = timer.volume
        lastPublishedSecond = Long.MIN_VALUE
        publish()
    }

    fun onPlaybackChanged() {
        lastTickMs = SystemClock.elapsedRealtime()
        updateShakeSensor()
        handler.removeCallbacks(tick)
        val timer = countdown ?: return
        if (!player.isPlaying) {
            player.volume = 1f
        } else {
            handler.postDelayed(tick, nextTickDelayMs(timer.remainingMs))
        }
    }

    fun cancel() {
        handler.removeCallbacks(tick)
        countdown = null
        player.volume = 1f
        updateShakeSensor()
        publish()
    }

    private fun updateShakeSensor() {
        val sm = sensorManager ?: return
        val shouldListen = shakeEnabled && countdown != null && player.isPlaying
        if (shouldListen && !sensorRegistered) {
            val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            sm.registerListener(shakeListener, accel, SensorManager.SENSOR_DELAY_NORMAL, SHAKE_BATCH_LATENCY_US)
            sensorRegistered = true
        } else if (!shouldListen && sensorRegistered) {
            sm.unregisterListener(shakeListener)
            sensorRegistered = false
        }
    }

    private fun publish() {
        val second = countdown?.remainingMs?.div(1000L) ?: -1L
        if (second != lastPublishedSecond) {
            lastPublishedSecond = second
            onRemainingChanged(countdown?.remainingMs)
        }
    }

    private companion object {
        const val NORMAL_TICK_MS = 1_000L
        const val FADE_TICK_MS = 250L
        const val FADE_WINDOW_MS = 12_000L
        const val SHAKE_BATCH_LATENCY_US = 400_000
        const val SHAKE_THRESHOLD_G = 2.3
        const val SHAKE_COOLDOWN_MS = 3_000L
        const val SHAKE_EXTEND_MS = 10 * 60_000L
    }
}

/** Pure countdown rules, shared by service ticks and JVM verification. */
internal class ListeningTimeCountdown(durationMs: Long) {
    var remainingMs = durationMs.coerceAtLeast(0L)
        private set

    fun advance(elapsedMs: Long, playing: Boolean): Long {
        if (playing) remainingMs = (remainingMs - elapsedMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        return remainingMs
    }

    fun extend(extraMs: Long) {
        if (extraMs > 0L) remainingMs += extraMs
    }

    val volume: Float
        get() = if (remainingMs < 10_000L) (remainingMs.toFloat() / 10_000f).let { it * it }
        else 1f
}
