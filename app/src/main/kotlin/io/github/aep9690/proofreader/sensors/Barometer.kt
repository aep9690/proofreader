package io.github.aep9690.proofreader.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Air pressure from the phone's barometer, for the recording data set: gas volume scales as
 * 1/P, so weather swings of 1–3 % in pressure show up in a dough's volume.
 *
 * [start] and [stop] follow the camera screen's lifecycle so the sensor is off otherwise.
 * [latestHpa] is safe to read from any thread.
 */
class Barometer(
    context: Context,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_PRESSURE)

    /** Sensor name and vendor, or null if the phone has no barometer. */
    val name: String? = sensor?.let { "${it.vendor} ${it.name}" }

    /** Latest reading in hectopascals (= millibar), or NaN before the first reading or without a sensor. */
    @Volatile var latestHpa: Float = Float.NaN
        private set

    private var running = false

    /** Starts listening; calling it again while running does nothing. */
    fun start() {
        if (running) return
        val s = sensor ?: return
        running = manager?.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL) == true
    }

    fun stop() {
        if (!running) return
        manager?.unregisterListener(this)
        running = false
        latestHpa = Float.NaN
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_PRESSURE) latestHpa = event.values[0]
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) = Unit
}
