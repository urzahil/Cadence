package rocks.urzahil.cadence.playback

/**
 * Which episode follows [currentGuid] in Up Next, worked out while it plays, so auto-play still
 * knows once the finished episode is saved as played and drops out of the list.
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
         * The episode to start after [endedGuid] finished: the one that followed it if it is still
         * in Up Next, otherwise (it was played or removed meanwhile) the top of Up Next. Null when
         * the ended episode was the last one, or nothing is left.
         */
        fun resolveNext(follower: UpNextFollower?, endedGuid: String, upNextGuids: List<String>): String? {
            val candidates = upNextGuids.filter { it != endedGuid }
            if (follower == null || follower.currentGuid != endedGuid) {
                return UpNextFollower.update(null, endedGuid, upNextGuids).nextGuid?.takeIf { it in candidates }
            }
            val next = follower.nextGuid ?: return null
            return next.takeIf { it in candidates } ?: candidates.firstOrNull()
        }
    }
}
