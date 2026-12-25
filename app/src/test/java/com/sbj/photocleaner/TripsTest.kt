package com.sbj.photocleaner

import com.sbj.photocleaner.Trips.Photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripsTest {
    private var id = 0L
    private fun shots(n: Int, day: Long, place: String?, album: String? = null, sorted: Boolean = album == null) =
        List(n) { Photo(++id, day, place, album, sorted) }

    // 사는 곳은 경기도
    private val daily = (0L..60L step 3).flatMap { shots(2, it, "경기도") }

    @Test fun `앨범 기간에 찍은 여행지 사진을 찾는다`() {
        val left = shots(5, 101, null, "DCIM/칭다오/") + shots(2, 102, null, "DCIM/칭다오/")
        val lost = shots(4, 101, "중국") + shots(3, 103, "중국") // 앨범에 남지 않은 마지막 날
        val airport = shots(1, 101, "경기도")
        val other = shots(3, 150, "중국")
        val trip = Trips.find(daily + left + lost + airport + other).single()
        assertEquals("DCIM/칭다오/", trip.album)
        assertEquals(101L to 103L, trip.first to trip.last)
        assertEquals(lost.map { it.id }.toSet(), trip.suggested)
        assertEquals((lost + airport).map { it.id }.toSet(), trip.ids.toSet()) // 보여 주되 미리 고르지는 않는다
    }

    @Test fun `여러 해에 걸친 앨범은 여행으로 보지 않는다`() {
        val person = (100L..900L step 40).flatMap { shots(2, it, null, "DCIM/아인/") }
        assertTrue(Trips.find(daily + person + shots(4, 100, "중국")).isEmpty())
    }

    @Test fun `앨범이 비어 버린 여행도 찾는다`() {
        val osaka = (200L..203L).flatMap { shots(4, it, "일본") }
        val dayTrip = shots(20, 300, "강원도")
        val trip = Trips.find(daily + osaka + dayTrip).single()
        assertEquals(null, trip.album)
        assertEquals("일본", trip.place)
        assertEquals(16, trip.suggested.size)
    }

    @Test fun `여행 기간에 받은 카톡 사진은 따로 알려 준다`() {
        val left = shots(5, 101, null, "DCIM/칭다오/")
        val kakao = shots(2, 101, null, sorted = false).map { it.copy(received = true) }
        val later = shots(1, 140, null, sorted = false).map { it.copy(received = true) }
        val trip = Trips.find(daily + left + kakao + later).single()
        assertEquals(kakao.map { it.id }, trip.received)
        assertTrue(trip.suggested.isEmpty())
    }

    @Test fun `카메라 앨범 사진은 후보가 아니다`() {
        val left = shots(5, 101, null, "DCIM/칭다오/")
        assertTrue(Trips.find(daily + left + shots(4, 101, "중국", sorted = false)).isEmpty())
    }

    @Test fun `직접 만든 앨범을 구별한다`() {
        assertTrue(Folders.isUserAlbum("DCIM/25.2월 오사카교토/"))
        assertTrue(Folders.isUserAlbum("Pictures/한라산/"))
        for (p in listOf("DCIM/Camera/", "DCIM/", "Pictures/", "Pictures/KakaoTalk/", "Pictures/정리/일본/", "Download/"))
            assertFalse(p, Folders.isUserAlbum(p))
        assertEquals("중국 Qing Dao Shi", Folders.placeIn("Pictures/정리/중국 Qing Dao Shi/중국 Qing Dao Shi 2025-02/"))
        assertEquals(null, Folders.placeIn("Pictures/정리/2025-02/"))
    }
}
