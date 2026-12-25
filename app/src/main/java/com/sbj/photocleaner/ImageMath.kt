package com.sbj.photocleaner

/** 안드로이드에 의존하지 않는 이미지 분석·묶기 로직. 단위 테스트 대상. */
object ImageMath {
    private const val TILES = 4

    /** 가로로 이웃한 밝기를 비교하는 64비트 지각 해시(dHash). 비슷한 사진은 비트 차이가 작다. */
    fun dHash(gray: IntArray, w: Int, h: Int): Long {
        val cells = Array(8) { row ->
            DoubleArray(9) { col ->
                val x0 = col * w / 9
                val x1 = maxOf(x0 + 1, (col + 1) * w / 9)
                val y0 = row * h / 8
                val y1 = maxOf(y0 + 1, (row + 1) * h / 8)
                var sum = 0L
                for (y in y0 until y1) for (x in x0 until x1) sum += gray[y * w + x]
                sum.toDouble() / ((x1 - x0) * (y1 - y0))
            }
        }
        var hash = 0L
        for (row in 0 until 8) for (col in 0 until 8) {
            hash = hash shl 1
            // 단색 배경의 미세한 노이즈가 비트를 만들지 않도록 1 이상 차이만 인정
            if (cells[row][col] > cells[row][col + 1] + 1) hash = hash or 1L
        }
        return hash
    }

    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * 선명도. 사진을 4x4 칸으로 나눠 칸별 라플라시안 분산을 구하고 두 번째로 큰 값을 쓴다.
     * 배경만 흐린 인물 사진은 피사체 칸이 선명하므로 흐린 사진으로 분류되지 않는다.
     */
    fun sharpness(gray: IntArray, w: Int, h: Int): Double {
        if (w < TILES * 3 || h < TILES * 3) return -1.0
        val scores = ArrayList<Double>(TILES * TILES)
        for (ty in 0 until TILES) for (tx in 0 until TILES) {
            val x0 = maxOf(1, tx * w / TILES)
            val x1 = minOf(w - 1, (tx + 1) * w / TILES)
            val y0 = maxOf(1, ty * h / TILES)
            val y1 = minOf(h - 1, (ty + 1) * h / TILES)
            var sum = 0.0
            var sq = 0.0
            var n = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val i = y * w + x
                val v = (4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w]).toDouble()
                sum += v
                sq += v * v
                n++
            }
            val mean = sum / n
            scores += sq / n - mean * mean
        }
        scores.sortDescending()
        return scores[1]
    }

    data class Shot(val id: Long, val time: Long, val hash: Long)

    /**
     * 가까운 시간에 찍은 닮은 사진끼리 묶는다. 묶음의 첫 사진과 비교하므로
     * 조금씩 다른 사진이 꼬리를 물고 한 묶음으로 커지지 않는다.
     */
    fun groupSimilar(shots: List<Shot>, windowMs: Long = 5 * 60_000L, maxDistance: Int = 10): List<List<Long>> {
        class Cluster(val lead: Shot) {
            val ids = mutableListOf(lead.id)
            var last = lead.time
        }
        val done = mutableListOf<Cluster>()
        var open = mutableListOf<Cluster>()
        // 해시 0은 밋밋한 이미지라 비교할 정보가 없다
        for (s in shots.filter { it.hash != 0L }.sortedBy { it.time }) {
            val (alive, expired) = open.partition { s.time - it.last <= windowMs }
            done += expired
            open = alive.toMutableList()
            val match = open.minByOrNull { distance(it.lead.hash, s.hash) }
                ?.takeIf { distance(it.lead.hash, s.hash) <= maxDistance }
            if (match != null) {
                match.ids += s.id
                match.last = s.time
            } else {
                open += Cluster(s)
            }
        }
        done += open
        return done.filter { it.ids.size > 1 }.sortedByDescending { it.last }.map { it.ids }
    }
}
