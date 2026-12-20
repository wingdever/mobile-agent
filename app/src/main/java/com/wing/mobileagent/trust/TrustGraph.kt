package com.wing.mobileagent.trust

import kotlin.math.pow

/**
 * Trust as seen from one user (ledger/plans/user-identity-trust.md §7). Pure:
 * takes the effective statements (newest per from → to), already checked.
 *
 * 1. My own rely statement about X is the answer; nothing is derived.
 * 2. Otherwise follow rely edges from me, at most [MAX_HOPS] hops, passing
 *    only through people I trust (directly, or derived to at least [SOME]).
 * 3. Full = 1.0, limited = 0.5; a path is the product × 0.8^(hops − 1);
 *    the best path wins.
 * 4. Someone I trust who distrusts X is reported, not counted.
 */
object TrustGraph {
    const val MAX_HOPS = 3
    const val HIGH = 0.6
    const val SOME = 0.3
    private const val DECAY = 0.8

    /** A statement's edge: [level] as in §6 (rely −1..2, verify 0..1). */
    data class Edge(val from: String, val to: String, val level: Int)

    /** One hop of a path: arriving at [id] over an edge of [level]. */
    data class Step(val id: String, val level: Int)

    data class Result(
        /** My own rely level about the target, when I said one (not 0). */
        val direct: Int?,
        /** Derived value in 0..1; for a direct answer, its edge weight (0 for distrust). */
        val value: Double,
        /** full / limited / distrust (direct), or high / some / unknown (derived). */
        val tier: String,
        /** The best path after me; empty for a direct answer or none. */
        val path: List<Step>,
        /** People I trust who distrust the target. */
        val distrustedBy: List<String>,
        /** People I trust who verified the target's key. */
        val vouchedBy: List<String>,
    )

    fun weight(level: Int) = when (level) { 2 -> 1.0; 1 -> 0.5; else -> 0.0 }

    fun explain(me: String, rely: List<Edge>, verify: List<Edge>, target: String): Result {
        val mine = rely.filter { it.from == me && it.level != 0 }.associate { it.to to it.level }
        val best = derive(me, rely, mine)
        val trusted = trusted(me, mine, best)
        val distrustedBy = rely.filter { it.to == target && it.level == -1 && it.from in trusted }.map { it.from }.distinct()
        val vouchedBy = verify.filter { it.to == target && it.level == 1 && it.from in trusted }.map { it.from }.distinct()

        mine[target]?.let { level ->
            val tier = when (level) { 2 -> "full"; 1 -> "limited"; else -> "distrust" }
            return Result(level, weight(level), tier, emptyList(), distrustedBy, vouchedBy)
        }
        val hit = best[target]
        val value = hit?.first ?: 0.0
        val tier = when {
            value >= HIGH -> "high"
            value >= SOME -> "some"
            else -> "unknown"
        }
        return Result(null, value, tier, if (tier == "unknown") emptyList() else hit!!.second, distrustedBy, vouchedBy)
    }

    /** Everyone I trust: my direct full or limited, or derived to at least [SOME]; never anyone I distrust. */
    fun trusted(me: String, mine: Map<String, Int>, best: Map<String, Pair<Double, List<Step>>>): Set<String> =
        (mine.filterValues { it >= 1 }.keys + best.filter { it.value.first >= SOME && mine[it.key] == null }.keys) - me

    /** Best derived value and path for every reachable person. */
    private fun derive(me: String, rely: List<Edge>, mine: Map<String, Int>): Map<String, Pair<Double, List<Step>>> {
        val out = rely.filter { it.level >= 1 }.groupBy { it.from }
        val best = HashMap<String, Pair<Double, List<Step>>>()
        // Per hop count: the best product reaching each person, and its path.
        var layer = mapOf(me to (1.0 to emptyList<Step>()))
        for (hops in 1..MAX_HOPS) {
            val next = HashMap<String, Pair<Double, List<Step>>>()
            for ((node, reach) in layer) {
                if (node != me && !passable(node, mine, best)) continue
                for (edge in out[node].orEmpty()) {
                    val to = edge.to
                    if (to == me || reach.second.any { it.id == to }) continue
                    // Someone I rated myself is reached only by my own edge (rule 1).
                    if (hops > 1 && mine.containsKey(to)) continue
                    val product = reach.first * weight(edge.level)
                    if (product > (next[to]?.first ?: 0.0)) next[to] = product to (reach.second + Step(to, edge.level))
                }
            }
            for ((to, reach) in next) {
                val value = reach.first * DECAY.pow(hops - 1)
                if (value > (best[to]?.first ?: 0.0)) best[to] = value to reach.second
            }
            layer = next
        }
        return best
    }

    private fun passable(node: String, mine: Map<String, Int>, best: Map<String, Pair<Double, List<Step>>>): Boolean {
        val direct = mine[node]
        if (direct != null) return direct >= 1
        return (best[node]?.first ?: 0.0) >= SOME
    }
}
