package com.sbj.photocleaner

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.Files.FileColumns
import android.provider.MediaStore.MediaColumns
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class Fake(val id: Long, val name: String, val path: String, val time: Long, val file: File, val fakeSize: Long? = null)

class FakeGallery : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, args: Bundle?, s: android.os.CancellationSignal?): Cursor =
        MatrixCursor(p!!).apply {
            photos.forEach { f ->
                addRow(p.map { column ->
                    when (column) {
                        MediaColumns._ID -> f.id
                        MediaColumns.DISPLAY_NAME -> f.name
                        MediaColumns.RELATIVE_PATH -> f.path
                        MediaColumns.SIZE -> f.fakeSize ?: f.file.length()
                        MediaColumns.DATE_TAKEN -> f.time
                        MediaColumns.DATE_MODIFIED -> f.time / 1000
                        FileColumns.MEDIA_TYPE -> FileColumns.MEDIA_TYPE_IMAGE
                        MediaColumns.VOLUME_NAME -> "external_primary"
                        MediaColumns.WIDTH -> 640
                        MediaColumns.HEIGHT -> 480
                        else -> 0
                    }
                })
            }
        }
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = query(uri, p, null, null)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = uri.lastPathSegment!!.toLong()
        return ParcelFileDescriptor.open(photos.first { it.id == id }.file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "image/jpeg"
    override fun insert(uri: Uri, v: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int {
        moved[uri.lastPathSegment!!.toLong()] = v!!.getAsString(MediaColumns.RELATIVE_PATH)
        return 1
    }

    companion object {
        var photos = listOf<Fake>()
        val moved = HashMap<Long, String>()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ko-w390dp-h844dp-xhdpi")
class AppFlowTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var vm: PhotoViewModel

    private fun picture(name: String, seed: Int, shift: Int = 0, blurred: Boolean = false, gps: Boolean = false): File {
        val r = Random(seed)
        val big = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(big)
        val hue = r.nextInt(360).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, 480f, Color.HSVToColor(floatArrayOf(hue, .35f, 1f)), Color.HSVToColor(floatArrayOf(hue + 40, .6f, .5f)), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 640f, 480f, paint)
        paint.shader = null
        repeat(14) {
            paint.color = Color.HSVToColor(floatArrayOf(r.nextInt(360).toFloat(), .5f, r.nextFloat()))
            canvas.drawCircle(r.nextInt(640).toFloat() + shift, r.nextInt(480).toFloat(), 20f + r.nextInt(90), paint)
        }
        val out = if (blurred) Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(big, 16, 12, true), 640, 480, true) else big
        val file = File(ApplicationProvider.getApplicationContext<Application>().cacheDir, name)
        file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (gps) ExifInterface(file).apply { setLatLong(37.5172, 127.0473); saveAttributes() }
        return file
    }

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val base = LocalDateTime.of(2026, 5, 10, 14, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val day = 86_400_000L
        val original = picture("1.jpg", 1, gps = true)
        FakeGallery.moved.clear()
        FakeGallery.photos = listOf(
            Fake(1, "1.jpg", "DCIM/Camera/", base, original),
            Fake(2, "1 (1).jpg", "Download/", base + 40 * day, original),
            Fake(3, "3.jpg", "DCIM/Camera/", base + day, picture("3.jpg", 2)),
            Fake(4, "4.jpg", "DCIM/Camera/", base + day + 2000, picture("4.jpg", 2, shift = 4)),
            Fake(5, "5.jpg", "DCIM/Camera/", base + 2 * day, picture("5.jpg", 5, blurred = true)),
            Fake(6, "Screenshot_1.jpg", "DCIM/Screenshots/", base + 3 * day, picture("6.jpg", 6)),
            Fake(7, "7.jpg", "Pictures/정리/2026-05/", base + 4 * day, picture("7.jpg", 7), fakeSize = 80_000_000),
        )
        Robolectric.setupContentProvider(FakeGallery::class.java, "media")
        vm = PhotoViewModel(app)
        vm.refresh()
        compose.setContent { AppTheme { Surface { AppContent(vm) } } }
        compose.waitUntil(20_000) { vm.library.value.let { it.loaded && it.progress == null && it.exact.isNotEmpty() } }
    }

    private fun shot(name: String) {
        repeat(5) { compose.waitForIdle(); Thread.sleep(100) }
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun `갤러리를 분석해 묶고 분류한다`() {
        val lib = vm.library.value
        assertEquals(listOf(listOf(1L, 2L)), lib.exact.map { g -> g.map { it.id } })
        assertEquals(listOf(setOf(3L, 4L)), lib.similar.map { g -> g.map { it.id }.toSet() })
        assertEquals(listOf(5L), lib.blurry(80.0).map { it.id })
        assertEquals(listOf(6L), lib.screenshots.map { it.id })
        assertEquals(setOf(1L, 2L), lib.byPlace.values.flatten().map { it.id }.toSet())
        // 스크린샷(6)과 이미 정리한 사진(7)은 자동 정리에서 빠진다
        assertEquals(
            mapOf(Folders.path("2026-05") to setOf(1L, 3L, 4L, 5L), Folders.path("2026-06") to setOf(2L)),
            lib.monthPlan().mapValues { (_, v) -> v.map { it.id }.toSet() },
        )
    }

    @Test fun `넘기며 정리하고 되돌리며 기록이 유지된다`() {
        val first = vm.library.value.items.first()
        vm.open(Screen.Swipe(Scope.All))
        shot("swipe")
        compose.onNodeWithText("← 버리기").performClick()
        compose.waitForIdle()
        assertEquals(mapOf(first.id to true), vm.decisions.value)
        compose.onNodeWithText("되돌리기").performClick()
        compose.waitForIdle()
        assertTrue(vm.decisions.value.isEmpty())
        compose.onNodeWithText("보관 →").performClick()
        compose.onNodeWithText("← 버리기").performClick()
        compose.waitForIdle()
        shot("swipe2")
        val expected = vm.decisions.value
        assertEquals(2, expected.size)
        val again = PhotoViewModel(ApplicationProvider.getApplicationContext())
        Thread.sleep(500)
        again.refresh()
        compose.waitUntil(10_000) { again.decisions.value == expected }
    }

    @Test fun `화면을 모두 연다`() {
        shot("home")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("휴지통"))
        shot("home2")
        vm.open(Screen.Exact)
        compose.waitForIdle()
        compose.onNodeWithText("추천 선택").performClick()
        compose.onNodeWithText("1개 버리기", substring = true).assertExists()
        shot("exact")
        vm.back(); vm.open(Screen.Similar); shot("similar")
        vm.back(); vm.open(Screen.Blurry); shot("blurry")
        vm.back(); vm.open(Screen.Large); shot("large")
        vm.back(); vm.open(Screen.Screenshots); shot("screenshots")
        vm.back(); vm.open(Screen.Places); shot("places")
        vm.back(); vm.open(Screen.Trash); shot("trash")
        vm.back(); vm.open(Screen.Months); shot("months")
        compose.onNodeWithText("자동 정리", substring = true).performClick()
        compose.onNodeWithText("폴더 2개로 5개를 옮겨요", substring = true).assertExists()
    }

    @Test fun `승인하면 월별 폴더로 옮긴다`() {
        vm.moveToFolders(vm.library.value.monthPlan())
        vm.onSystemResult(true)
        compose.waitUntil(10_000) { FakeGallery.moved.size == 5 }
        assertEquals("Pictures/정리/2026-06/", FakeGallery.moved[2L])
        assertEquals("Pictures/정리/2026-05/", FakeGallery.moved[1L])
    }
}
