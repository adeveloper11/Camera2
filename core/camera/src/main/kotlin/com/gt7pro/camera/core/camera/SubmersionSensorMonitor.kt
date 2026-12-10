package com.gt7pro.camera.core.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class SubmersionSensorMonitor(context: Context) {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)

    fun isSubmergedFlow(): Flow<Boolean> = callbackFlow {
        if (pressureSensor == null) {
            trySend(false)
            close()
            return@callbackFlow
        }
        var baselineHpa: Float? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val hpa = event.values[0]
                if (baselineHpa == null) baselineHpa = hpa
                // >15 hPa sudden rise (~15cm water depth) triggers Sub-Surface AI Mode
                val submerged = (hpa - (baselineHpa ?: hpa)) > 15.0f
                trySend(submerged)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, pressureSensor, SensorManager.SENSOR_DELAY_NORMAL)
        awaitClose { sensorManager.unregisterListener(listener) }
    }
}
