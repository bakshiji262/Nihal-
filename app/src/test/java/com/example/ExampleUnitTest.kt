package com.example

import com.example.telecom.CallSessionCoordinator
import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun formatDuration_formatsMinutesAndHoursAccurately() {
        assertEquals("00:00", CallSessionCoordinator.formatDuration(0L))
        assertEquals("00:45", CallSessionCoordinator.formatDuration(45L))
        assertEquals("01:05", CallSessionCoordinator.formatDuration(65L))
        assertEquals("01:01:01", CallSessionCoordinator.formatDuration(3661L))
    }
}
