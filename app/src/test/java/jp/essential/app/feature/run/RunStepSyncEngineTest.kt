package jp.essential.app.feature.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class RunStepSyncEngineTest {
    private class FakeRunStorage : RunSyncStorage {
        override val strideCm: Double = 70.0
        override val weightKg: Double = 60.0
        private val records = linkedMapOf<String, RunRecord>()
        private var currentJourney = RunJourney()
        private var anchor: Pair<Long, String>? = null

        override fun read(date: String): RunRecord = records[date] ?: RunRecord(date)

        override fun save(record: RunRecord) {
            records[record.date] = record
        }

        override fun journey(prefectures: List<RunPrefecture>): RunJourney =
            currentJourney.settle(prefectures)

        override fun saveJourney(state: RunJourney) {
            currentJourney = state
        }

        override fun saveWalking(record: RunRecord, prefectures: List<RunPrefecture>): RunJourney {
            val added = (record.distanceMeters - read(record.date).distanceMeters).coerceAtLeast(0.0)
            val state = journey(prefectures).advance(added, prefectures)
            records[record.date] = record
            currentJourney = state
            return state
        }

        override fun readSensorAnchor(): Pair<Long, String>? = anchor

        override fun saveSensorAnchor(total: Long, date: String) {
            anchor = total to date
        }
    }

    private val tokyoOnly = listOf(
        RunPrefecture(
            id = 13,
            name = "東京都",
            areaKm2 = 2194.0,
        ),
    )

    @Test
    fun appOpenSyncAppliesOfflineDeltaOnceAndAdvancesJourney() {
        val storage = FakeRunStorage()
        val engine = RunStepSyncEngine(storage)

        // 初回読み取りで基準値を設定
        val first = engine.applySensorTotal(
            total = 1000L,
            date = "2026-11-29",
            addInactiveDuration = true,
            prefectures = tokyoOnly,
        )
        assertNotNull(first)
        assertEquals(0L, first!!.first.steps)
        assertEquals(1000L to "2026-11-29", storage.readSensorAnchor())

        // 次回アプリ起動時にアプリ閉鎖中の350歩を自動加算
        val second = engine.applySensorTotal(
            total = 1350L,
            date = "2026-11-29",
            addInactiveDuration = true,
            prefectures = tokyoOnly,
        )
        assertNotNull(second)
        assertEquals(350L, second!!.first.steps)
        assertEquals(245.0, second.first.distanceMeters, 0.001)
        assertEquals(350L * 600L, second.first.activeMillis)
        assertEquals(0.245, second.second.distanceKm, 0.0001)

        // 同一センサー値での再同期では二重加算しない
        val duplicate = engine.applySensorTotal(
            total = 1350L,
            date = "2026-11-29",
            addInactiveDuration = true,
            prefectures = tokyoOnly,
        )
        assertEquals(350L, duplicate!!.first.steps)
        assertEquals(0.245, duplicate.second.distanceKm, 0.0001)
    }

    @Test
    fun preservesLiveActiveMillisAndResetsAnchorAcrossDayBoundary() {
        val storage = FakeRunStorage()
        val engine = RunStepSyncEngine(storage)

        engine.applySensorTotal(
            total = 500L,
            date = "2026-11-29",
            addInactiveDuration = false,
            prefectures = tokyoOnly,
        )

        // 画面滞在中の未保存歩行時間を維持したままセンサー増分を反映する
        val updated = engine.applySensorTotal(
            total = 510L,
            date = "2026-11-29",
            addInactiveDuration = false,
            prefectures = tokyoOnly,
            minimumActiveMillis = 12_000L,
        )
        assertEquals(10L, updated!!.first.steps)
        assertEquals(12_000L, updated.first.activeMillis)

        // 日付が変わった直後の起動は新日の基準取り直しのみ
        val nextDayInit = engine.applySensorTotal(
            total = 800L,
            date = "2026-11-30",
            addInactiveDuration = true,
            prefectures = tokyoOnly,
        )
        assertEquals(0L, nextDayInit!!.first.steps)
        assertEquals(800L to "2026-11-30", storage.readSensorAnchor())

        // 同日中の増加分は自動加算される
        val nextDayWalk = engine.applySensorTotal(
            total = 825L,
            date = "2026-11-30",
            addInactiveDuration = true,
            prefectures = emptyList(),
        )
        assertEquals(25L, nextDayWalk!!.first.steps)
        assertEquals(25L * 600L, nextDayWalk.first.activeMillis)
        assertEquals(35 * 0.70 / 1000.0, nextDayWalk.second.distanceKm, 0.0001)
    }
}
