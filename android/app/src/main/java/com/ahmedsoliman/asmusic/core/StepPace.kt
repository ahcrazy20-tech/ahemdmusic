package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The song walks with you: the motion sensor hears the steps ([StepBeat]) and the player's speed
 * follows them, without changing how the singer sounds. Off after every start of the app, and
 * the sensor only runs while music plays.
 */
object StepPace : SensorEventListener {
    private lateinit var app: AsMusicApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("steps"))
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    private val _steps = MutableStateFlow(0)
    /** Steps a minute, 0 = standing. */
    val steps: StateFlow<Int> = _steps
    private val _fits = MutableStateFlow(true)
    /** False when the song that plays can't be brought to these steps. */
    val fits: StateFlow<Boolean> = _fits
    private var ear = StepBeat()
    private var job: Job? = null
    private var before = 1f
    private var listening = false
    private val sensors by lazy { app.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    private val sensor by lazy { sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }

    fun init(app: AsMusicApp) { this.app = app }
    fun possible() = sensor != null

    /** Main thread. False when this phone has no motion sensor. */
    fun set(want: Boolean): Boolean {
        if (want == _on.value) return true
        if (want && !possible()) return false
        _on.value = want
        job?.cancel()
        if (!want) { listen(false); _steps.value = 0; app.player.setSpeed(before); return true }
        before = app.player.speed.value.takeIf { it in 0.8f..1.25f } ?: 1f
        job = scope.launch {
            launch { app.player.isPlaying.collect { listen(it) } }
            while (true) {
                delay(1000)
                val s = app.player.current.value ?: continue
                if (!listening || app.player.casting) continue
                val bpm = if (s.id.startsWith("stream:")) 0 else SongSense.of(s.id)?.bpm ?: 0
                val walked = _steps.value.toFloat()
                val to = StepBeat.speed(walked, bpm.toFloat())
                _fits.value = walked <= 0f || to != null
                val now = app.player.speed.value; val next = StepBeat.ease(now, to ?: 1f)
                if (next != now) app.player.setSpeed(next)
            }
        }
        return true
    }

    private fun listen(want: Boolean) {
        if (want == listening) return
        listening = want
        if (want) { ear = StepBeat(); sensors.registerListener(this, sensor, 20_000) } else { sensors.unregisterListener(this); _steps.value = 0 }
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (ear.push(e.values[0], e.values[1], e.values[2], e.timestamp)) _steps.value = Math.round(ear.steps)
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Songs of the library that fit these steps, the closest first, no singer twice in a row. */
    fun songs(steps: Int): List<Song> {
        val known = SongSense.all()
        val l = app.library.songs.value.mapNotNull { s ->
            val k = known[s.id] ?: return@mapNotNull null
            StepBeat.speed(steps.toFloat(), k.bpm.toFloat())?.let { s to kotlin.math.abs(it - 1f) + (0.6f - k.energy).coerceAtLeast(0f) * 0.1f }
        }.sortedBy { it.second }.take(40).map { it.first }.toMutableList()
        val out = ArrayList<Song>()
        while (l.isNotEmpty()) { val i = l.indexOfFirst { it.artist != out.lastOrNull()?.artist }.coerceAtLeast(0); out += l.removeAt(i) }
        return out
    }
}
