package com.androidmocks.studio.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.androidmocks.studio.model.CameraMotionFilter
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.MotionQuaternion

/** Lifecycle-driven adapter; sensor registration is active only while motion mode is enabled. */
internal class RotationVectorMotionController(
    context: Context,
    private val onCameraChanged: (CameraState) -> Unit,
    private val onStatusChanged: (String) -> Unit,
    sensorProvider: ((SensorManager) -> Sensor?)? = null,
) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val sensor = if (sensorProvider == null) {
        sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    } else {
        sensorProvider(sensorManager)
    }
    private val filter = CameraMotionFilter()
    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)

    private var enabled = false
    private var lifecycleResumed = false
    private var registered = false
    private var referenceCamera = CameraState.DEFAULT
    private var latestOrientation: MotionQuaternion? = null

    fun setEnabled(value: Boolean, camera: CameraState) {
        referenceCamera = camera
        if (enabled == value) return
        enabled = value
        if (!value) latestOrientation = null
        updateRegistration()
    }

    fun setLifecycleResumed(value: Boolean, camera: CameraState) {
        lifecycleResumed = value
        referenceCamera = camera
        if (!value) latestOrientation = null
        updateRegistration()
    }

    fun setManualCamera(camera: CameraState) {
        referenceCamera = camera
        latestOrientation?.let { filter.recenter(it, camera) }
    }

    fun recenter(camera: CameraState) {
        referenceCamera = camera
        latestOrientation?.let { filter.recenter(it, camera) }
        onStatusChanged(if (enabled && registered) "Motion recentered" else statusForCurrentMode())
    }

    fun dispose() {
        enabled = false
        lifecycleResumed = false
        updateRegistration()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!registered || !enabled) return
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        val axes = displayAxes(windowManager.defaultDisplay.rotation)
        if (!SensorManager.remapCoordinateSystem(rotationMatrix, axes.first, axes.second, remappedMatrix)) return
        val orientation = MotionQuaternion.fromRotationMatrix(remappedMatrix)
        val previous = latestOrientation
        latestOrientation = orientation
        if (previous == null) {
            filter.recenter(orientation, referenceCamera)
            onStatusChanged("Motion ready · recenter to set the current pose")
            return
        }
        onCameraChanged(filter.update(orientation, event.timestamp))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateRegistration() {
        val shouldRegister = enabled && lifecycleResumed
        if (registered && !shouldRegister) {
            sensorManager.unregisterListener(this)
            registered = false
        }
        if (!registered && shouldRegister) {
            if (sensor == null) {
                onStatusChanged("Motion sensor unavailable · manual controls remain available")
                return
            }
            registered = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            onStatusChanged(
                if (registered) "Waiting for motion sensor · manual controls remain available"
                else "Motion sensor unavailable · manual controls remain available",
            )
        } else if (!enabled) {
            onStatusChanged("Motion off · manual controls remain available")
        }
    }

    private fun statusForCurrentMode(): String =
        if (enabled && sensor == null) "Motion sensor unavailable · manual controls remain available"
        else "Motion off · manual controls remain available"

    internal fun displayAxes(rotation: Int): Pair<Int, Int> = when (rotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
    }
}
