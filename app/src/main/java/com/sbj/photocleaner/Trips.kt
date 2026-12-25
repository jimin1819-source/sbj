package com.sbj.photocleaner

/** 날짜와 장소로 여행을 찾는다. 안드로이드에 의존하지 않아 단위 테스트한다. */
object Trips {
    /**
     * @param day 촬영일(1970-01-01부터의 날 수)
     * @param album 사용자가 직접 만든 앨범의 경로. 그 밖의 폴더면 null
     * @param sorted 이 앱이 자동으로 만든 폴더에 있는지
     * @param received 카톡으로 받은 사진인지. 받은 날짜라서 참고로만 쓴다
     */
    data class Photo(
        val id: Long, val day: Long, val place: String?, val album: String?, val sorted: Boolean, val received: Boolean = false,
    )

    /**
     * @param album 돌려보낼 기존 앨범. 앨범이 없는 여행이면 null
     * @param ids 여행 기간에 찍혔지만 앨범 밖에 있는 사진
     * @param suggested 그중 평소 사는 지역이 아닌 곳에서 찍어 먼저 골라 둘 사진
     * @param received 여행 기간에 카톡으로 받은 사진
     */
    data class Trip(
        val album: String?,
        val place: String?,
        val first: Long,
        val last: Long,
        val ids: List<Long>,
        val suggested: Set<Long>,
        val received: List<Long> = emptyList(),
    )

    private const val MAX_DAYS = 30
    private const val GAP = 2

    /** 사진을 찍은 날이 가장 많은 지역을 사는 곳으로 본다. */
    fun home(photos: List<Photo>): String? = photos.filter { it.place != null }
        .groupBy { it.place }.maxByOrNull { (_, list) -> list.distinctBy { it.day }.size }?.key

    fun find(photos: List<Photo>): List<Trip> {
        val home = home(photos)
        val sorted = photos.filter { it.sorted }.sortedBy { it.day }
        val away = sorted.filter { it.place != null && it.place != home }

        val known = photos.filter { it.album != null }.groupBy { it.album!! }.mapNotNull { (album, list) ->
            val main = clusters(list.sortedBy { it.day }).maxBy { it.size }
            // 여러 해에 걸친 앨범(사람 이름 등)은 여행이 아니다
            if (main.size < 3 || main.size < list.size * 0.6 || main.last().day - main.first().day >= MAX_DAYS) return@mapNotNull null
            trip(album, main.first().day, main.last().day, sorted, away, home)
        }
        val rest = away.filter { p -> known.none { p.day in it.first..it.last } }
        val unknown = clusters(rest)
            .filter { it.size >= 10 && it.last().day > it.first().day && it.last().day - it.first().day < MAX_DAYS }
            .map { trip(null, it.first().day, it.last().day, sorted, away, home) }
        val received = photos.filter { it.received }
        return (known + unknown)
            .map { t -> t.copy(received = received.filter { it.day in t.first..t.last }.map { it.id }) }
            .filter { it.suggested.isNotEmpty() || it.received.isNotEmpty() }
            .sortedByDescending { it.first }
    }

    private fun trip(album: String?, start: Long, end: Long, sorted: List<Photo>, away: List<Photo>, home: String?): Trip {
        var first = start
        var last = end
        // 앨범에 일부 날짜만 남아 있어도 이어지는 날의 여행지 사진까지 기간을 넓힌다
        while (last - first < MAX_DAYS) {
            val next = away.filter { it.day == first - 1 || it.day == last + 1 }
            if (next.isEmpty()) break
            first = minOf(first, next.minOf { it.day })
            last = maxOf(last, next.maxOf { it.day })
        }
        val inside = sorted.filter { it.day in first..last }
        val chosen = inside.filter { it.place != null && it.place != home }
        val place = chosen.groupingBy { it.place }.eachCount().maxByOrNull { it.value }?.key
        return Trip(album, place, first, last, inside.map { it.id }, chosen.mapTo(HashSet()) { it.id })
    }

    private fun clusters(photos: List<Photo>): List<List<Photo>> {
        val out = mutableListOf<MutableList<Photo>>()
        for (p in photos) {
            val current = out.lastOrNull()
            if (current != null && p.day - current.last().day <= GAP) current += p else out += mutableListOf(p)
        }
        return out
    }
}
