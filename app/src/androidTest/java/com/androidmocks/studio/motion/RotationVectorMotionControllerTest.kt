package com.androidmocks.studio.motion

import android.view.Surface
import android.hardware.SensorManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.studio.model.CameraState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RotationVectorMotionControllerTest {
    @Test
    fun displayRotationRemapsTheSensorAxes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val controller = RotationVectorMotionController(context, {}, {}, sensorProvider = { null })

        assertEquals(SensorManager.AXIS_X to SensorManager.AXIS_Y, controller.displayAxes(Surface.ROTATION_0))
        assertEquals(SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X, controller.displayAxes(Surface.ROTATION_90))
        assertEquals(SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y, controller.displayAxes(Surface.ROTATION_180))
        assertEquals(SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X, controller.displayAxes(Surface.ROTATION_270))
        controller.dispose()
    }

    @Test
    fun absentSensorReportsManualFallbackAndDoesNotRegister() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val statuses = mutableListOf<String>()
        val controller = RotationVectorMotionController(context, {}, { status -> statuses.add(status) }, sensorProvider = { null })

        controller.setEnabled(true, CameraState.DEFAULT)
        controller.setLifecycleResumed(true, CameraState.DEFAULT)

        assertTrue(statuses.last().contains("sensor unavailable"))
        assertTrue(statuses.last().contains("manual controls remain available"))
        controller.setLifecycleResumed(false, CameraState.DEFAULT)
        controller.dispose()
    }
}
