package com.sbj.photocleaner

import com.sbj.photocleaner.ImageMath.Shot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageMathTest {
    private val w = 320
    private val h = 240

    /** 무작위 사각형으로 만든 장면 */
    private fun scene(seed: Int): IntArray {
        val r = Random(seed)
        val px = IntArray(w * h) { 128 }
        repeat(60) {
            val x0 = r.nextInt(w); val y0 = r.nextInt(h)
            val c = r.nextInt(256)
            for (y in y0 until minOf(h, y0 + 60)) for (x in x0 until minOf(w, x0 + 80)) px[y * w + x] = c
        }
        return px
    }

    private fun blur(src: IntArray, radius: Int, passes: Int = 3): IntArray {
        var a = src
        repeat(passes) {
            val b = IntArray(a.size)
            for (y in 0 until h) for (x in 0 until w) {
                var s = 0; var n = 0
                for (dy in -radius..radius) for (dx in -radius..radius) {
                    val yy = y + dy; val xx = x + dx
                    if (yy in 0 until h && xx in 0 until w) { s += a[yy * w + xx]; n++ }
                }
                b[y * w + x] = s / n
            }
            a = b
        }
        return a
    }

    @Test fun `밝기만 달라진 사진은 비슷하고 다른 장면은 다르다`() {
        val a = scene(1)
        val brighter = IntArray(a.size) { minOf(255, a[it] + 8) }
        val hash = ImageMath.dHash(a, w, h)
        assertTrue(ImageMath.distance(hash, ImageMath.dHash(brighter, w, h)) <= 5)
        for (s in 2..12) assertTrue(ImageMath.distance(hash, ImageMath.dHash(scene(s), w, h)) > 10)
    }

    @Test fun `흐린 사진은 기준보다 낮고 배경만 흐린 사진은 걸리지 않는다`() {
        val sharp = scene(3)
        val blurred = blur(sharp, 5)
        assertTrue(ImageMath.sharpness(sharp, w, h) > 200)
        assertTrue(ImageMath.sharpness(blurred, w, h) < 80)
        val portrait = IntArray(sharp.size) { i ->
            val x = i % w; val y = i / w
            if (x in w / 4 until 3 * w / 4 && y in h / 4 until 3 * h / 4) sharp[i] else blurred[i]
        }
        assertTrue(ImageMath.sharpness(portrait, w, h) > 200)
    }

    @Test fun `가까운 시간의 닮은 사진만 묶는다`() {
        val hash = 0x0F0F_1234_5678_9ABCL
        val groups = ImageMath.groupSimilar(
            listOf(
                Shot(1, 0, hash), Shot(2, 1000, hash xor 0b111), Shot(3, 2000, hash.inv()),
                Shot(4, 3_600_000, hash), Shot(5, 100, 0), Shot(6, 200, 0),
            ),
        )
        assertEquals(listOf(listOf(1L, 2L)), groups)
    }

    @Test fun `조금씩 변하는 사진이 꼬리를 물고 묶이지 않는다`() {
        val shots = (0 until 8).map { Shot(it.toLong(), it * 1000L, (1L shl (it * 6 + 1)) - 1) }
        assertTrue(ImageMath.groupSimilar(shots).all { it.size <= 3 })
    }

    @Test fun `폴더 이름에서 쓸 수 없는 문자를 바꾼다`() {
        assertEquals("Pictures/정리/2025-03/", Folders.path("2025-03"))
        assertEquals("Pictures/정리/_a_b/", Folders.path("../a/b".removePrefix("..")))
        assertEquals("_etc", Folders.clean("../etc"))
        assertEquals("Pictures/정리/기타/", Folders.path(" .. "))
    }
}
