package rocks.urzahil.cadence.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpNextFollowerTest {

    @Test
    fun theEpisodeAfterTheCurrentOneFollows() {
        val follower = UpNextFollower.update(null, "b", listOf("a", "b", "c"))
        assertEquals("c", follower.nextGuid)
    }

    @Test
    fun nothingFollowsTheLastEpisode() {
        val follower = UpNextFollower.update(null, "c", listOf("a", "b", "c"))
        assertNull(follower.nextGuid)
        assertNull(UpNextFollower.resolveNext(follower, "c", listOf("a", "b")))
    }

    @Test
    fun finishingKeepsThePlaceAfterTheEpisodeLeavesUpNext() {
        var follower = UpNextFollower.update(null, "b", listOf("a", "b", "c"))
        // Saved as played: "b" drops out of Up Next before the end is handled.
        follower = UpNextFollower.update(follower, "b", listOf("a", "c"))
        assertEquals("c", UpNextFollower.resolveNext(follower, "b", listOf("a", "c")))
    }

    @Test
    fun reorderingWhilePlayingChangesWhatFollows() {
        var follower = UpNextFollower.update(null, "a", listOf("a", "b", "c"))
        follower = UpNextFollower.update(follower, "a", listOf("a", "c", "b"))
        assertEquals("c", UpNextFollower.resolveNext(follower, "a", listOf("a", "c", "b")))
    }

    @Test
    fun anEpisodeFromOutsideUpNextContinuesWithTheTopOfUpNext() {
        val follower = UpNextFollower.update(null, "x", listOf("a", "b"))
        assertEquals("a", UpNextFollower.resolveNext(follower, "x", listOf("a", "b")))
    }

    @Test
    fun ifTheFollowingEpisodeWasRemovedTheTopOfUpNextPlays() {
        var follower = UpNextFollower.update(null, "b", listOf("a", "b", "c", "d"))
        follower = UpNextFollower.update(follower, "b", listOf("a", "d"))
        assertEquals("a", UpNextFollower.resolveNext(follower, "b", listOf("a", "d")))
    }

    @Test
    fun withoutAFollowerTheCurrentListDecides() {
        assertEquals("c", UpNextFollower.resolveNext(null, "b", listOf("a", "b", "c")))
        assertNull(UpNextFollower.resolveNext(null, "b", emptyList()))
    }
}
