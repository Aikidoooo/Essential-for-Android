package jp.essential.app.feature.run

import kotlin.math.PI

internal data class RunPrefecture(val id: Int, val name: String, val areaKm2: Double)

/** 累計距離を円周とした面積を、一度だけ各県へ割り当てる。 */
internal data class RunJourney(
    val distanceKm: Double = 0.0,
    val currentId: Int = 13,
    val completed: Set<Int> = emptySet(),
) {
    val areaKm2: Double get() = distanceKm * distanceKm / (4.0 * PI)
    fun remainingArea(prefectures: List<RunPrefecture>): Double =
        (areaKm2 - prefectures.filter { it.id in completed }.sumOf { it.areaKm2 }).coerceAtLeast(0.0)
    fun fraction(prefectures: List<RunPrefecture>): Double {
        if (currentId in completed) return 1.0
        val target = prefectures.firstOrNull { it.id == currentId } ?: return 0.0
        return (remainingArea(prefectures) / target.areaKm2).coerceIn(0.0, 1.0)
    }
    fun settle(prefectures: List<RunPrefecture>): RunJourney {
        val target = prefectures.firstOrNull { it.id == currentId } ?: return this
        return if (currentId !in completed && remainingArea(prefectures) + 1e-8 >= target.areaKm2)
            copy(completed = completed + currentId) else this
    }
    fun advance(meters: Double, prefectures: List<RunPrefecture>): RunJourney {
        require(meters.isFinite() && meters >= 0)
        return copy(distanceKm = distanceKm + meters / 1000.0).settle(prefectures)
    }
    fun move(nextId: Int, prefectures: List<RunPrefecture>): RunJourney {
        if (currentId !in completed || nextId !in RunBorders.neighbors(currentId)) return this
        return copy(currentId = nextId).settle(prefectures)
    }
}

internal object RunBorders {
    // 海峡・橋を含むゲーム用の接続。完成済み県を経由して分岐へ戻れる。
    private val connections = mapOf(
        1 to listOf(2), 2 to listOf(3, 5), 3 to listOf(4, 5), 4 to listOf(6, 7),
        5 to listOf(6), 6 to listOf(7, 15), 7 to listOf(8, 9, 10, 15),
        8 to listOf(9, 11, 12), 9 to listOf(10, 11), 10 to listOf(11, 15, 20),
        11 to listOf(12, 13, 19, 20), 12 to listOf(13), 13 to listOf(14, 19),
        14 to listOf(19, 22), 15 to listOf(16, 20), 16 to listOf(17, 20, 21),
        17 to listOf(18, 21), 18 to listOf(21, 25, 26), 19 to listOf(20, 22),
        20 to listOf(21, 22, 23), 21 to listOf(23, 24, 25), 22 to listOf(23),
        23 to listOf(24), 24 to listOf(25, 26, 29, 30), 25 to listOf(26),
        26 to listOf(27, 28, 29), 27 to listOf(28, 29, 30), 28 to listOf(31, 33, 36),
        29 to listOf(30), 31 to listOf(32, 33, 34), 32 to listOf(34, 35),
        33 to listOf(34, 37), 34 to listOf(35, 38), 35 to listOf(40),
        36 to listOf(37, 38, 39), 37 to listOf(38), 38 to listOf(39),
        40 to listOf(41, 43, 44), 41 to listOf(42), 43 to listOf(44, 45, 46),
        44 to listOf(45), 45 to listOf(46), 46 to listOf(47),
    )
    fun neighbors(id: Int): Set<Int> = (connections[id].orEmpty() +
        connections.filterValues { id in it }.keys).toSortedSet()
}
