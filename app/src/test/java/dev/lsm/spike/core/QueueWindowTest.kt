package dev.lsm.spike.core

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueWindowTest {
    @Test
    fun queueWindowClampsAtBothBoundariesAndKeepsTheCurrentIndexRelative() {
        assertEquals(QueueWindow(0, 80, 0), queueWindow(200, 0))
        assertEquals(QueueWindow(70, 180, 100), queueWindow(200, 100))
        assertEquals(QueueWindow(169, 200, 199), queueWindow(200, 500))
        assertEquals(QueueWindow(0, 0, 0), queueWindow(0, -1))
    }

    @Test
    fun restoredQueueIndexIsSafelyClamped() {
        assertEquals(0, clampQueueIndex(-1, 0))
        assertEquals(0, clampQueueIndex(-1, 3))
        assertEquals(2, clampQueueIndex(30, 3))
    }
}
