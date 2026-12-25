package com.sbj.photocleaner

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoDatesTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private fun name(s: String) = PhotoDates.fromName(s, seoul)?.let { Instant.ofEpochMilli(it).atZone(seoul).toLocalDateTime().toString() }

    @Test fun `파일 이름에서 날짜를 읽는다`() {
        assertEquals("2026-05-10T14:03:09", name("IMG_20260510_140309.jpg"))
        assertEquals("2026-05-10T14:03:09", name("20260510_140309(1).jpg"))
        assertEquals("2026-05-10T14:03:09", name("KakaoTalk_20260510_140309123.jpg"))
        assertEquals("2026-05-10T14:03:09", name("Screenshot_2026-05-10-14-03-09-12.png"))
        assertEquals("2026-05-10T00:00", name("IMG-20260510-WA0001.jpg"))
        assertEquals(1_700_000_000_000L, PhotoDates.fromName("1700000000000.jpg"))
    }

    @Test fun `날짜가 아닌 숫자는 무시한다`() {
        assertNull(name("IMG_1.jpg"))
        assertNull(name("20269999.jpg"))
        assertNull(name("DSC02026.jpg"))
    }

    @Test fun `EXIF 시각을 읽는다`() {
        assertEquals(Instant.parse("2026-05-10T05:00:00Z").toEpochMilli(), PhotoDates.fromExif("2026:05:10 14:00:00", seoul))
        assertNull(PhotoDates.fromExif("0000:00:00 00:00:00", seoul))
        assertNull(PhotoDates.fromExif(null))
    }
}
