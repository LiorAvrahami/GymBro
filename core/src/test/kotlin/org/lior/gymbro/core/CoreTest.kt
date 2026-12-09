package org.lior.gymbro.core

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun t(y: Int, m: Int, d: Int, h: Int) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    private val stations = listOf(
        Station("a", "Arm curl", qrValue = "https://technogym.com/x", qrFormat = "QR_CODE", createdAt = 1),
        Station("b", "Bench", createdAt = 2, weightIncrement = 2.5, images = listOf("b1.jpg", "b2.jpg"),
            nfcId = "04A1B2C3D4E5F6", nfcNdef = "https://gym.example/bench"),
        Station("c", "Old", createdAt = 3, deleted = true),
        Station("d", "Dumbbells", createdAt = 4),
    )
    private val uses = listOf(
        StationUse("u1", "a", t(2026, 11, 23, 18), 10, 30.0, 5, "Arm curl", "qr", t(2026, 11, 23, 17)),
        StationUse("u2", "a", t(2026, 11, 24, 18), 12, 35.0, 7, "Arm curl", "grid"),
        StationUse("u3", "a", t(2026, 11, 24, 19), 8, 40.0, 9, editedAt = t(2026, 11, 24, 21)),
        StationUse("u4", "b", t(2026, 11, 24, 19), 15, 20.0, 3),
    )

    @Test fun jsonRoundTrip() {
        val d = GymData(createdAt = 5, savedAt = 6, saveCount = 7, stations = stations, uses = uses, deletedUseIds = listOf("x1"))
        val back = JsonCodec.decode(JsonCodec.encode(d))
        assertEquals(d, back)
    }

    @Test fun jsonLenient() {
        val d = JsonCodec.decode("""{"stations":[{"id":"x","weightIncrement":-1}],"uses":[{"id":"u","stationId":"x"}]}""")
        assertEquals(Station.DEFAULT_INCREMENT, d.stations[0].weightIncrement)
        assertNull(d.stations[0].qrValue)
        assertNull(d.stations[0].nfcId)
        assertTrue(!d.stations[0].hasNfc)
        assertEquals(0, d.uses[0].reps)
        assertEquals(0, d.uses[0].editedAt)
    }

    @Test fun nfcMatching() {
        // linked by id: the id decides, whatever the tag holds
        assertEquals(NfcMatch("b", "id"), matchNfc(stations, "04A1B2C3D4E5F6", "anything").short())
        // a deleted station is never opened
        val gone = stations.map { if (it.id == "b") it.copy(deleted = true) else it }
        assertNull(matchNfc(gone, "04A1B2C3D4E5F6", null))
        // an unlinked tag that holds a station's QR code opens that station
        assertEquals(NfcMatch("a", "qr"), matchNfc(stations, "04FFFFFFFFFFFF", "https://technogym.com/x").short())
        // ...also when it is one of the tag's records
        assertEquals(NfcMatch("a", "qr"), matchNfc(stations, "04FFFFFFFFFFFF", "Arm curl\nhttps://technogym.com/x").short())
        assertNull(matchNfc(stations, "04FFFFFFFFFFFF", "https://technogym.com/x/other"))
        // an unlinked tag with a steady id that holds the same as a linked tag is not guessed (the gym's tags may all
        // hold the same link)
        assertNull(matchNfc(stations, "04FFFFFFFFFFFF", "https://gym.example/bench"))
        // a tag whose id changes at every tap: what it holds decides, when one station has it
        assertTrue(isRandomNfcId("08A1B2C3"))
        assertTrue(!isRandomNfcId("04A1B2C3D4E5F6"))
        assertTrue(!isRandomNfcId(null))
        assertEquals(NfcMatch("b", "ndef"), matchNfc(stations, "08123456", "https://gym.example/bench").short())
        assertEquals(NfcMatch("b", "ndef"), matchNfc(stations, "", "https://gym.example/bench").short())
        val two = stations + Station("e", "Row", createdAt = 5, nfcId = "08654321", nfcNdef = "https://gym.example/bench")
        assertNull(matchNfc(two, "08123456", "https://gym.example/bench"))
        // nothing to go by
        assertNull(matchNfc(stations, "04FFFFFFFFFFFF", null))
        assertNull(matchNfc(stations, null, null))
    }

    /** A match by station id, for comparing. */
    private fun NfcMatch?.short(): NfcMatch? = this?.let { NfcMatch(Station(it.station.id, "", createdAt = 0), it.by) }
    private fun NfcMatch(stationId: String, by: String) = org.lior.gymbro.core.NfcMatch(Station(stationId, "", createdAt = 0), by)

    @Test fun launcherOrderPutsCodelessFirst() {
        assertEquals(listOf("b", "d", "a"), launcherOrder(stations).map { it.id })
    }

    @Test fun gridFitsEverything() {
        for (n in 1..60) {
            val g = GridFit.fit(n, 1000f, 1600f, 10f)
            assertTrue(g.cols * g.rows >= n, "n=$n")
            assertTrue(g.rows * g.cellH + (g.rows - 1) * 10f <= 1600.5f, "n=$n height")
            assertTrue(g.cols * g.cellW + (g.cols - 1) * 10f <= 1000.5f, "n=$n width")
            assertTrue(g.cols >= 2)
            assertTrue(g.cellH <= g.cellW + 0.01f)
        }
        // the draft: 8 stations, two columns
        assertEquals(2, GridFit.fit(8, 780f, 1100f, 30f).cols)
        // many stations: more columns
        assertTrue(GridFit.fit(40, 780f, 1100f, 10f).cols > 3)
    }

    @Test fun weights() {
        assertEquals("40", fmtWeight(40.0))
        assertEquals("12.5", fmtWeight(12.5))
        assertEquals("2.25", fmtWeight(2.25))
        assertEquals(0.3, stepWeight(0.1, 0.1, 2))
        assertEquals(0.0, stepWeight(2.5, 5.0, -1))
        assertEquals(2.5, parseIncrement("2,5"))
        assertNull(parseIncrement("0"))
        assertNull(parseIncrement("abc"))
    }

    @Test fun stats() {
        val now = t(2026, 11, 24, 20)
        assertEquals(mapOf("a" to 20, "b" to 15), Stats.repsTodayByStation(uses, now, zone))
        assertEquals("u3", Stats.lastUse(uses, "a")!!.id)
        val per = Stats.perStation(uses, zone).getValue("a")
        assertEquals(3, per.sets)
        assertEquals(40.0, per.bestWeight)
        assertEquals(listOf(LocalDate.of(2026, 11, 23) to 30.0, LocalDate.of(2026, 11, 24) to 40.0), per.maxWeightByDay)
        val days = Stats.lastDays(uses, now, zone, 7)
        assertEquals(7, days.size)
        assertEquals(3, days.last().sets)
        assertEquals(0, days.first().sets)
        assertEquals(2, Stats.streak(uses, now, zone))
        assertEquals(4, Stats.total(uses, zone, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)).sets)
        // the set entered last: the latest by the time it was entered (u3 and u4 have the same time: either)
        val d = GymData(createdAt = 1, stations = stations, uses = uses + StationUse("u5", "d", t(2026, 11, 24, 22), 10, 5.0, 5))
        assertEquals("u5", d.lastUse!!.id)
        assertEquals("u2", d.use("u2")!!.id)
        assertNull(GymData(createdAt = 1).lastUse)
        assertEquals("b", d.stationByNfcId("04A1B2C3D4E5F6")!!.id)
    }

    @Test fun mergeKeepsEverything() {
        // the phone's copy: an older backup restored by Android, plus a set done before the folder was chosen again
        val phone = GymData(createdAt = 100, savedAt = 500, saveCount = 9,
            stations = listOf(stations[0], stations[1].copy(name = "Bench (old name)", updatedAt = 2)),
            uses = listOf(uses[0], uses[1], StationUse("p1", "a", t(2026, 11, 25, 8), 9, 30.0, 4)))
        // the folder's copy: newer, with a renamed station, a deleted set (u2) and more sets
        val folder = GymData(createdAt = 100, savedAt = 400, saveCount = 12,
            stations = listOf(stations[0], stations[1].copy(name = "Bench", updatedAt = 50), stations[3]),
            uses = listOf(uses[0], uses[2], uses[3]), deletedUseIds = listOf("u2"))
        val m = Merge.merge(phone, folder)
        assertEquals(listOf("u1", "u3", "u4", "p1"), m.uses.map { it.id })
        assertEquals("Bench", m.station("b")!!.name)
        assertEquals(setOf("a", "b", "d"), m.stations.map { it.id }.toSet())
        assertEquals(listOf("u2"), m.deletedUseIds)
        assertEquals(500, m.savedAt)
        assertEquals(12, m.saveCount)
        assertEquals(m, Merge.merge(folder, phone).copy(stations = m.stations))
        assertTrue(Merge.sameContent(m, Merge.merge(m, phone)))
        assertTrue(!Merge.sameContent(m, phone))
        // a deleted station stays deleted when the deletion is the newer change
        val del = folder.copy(stations = folder.stations.map { if (it.id == "d") it.copy(deleted = true, updatedAt = 99) else it })
        assertTrue(Merge.merge(phone, del).station("d")!!.deleted)
        // different first-use dates: the older is kept
        assertEquals(50, Merge.merge(phone.copy(createdAt = 50), folder).createdAt)
        // a set changed in one copy (edit / undo): the change is kept, whichever copy comes first
        val fixed = uses[0].copy(weight = 32.5, editedAt = t(2026, 11, 25, 9))
        val edited = folder.copy(uses = folder.uses.map { if (it.id == "u1") fixed else it })
        assertEquals(fixed, Merge.merge(phone, edited).use("u1"))
        assertEquals(fixed, Merge.merge(edited, phone).use("u1"))
        assertTrue(!Merge.sameContent(Merge.merge(phone, folder), Merge.merge(phone, edited)))
        // changed twice: the later change wins
        val again = fixed.copy(weight = 35.0, editedAt = t(2026, 11, 25, 10))
        assertEquals(again, Merge.merge(edited, phone.copy(uses = listOf(again))).use("u1"))
        assertEquals(again, Merge.merge(phone.copy(uses = listOf(again)), edited).use("u1"))
        // a deleted set stays deleted even if the other copy changed it
        assertNull(Merge.merge(edited, folder.copy(uses = folder.uses.filter { it.id != "u1" }, deletedUseIds = listOf("u2", "u1"))).use("u1"))
    }
}
