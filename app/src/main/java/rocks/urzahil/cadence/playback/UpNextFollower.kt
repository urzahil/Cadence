package rocks.urzahil.cadence.playback

/**
 * Which episodes follow [currentGuid] in Up Next, worked out while it plays, so the player's
 * queue still knows the order once the finished episode is saved as played and drops out of
 * the list.
 *
 * [nextGuid] is null when nothing should follow: the current episode was the last one.
 */
data class UpNextFollower(val currentGuid: String, val nextGuid: String?) {
    companion object {
        /**
         * Updates [previous] for the latest Up Next order ([upNextGuids], first to last).
         *
         * - The current episode is in Up Next: the one after it follows (none if it is last).
         * - It just left Up Next (finished or marked played while playing): keep what followed
         *   it before, so the place in the list isn't lost.
         * - It was never in Up Next (started from a show page): Up Next plays from the top.
         */
        fun update(previous: UpNextFollower?, currentGuid: String, upNextGuids: List<String>): UpNextFollower {
            val index = upNextGuids.indexOf(currentGuid)
            return when {
                index >= 0 -> UpNextFollower(currentGuid, upNextGuids.getOrNull(index + 1))
                previous?.currentGuid == currentGuid -> previous
                else -> UpNextFollower(currentGuid, upNextGuids.firstOrNull())
            }
        }

        /**
         * Everything queued after [currentGuid], in order: what the player's timeline holds
         * behind the episode being played, and so what the Next button steps through.
         *
         * While the current episode is still in Up Next this is simply the rest of the list.
         * Once it leaves (played, or removed), [follower] says where its place was, and the
         * queue carries on from there rather than jumping back to the top of Up Next. If the
         * episode that followed is gone too, what is left of Up Next follows instead.
         */
        fun tail(follower: UpNextFollower?, currentGuid: String, upNextGuids: List<String>): List<String> {
            val index = upNextGuids.indexOf(currentGuid)
            if (index >= 0) return upNextGuids.drop(index + 1)
            val remaining = upNextGuids.filterNot { it == currentGuid }
            // No follower for this episode: it was never in Up Next, so Up Next plays from the
            // top. A follower that says nothing follows means it really was the last one.
            val applicable = follower?.takeIf { it.currentGuid == currentGuid } ?: return remaining
            val next = applicable.nextGuid ?: return emptyList()
            val from = remaining.indexOf(next)
            return if (from >= 0) remaining.drop(from) else remaining
        }

        /**
         * The episode to start after [endedGuid] finished: the first of [tail]. Null when the
         * ended episode was the last one, or nothing is left.
         */
        fun resolveNext(follower: UpNextFollower?, endedGuid: String, upNextGuids: List<String>): String? =
            tail(follower, endedGuid, upNextGuids).firstOrNull()
    }
}
