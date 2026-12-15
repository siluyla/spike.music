package dev.lsm.spike.core

internal data class QueueWindow(val first: Int, val lastExclusive: Int, val currentIndex: Int)

internal fun queueWindow(count: Int, currentIndex: Int): QueueWindow {
    require(count >= 0)
    if (count == 0) return QueueWindow(0, 0, 0)
    val current = currentIndex.coerceIn(0, count - 1)
    return QueueWindow(
        first = (current - 30).coerceAtLeast(0),
        lastExclusive = (current + 80).coerceAtMost(count),
        currentIndex = current
    )
}

internal fun clampQueueIndex(index: Int, itemCount: Int): Int {
    require(itemCount >= 0)
    return if (itemCount == 0) 0 else index.coerceIn(0, itemCount - 1)
}
