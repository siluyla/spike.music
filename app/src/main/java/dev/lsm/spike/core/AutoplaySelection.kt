package dev.lsm.spike.core

import kotlin.random.Random

internal fun <T> selectAutoplayCandidate(
    candidates: List<T>,
    id: (T) -> String,
    currentId: String,
    upcoming: Set<String>,
    played: List<String>,
    random: Random = Random.Default
): T? {
    val eligible = candidates.filter { candidate ->
        id(candidate) != currentId && id(candidate) !in upcoming
    }
    val fresh = eligible.filter { id(it) !in played }
    if (fresh.isNotEmpty()) return fresh[random.nextInt(fresh.size)]

    return eligible.minByOrNull { candidate ->
        played.indexOf(id(candidate)).let { if (it < 0) Int.MAX_VALUE else it }
    }
}
