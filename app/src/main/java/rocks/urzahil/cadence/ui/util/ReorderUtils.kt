package rocks.urzahil.cadence.ui.util

/**
 * Applies a new order of some items ([reorderedSubset]) to the full list ([fullOrder]): the
 * slots the subset's items held are refilled in the new order, and every other item stays
 * where it was. Items missing from either list (it changed meanwhile) are left out of the
 * reorder, so a stale subset can't drop or duplicate anything.
 */
fun <T> mergeReorderedSubset(fullOrder: List<T>, reorderedSubset: List<T>): List<T> {
    val inFull = fullOrder.toSet()
    val moved = reorderedSubset.filter { it in inFull }.distinct()
    val movedSet = moved.toSet()
    val replacements = moved.iterator()
    return fullOrder.map { item -> if (item in movedSet) replacements.next() else item }
}
