package com.sbj.photocleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionsTest {
    @Test fun `도와 광역시로 묶는다`() {
        assertEquals("경기도", Regions.korean("경기도", null))
        assertEquals("서울", Regions.korean("서울특별시", null))
        assertEquals("강원도", Regions.korean("강원특별자치도", null))
        assertEquals("전라북도", Regions.korean("전북특별자치도", null))
        assertEquals("경상남도", Regions.korean("경상남도", null))
        assertEquals("제주도", Regions.korean("제주특별자치도", null))
    }

    @Test fun `행정구역이 비면 전체 주소에서 찾는다`() {
        assertEquals("경기도", Regions.korean(null, "대한민국 경기도 광주시 오포읍"))
        assertEquals("광주", Regions.korean(null, "대한민국 광주광역시 서구"))
    }

    @Test fun `자동 폴더만 다시 정리한다`() {
        val places = setOf("경기도", "일본 오사카시")
        fun ok(folder: String) = Folders.canAutoMove(folder, Folders.path("경기도"), places)
        assertTrue(ok("DCIM/Camera/"))
        assertTrue(ok("Pictures/정리/2026-05/"))
        assertTrue(ok("Pictures/정리/경기도 수원시/"))
        assertTrue(ok("Pictures/정리/일본 오사카시/"))
        assertFalse(ok("Pictures/정리/경기도/"))
        assertFalse(ok("Pictures/정리/제주 여행/"))
        assertFalse(ok("Pictures/정리/우리 가족/"))
        assertFalse(ok("Android/media/com.app/"))
    }
}
