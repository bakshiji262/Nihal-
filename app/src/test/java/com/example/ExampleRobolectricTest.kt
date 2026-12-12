package com.example

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioRoutingEngine
import com.example.telecom.CallSessionCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches SplitAudio`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("SplitAudio", appName)
    }

    @Test
    fun `call duration formatter formats minutes and hours`() {
        assertEquals("00:00", CallSessionCoordinator.formatDuration(0L))
        assertEquals("01:05", CallSessionCoordinator.formatDuration(65L))
        assertEquals("01:01:01", CallSessionCoordinator.formatDuration(3661L))
    }

    @Test
    fun `audio routing engine classifies bluetooth comm vs a2dp media devices accurately`() {
        assertTrue(AudioRoutingEngine.isBluetoothCommType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertFalse(AudioRoutingEngine.isBluetoothCommType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertTrue(AudioRoutingEngine.isMediaSinkType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertTrue(AudioRoutingEngine.isMediaSinkType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
    }
}
