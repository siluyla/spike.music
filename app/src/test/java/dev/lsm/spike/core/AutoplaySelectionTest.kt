package dev.lsm.spike.core

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoplaySelectionTest {
    @Test
    fun prefersFreshTracksAndExcludesCurrentAndUpcomingTracks() {
        val result = selectAutoplayCandidate(
            candidates = listOf("current", "queued", "heard", "fresh"),
            id = { it },
            currentId = "current",
            upcoming = setOf("queued"),
            played = listOf("heard"),
            random = Random(1)
        )

        assertEquals("fresh", result)
    }

    @Test
    fun recyclesLeastRecentlyPlayedEligibleTrack() {
        val result = selectAutoplayCandidate(
            candidates = listOf("played-recently", "queued", "played-long-ago", "current"),
            id = { it },
            currentId = "current",
            upcoming = setOf("queued"),
            played = listOf("played-long-ago", "played-recently"),
            random = Random(1)
        )

        assertEquals("played-long-ago", result)
    }

    @Test
    fun returnsNullWhenEveryCandidateIsCurrentOrQueued() {
        val result = selectAutoplayCandidate(
            candidates = listOf("current", "queued"),
            id = { it },
            currentId = "current",
            upcoming = setOf("queued"),
            played = emptyList(),
            random = Random(1)
        )

        assertNull(result)
    }
}
