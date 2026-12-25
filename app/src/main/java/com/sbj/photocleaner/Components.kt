package com.sbj.photocleaner

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.CancellationSignal
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

private val thumbs = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6 / 1024).toInt()) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
}
private val thumbDispatcher = Dispatchers.IO.limitedParallelism(6)

private val dateFormat = DateTimeFormatter.ofPattern("yyyy년 M월 d일 HH:mm", Locale.KOREAN)

fun MediaItem.dateText(): String =
    Instant.ofEpochMilli(takenAt).atZone(ZoneId.systemDefault()).format(dateFormat)

@Composable
fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
fun Thumb(item: MediaItem, modifier: Modifier = Modifier) {
    val resolver = LocalContext.current.contentResolver
    val key = "${item.id}/${item.modified}"
    val bitmap by produceState(thumbs.get(key), key) {
        value = thumbs.get(key)
        if (value != null) return@produceState
        val signal = CancellationSignal()
        try {
            value = withContext(thumbDispatcher) {
                resolver.loadThumbnail(item.uri, Size(320, 320), signal)
            }.also { thumbs.put(key, it) }
        } catch (e: CancellationException) {
            signal.cancel()
            throw e
        } catch (e: Exception) {
            // 미리보기를 만들 수 없는 파일은 빈 칸으로 둔다
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        bitmap?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** 화면 크기에 맞춰 줄여 읽은 큰 이미지. 동영상은 대표 장면을 보여 준다. */
@Composable
fun LargeImage(item: MediaItem, modifier: Modifier = Modifier) {
    val resolver = LocalContext.current.contentResolver
    var failed by remember(item.id) { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, item.id) {
        value = null
        try {
            value = runInterruptible(Dispatchers.IO) {
                if (item.isVideo) resolver.loadThumbnail(item.uri, Size(1080, 1080), null)
                else ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, item.uri)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > MAX_PX) decoder.setTargetSize(
                        maxOf(1, info.size.width * MAX_PX / longest),
                        maxOf(1, info.size.height * MAX_PX / longest),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val b = bitmap
        when {
            b != null -> Image(b.asImageBitmap(), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            failed -> Text("미리보기를 표시할 수 없는 파일이에요", color = Color.White)
            else -> CircularProgressIndicator()
        }
    }
}

private const val MAX_PX = 2048

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SelectableThumb(
    item: MediaItem,
    selected: Boolean,
    label: String?,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .then(if (selected) Modifier.border(3.dp, accent, shape) else Modifier)
            .combinedClickable(onLongClickLabel = "크게 보기", onLongClick = onPreview, onClick = onToggle)
            .semantics {
                this.selected = selected
                contentDescription = "${item.dateText()} ${if (item.isVideo) "동영상" else "사진"}"
            },
    ) {
        Thumb(item, Modifier.fillMaxSize())
        if (selected) Box(Modifier.fillMaxSize().background(accent.copy(alpha = 0.3f)))
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape)
                .background(if (selected) accent else Color.Black.copy(alpha = 0.35f))
                .border(1.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = Color.White)
        }
        if (label != null) {
            Text(
                label,
                Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
fun PreviewDialog(item: MediaItem, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            LargeImage(
                item,
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + pan
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            Column(
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (item.isVideo) PlayButton(item)
                Text(
                    "${item.dateText()} · ${sizeText(item.size)}\n${item.path}${item.name}",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClose, Modifier.align(Alignment.TopEnd).safeDrawingPadding()) {
                Text("닫기", color = Color.White)
            }
        }
    }
}

@Composable
fun PlayButton(item: MediaItem) {
    val context = LocalContext.current
    Button(onClick = {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(intent) }
    }) { Text("동영상 재생") }
}
