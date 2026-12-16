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
    fun afterTheLastEpisodeTheTopOfUpNextFollows() {
        var follower = UpNextFollower.update(null, "c", listOf("a", "b", "c"))
        assertNull(follower.nextGuid)
        assertEquals("a", UpNextFollower.resolveNext(follower, "c", listOf("a", "b", "c")))
        // Saved as played and gone from Up Next: still on to the top.
        follower = UpNextFollower.update(follower, "c", listOf("a", "b"))
        assertEquals("a", UpNextFollower.resolveNext(follower, "c", listOf("a", "b")))
    }

    @Test
    fun nothingFollowsWhenUpNextIsEmptied() {
        val follower = UpNextFollower.update(null, "c", listOf("c"))
        assertNull(UpNextFollower.resolveNext(follower, "c", listOf("c")))
        assertNull(UpNextFollower.resolveNext(follower, "c", emptyList()))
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

    // tail() is what goes into the player's queue, so the lock screen's Next button steps
    // through the same episodes, in the same order, that auto-play would have reached.

    @Test
    fun theQueueIsTheRestOfUpNext() {
        val follower = UpNextFollower.update(null, "b", listOf("a", "b", "c", "d"))
        assertEquals(listOf("c", "d", "a"), UpNextFollower.tail(follower, "b", listOf("a", "b", "c", "d")))
    }

    @Test
    fun theTopOfUpNextIsQueuedBehindTheLastEpisode() {
        var follower = UpNextFollower.update(null, "c", listOf("a", "b", "c"))
        assertEquals(listOf("a", "b"), UpNextFollower.tail(follower, "c", listOf("a", "b", "c")))
        // Played and gone from Up Next: what is left at the top still follows.
        follower = UpNextFollower.update(follower, "c", listOf("a", "b"))
        assertEquals(listOf("a", "b"), UpNextFollower.tail(follower, "c", listOf("a", "b")))
    }

    @Test
    fun theQueueWrapsAroundToEpisodesAboveTheCurrentOne() {
        val follower = UpNextFollower.update(null, "b", listOf("a", "b", "c", "d"))
        assertEquals(listOf("c", "d", "a"), UpNextFollower.tail(follower, "b", listOf("a", "b", "c", "d")))
    }

    @Test
    fun theQueueKeepsItsPlaceAfterTheEpisodeLeavesUpNext() {
        var follower = UpNextFollower.update(null, "b", listOf("a", "b", "c", "d"))
        follower = UpNextFollower.update(follower, "b", listOf("a", "c", "d"))
        assertEquals(listOf("c", "d", "a"), UpNextFollower.tail(follower, "b", listOf("a", "c", "d")))
    }

    @Test
    fun ifTheFollowingEpisodeWasRemovedWhatIsLeftOfUpNextIsQueued() {
        var follower = UpNextFollower.update(null, "b", listOf("a", "b", "c", "d"))
        follower = UpNextFollower.update(follower, "b", listOf("a", "d"))
        assertEquals(listOf("a", "d"), UpNextFollower.tail(follower, "b", listOf("a", "d")))
    }

    @Test
    fun anEpisodeFromOutsideUpNextQueuesAllOfIt() {
        val follower = UpNextFollower.update(null, "x", listOf("a", "b"))
        assertEquals(listOf("a", "b"), UpNextFollower.tail(follower, "x", listOf("a", "b")))
    }

    @Test
    fun reorderingUpNextReordersTheQueue() {
        var follower = UpNextFollower.update(null, "a", listOf("a", "b", "c"))
        follower = UpNextFollower.update(follower, "a", listOf("a", "c", "b"))
        assertEquals(listOf("c", "b"), UpNextFollower.tail(follower, "a", listOf("a", "c", "b")))
        follower = UpNextFollower.update(follower, "a", listOf("c", "a", "b"))
        assertEquals(listOf("b", "c"), UpNextFollower.tail(follower, "a", listOf("c", "a", "b")))
    }
}
