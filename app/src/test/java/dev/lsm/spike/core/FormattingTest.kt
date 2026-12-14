package dev.lsm.spike.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class FormattingTest {
    @Test
    fun formatsTrackDurationsAndClampsNegativeValues() {
        assertEquals("0:00", time(0))
        assertEquals("1:01", time(61_000))
        assertEquals("60:00", time(3_600_000))
        assertEquals("0:00", time(-1))
    }

    @Test
    fun providesUsefulMessagesForNetworkFailures() {
        val unreachable = "Can't reach the server. Check your network and that the server is running."
        assertEquals(unreachable, friendly(UnknownHostException()))
        assertEquals(unreachable, friendly(ConnectException()))
        assertEquals("The server took too long to answer.", friendly(SocketTimeoutException()))
    }

    @Test
    fun preservesOtherMessagesAndProvidesAFallback() {
        assertEquals("Wrong password", friendly(IllegalStateException("Wrong password")))
        assertEquals("Something went wrong", friendly(IllegalStateException()))
    }
}