package com.sbj.photocleaner

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.location.Geocoder
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.floor

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val path: String,
    val size: Long,
    val takenAt: Long,
    val modified: Long,
    val width: Int,
    val height: Int,
    val isVideo: Boolean,
    val isFavorite: Boolean,
    /** 갤러리가 촬영 시각을 모르면 false. 이때 takenAt은 파일 이름이나 수정 시각에서 추정한 값이다. */
    val hasTakenAt: Boolean = true,
    /** 촬영일을 믿을 수 있는지. 수정 시각으로 대신했으면 false */
    val dateKnown: Boolean = true,
) {
    val isScreenshot: Boolean
        get() = !isVideo && listOf(path, name).any {
            it.contains("screenshot", ignoreCase = true) || it.contains("스크린샷")
        }
}

data class Analysis(
    val hash: Long = 0,
    val sharpness: Double = -1.0,
    /** 위치 권한이 있을 때 확인했는지. false면 권한을 받은 뒤 다시 읽는다. */
    val locationChecked: Boolean = false,
    val lat: Double? = null,
    val lon: Double? = null,
    val sha: String? = null,
    val imageDone: Boolean = false,
    /** 갤러리가 촬영 시각을 모를 때 사진 정보(EXIF)에서 직접 읽은 값 */
    val exifTime: Long? = null,
) {
    /** 약 2km 격자. 같은 칸은 주소를 한 번만 조회한다. */
    val cell: String?
        get() = if (lat == null || lon == null) null
        else "${floor(lat / CELL).toInt()},${floor(lon / CELL).toInt()}"

    companion object {
        const val CELL = 0.02
    }
}

class MediaRepository(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    fun load(trashed: Boolean = false): List<MediaItem> {
        val columns = arrayOf(
            MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.RELATIVE_PATH, MediaColumns.SIZE,
            MediaColumns.DATE_TAKEN, MediaColumns.DATE_MODIFIED, MediaColumns.WIDTH, MediaColumns.HEIGHT,
            MediaStore.Files.FileColumns.MEDIA_TYPE, MediaColumns.VOLUME_NAME, MediaColumns.IS_FAVORITE,
        )
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val args = Bundle().apply {
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN ($image,$video)",
            )
            if (trashed) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val out = ArrayList<MediaItem>()
        resolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, args, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val isVideo = c.getInt(8) == video
                // SD 카드 파일이 내장 메모리로 옮겨지지 않도록 실제 볼륨의 주소를 쓴다
                val volume = c.getString(9) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val modified = c.getLong(5)
                val name = c.getString(1).orEmpty()
                val taken = c.getLong(4).takeIf { it > 0 }
                out += MediaItem(
                    id = id,
                    uri = if (isVideo) MediaStore.Video.Media.getContentUri(volume, id)
                    else MediaStore.Images.Media.getContentUri(volume, id),
                    name = name,
                    path = c.getString(2).orEmpty(),
                    size = c.getLong(3),
                    takenAt = taken ?: PhotoDates.fromName(name) ?: (modified * 1000),
                    hasTakenAt = taken != null,
                    dateKnown = taken != null || PhotoDates.fromName(name) != null,
                    modified = modified,
                    width = c.getInt(6),
                    height = c.getInt(7),
                    isVideo = isVideo,
                    isFavorite = c.getInt(10) == 1,
                )
            }
        }
        return out.sortedByDescending { it.takenAt }
    }

    fun analyzeImage(item: MediaItem, canReadLocation: Boolean, previous: Analysis?): Analysis {
        var result = previous ?: Analysis()
        if (!result.imageDone) {
            result = try {
                val (gray, w, h) = grayOf(resolver.loadThumbnail(item.uri, Size(ANALYSIS_PX, ANALYSIS_PX), null))
                result.copy(
                    hash = ImageMath.dHash(gray, w, h),
                    sharpness = ImageMath.sharpness(gray, w, h),
                    imageDone = true,
                    exifTime = if (item.hasTakenAt) null else exifTime(item),
                )
            } catch (e: Exception) {
                result.copy(imageDone = true) // 깨진 파일은 매번 다시 시도하지 않는다
            }
        }
        if (canReadLocation && !result.locationChecked) {
            val latLon = try {
                resolver.openInputStream(MediaStore.setRequireOriginal(item.uri))?.use { ExifInterface(it).latLong }
            } catch (e: Exception) {
                null
            }?.takeIf { it[0] != 0.0 || it[1] != 0.0 }
            result = result.copy(locationChecked = true, lat = latLon?.get(0), lon = latLon?.get(1))
        }
        return result
    }

    private fun exifTime(item: MediaItem): Long? = try {
        resolver.openInputStream(item.uri)?.use {
            PhotoDates.fromExif(ExifInterface(it).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        }
    } catch (e: Exception) {
        null
    }

    private fun grayOf(source: Bitmap): Triple<IntArray, Int, Int> {
        val scale = ANALYSIS_PX.toDouble() / maxOf(source.width, source.height)
        val w = maxOf(1, (source.width * scale).toInt())
        val h = maxOf(1, (source.height * scale).toInt())
        val bitmap = Bitmap.createScaledBitmap(source, w, h, true)
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val p = px[i]
            px[i] = (299 * (p shr 16 and 0xff) + 587 * (p shr 8 and 0xff) + 114 * (p and 0xff)) / 1000
        }
        return Triple(px, w, h)
    }

    fun sha256(item: MediaItem): String? = try {
        resolver.openInputStream(item.uri)?.use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Exception) {
        null
    }

    /** 휴대폰의 시스템 주소 변환기를 쓴다. 실패하면 null이고 다음에 다시 시도한다. */
    @Suppress("DEPRECATION")
    fun placeName(cell: String): String? = try {
        val (y, x) = cell.split(",").map { (it.toInt() + 0.5) * Analysis.CELL }
        Geocoder(context, Locale.KOREAN).getFromLocation(y, x, 1)?.firstOrNull()?.let { a ->
            if (a.countryCode == "KR") Regions.korean(a.adminArea, a.getAddressLine(0))
            else a.countryName?.ifBlank { null } // 해외는 나라별로 묶는다
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        const val ANALYSIS_PX = 320
    }
}
