package com.sbj.photocleaner

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId

/** 갤러리가 촬영 시각을 모르는 사진(옮겨 온 사진, 메신저로 받은 사진)의 날짜를 찾는다. */
object PhotoDates {
    // IMG_20260510_140000, KakaoTalk_20260510_140000123, Screenshot_2026-05-10-14-00-00
    private val inName = Regex("""(?<!\d)(20\d\d)[-_.]?(\d\d)[-_.]?(\d\d)(?:[-_. ]*(\d\d)[-_.]?(\d\d)[-_.]?(\d\d))?""")
    private val epochMillis = Regex("""^(1\d{12})(?!\d)""")
    private val exif = Regex("""(\d{4}):(\d\d):(\d\d) (\d\d):(\d\d):(\d\d)""")

    fun fromName(name: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        epochMillis.find(name)?.let { return it.groupValues[1].toLong() }
        return inName.findAll(name).firstNotNullOfOrNull { toMillis(it, zone) }
    }

    fun fromExif(value: String?, zone: ZoneId = ZoneId.systemDefault()): Long? =
        value?.let { exif.find(it) }?.let { toMillis(it, zone) }

    private fun toMillis(match: MatchResult, zone: ZoneId): Long? = try {
        val n = match.groupValues.drop(1).map { it.toIntOrNull() ?: 0 }
        LocalDateTime.of(n[0], n[1], n[2], n[3], n[4], n[5]).atZone(zone).toInstant().toEpochMilli().takeIf { it > 0 }
    } catch (e: DateTimeException) {
        null // 20269999 같은 숫자는 날짜가 아니다
    }
}
