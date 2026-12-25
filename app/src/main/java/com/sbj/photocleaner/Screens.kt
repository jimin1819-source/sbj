package com.sbj.photocleaner

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
fun AppContent(vm: PhotoViewModel) {
    val lib by vm.library.collectAsState()
    when (val screen = vm.screens.last()) {
        Screen.Home -> HomeScreen(vm, lib)
        is Screen.Swipe -> SwipeScreen(vm, lib, screen.scope)
        Screen.PendingTrash -> {
            val decisions by vm.decisions.collectAsState()
            PendingScreen(vm, lib.items.filter { decisions[it.id] == true })
        }
        Screen.Exact -> GroupScreen(vm, "똑같은 사진", "내용이 완전히 같은 파일이에요. 추천 선택은 묶음마다 원본 하나만 남겨요.", lib, lib.exact)
        Screen.Similar -> GroupScreen(vm, "비슷한 사진", "5분 안에 찍은 닮은 사진이에요. 추천 선택은 즐겨찾기하거나 가장 선명한 한 장만 남겨요.", lib, lib.similar)
        Screen.Screenshots -> GridScreen(vm, "스크린샷", "오래된 캡처 화면을 골라 지워 보세요.", lib.screenshots, folderName = "스크린샷")
        Screen.Blurry -> BlurryScreen(vm, lib)
        Screen.Large -> LargeScreen(vm, lib)
        Screen.Videos -> GridScreen(
            vm, "동영상", "용량이 큰 순서예요. 길게 누르면 크게 보고 재생할 수 있어요.",
            lib.videos, folderName = "동영상", showSize = true,
        )
        Screen.Months -> AlbumList(
            vm, "날짜별 분류", "월별",
            lib.months.map { (m, items) -> AlbumEntry(m.label(), items, Scope.Month(m)) },
            listOf("월별" to lib.monthPlan()),
            "사진이 없어요",
        )
        Screen.Places -> AlbumList(
            vm, "장소별 분류", "장소별",
            lib.byPlace.map { (name, items) -> AlbumEntry(name, items, Scope.Place(name)) },
            listOf("장소만" to lib.placePlan(), "장소 + 월" to lib.placeMonthPlan(), "남은 사진" to lib.leftoverPlan()),
            "위치 정보가 있는 사진이 없어요. 카메라 설정에서 위치 태그를 켜고, 이 앱에 사진 위치 권한을 허용했는지 확인해 주세요.",
        )
        Screen.Trips -> TripList(vm, lib)
        is Screen.Trip -> TripScreen(vm, lib, screen)
        is Screen.Album -> {
            val name = when (val s = screen.scope) {
                Scope.All -> "모든 사진"
                is Scope.Month -> s.month.label()
                is Scope.Place -> s.name
            }
            val folder = (screen.scope as? Scope.Month)?.month?.toString() ?: name
            GridScreen(vm, name, null, lib.inScope(screen.scope), folderName = folder, swipeScope = screen.scope)
        }
        Screen.Trash -> TrashScreen(vm)
    }
}

private fun YearMonth.label() = "${year}년 ${monthValue}월"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(
    vm: PhotoViewModel,
    title: String,
    actions: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    IconButton(vm::back) { Icon(painterResource(R.drawable.ic_back), "뒤로") }
                },
                actions = { actions() },
            )
        },
        bottomBar = bottom,
    ) { content(Modifier.padding(it).fillMaxSize()) }
}

@Composable
private fun Empty(text: String, modifier: Modifier) {
    Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        Modifier.padding(vertical = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun List<MediaItem>.bytes() = sumOf { it.size }

// ---- 홈 ----

@Composable
fun HomeScreen(vm: PhotoViewModel, lib: Library) {
    val decisions by vm.decisions.collectAsState()
    val pending = lib.items.filter { decisions[it.id] == true }
    Scaffold { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text("사진정리", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(
                        if (lib.loaded) "사진과 동영상 ${lib.items.size}개 · ${sizeText(lib.items.bytes())}" else "사진을 불러오는 중…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            lib.progress?.let { (done, total) ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("사진 분석 중 $done / $total", style = MaterialTheme.typography.labelLarge)
                        LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth())
                        Hint("분석이 끝난 것부터 아래에 나타나요. 앱을 닫아도 다음에 이어서 해요.")
                    }
                }
            }
            if (pending.isNotEmpty()) item {
                HomeCard("버리기로 한 사진", "${pending.size}개 · ${sizeText(pending.bytes())} · 확인하고 휴지통으로", true) {
                    vm.open(Screen.PendingTrash)
                }
            }
            item {
                HomeCard("넘기면서 정리", "아직 안 본 사진 ${lib.items.count { it.id !in decisions }}개") {
                    vm.open(Screen.Swipe(Scope.All))
                }
            }
            item { Section("지울 사진 찾기") }
            item {
                val extra = lib.exact.flatMap { it.drop(1) }
                HomeCard("똑같은 사진", "${lib.exact.size}묶음 · ${sizeText(extra.bytes())} 절약 가능") { vm.open(Screen.Exact) }
            }
            item { HomeCard("비슷한 사진", "${lib.similar.size}묶음") { vm.open(Screen.Similar) } }
            item {
                HomeCard("스크린샷", "${lib.screenshots.size}개 · ${sizeText(lib.screenshots.bytes())}") { vm.open(Screen.Screenshots) }
            }
            item { HomeCard("흐린 사진", "${lib.blurry(BLUR_NORMAL).size}개") { vm.open(Screen.Blurry) } }
            item {
                val large = lib.large(LARGE_DEFAULT)
                HomeCard("큰 파일", "${large.size}개 · ${sizeText(large.bytes())}") { vm.open(Screen.Large) }
            }
            item {
                HomeCard("동영상", "${lib.videos.size}개 · ${sizeText(lib.videos.bytes())}") { vm.open(Screen.Videos) }
            }
            item { Section("폴더로 정리") }
            item { HomeCard("날짜별", "${lib.months.size}개월") { vm.open(Screen.Months) } }
            item {
                HomeCard("장소별", "위치 정보가 있는 사진 ${lib.byPlace.values.sumOf { it.size }}개") { vm.open(Screen.Places) }
            }
            item {
                HomeCard("여행 사진 찾기", "여행 앨범에서 빠진 사진을 모아 되돌려요") { vm.open(Screen.Trips) }
            }
            item { Section("되돌리기") }
            val undoCount = lib.undoPlan.values.sumOf { it.size }
            if (undoCount > 0) item {
                HomeCard("마지막 폴더 정리 되돌리기", "${undoCount}개를 원래 폴더로") { vm.moveToFolders(lib.undoPlan, undo = true) }
            }
            item { HomeCard("휴지통", "지운 사진을 복원하거나 완전히 삭제") { vm.open(Screen.Trash) } }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(
        text,
        Modifier.padding(top = 14.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun HomeCard(title: String, subtitle: String, highlight: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(
        onClick,
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(if (highlight) scheme.primaryContainer else scheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
    }
}

// ---- 넘기며 정리 ----

@Composable
fun SwipeScreen(vm: PhotoViewModel, lib: Library, scope: Scope) {
    val decisions by vm.decisions.collectAsState()
    val undo by vm.undo.collectAsState()
    val remaining = lib.inScope(scope).filter { it.id !in decisions }
    val pending = lib.items.count { decisions[it.id] == true }
    val current = remaining.firstOrNull()
    Page(
        vm, if (current == null) "넘기면서 정리" else "${remaining.size}개 남음",
        actions = { TextButton(vm::undoLast, enabled = undo.isNotEmpty()) { Text("되돌리기") } },
        bottom = {
            if (pending > 0) Button(
                { vm.open(Screen.PendingTrash) },
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            ) { Text("버리기로 한 ${pending}개 확인하기") }
        },
    ) { modifier ->
        if (current == null) {
            Empty(if (lib.loaded) "모두 확인했어요!" else "불러오는 중…", modifier)
            return@Page
        }
        Column(modifier) {
            key(current.id) {
                SwipeCard(current, Modifier.weight(1f).fillMaxWidth().padding(16.dp)) { vm.decide(current, it) }
            }
            Text(
                "${current.dateText()} · ${sizeText(current.size)}",
                Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (current.isVideo) Box(Modifier.fillMaxWidth(), Alignment.Center) { PlayButton(current) }
            Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Button(
                    { vm.decide(current, true) }, Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
                ) { Text("← 버리기") }
                Button({ vm.decide(current, false) }, Modifier.weight(1f)) { Text("보관 →") }
            }
        }
    }
}

@Composable
private fun SwipeCard(item: MediaItem, modifier: Modifier, onDecide: (Boolean) -> Unit) {
    val offset = remember { Animatable(0f) }
    val coroutine = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        val threshold = width * 0.28f
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = {
                            val x = offset.value
                            coroutine.launch {
                                if (abs(x) > threshold) {
                                    offset.animateTo(if (x < 0) -width * 1.3f else width * 1.3f)
                                    onDecide(x < 0)
                                } else offset.animateTo(0f)
                            }
                        },
                        onDragCancel = { coroutine.launch { offset.animateTo(0f) } },
                    ) { change, drag: Offset ->
                        change.consume()
                        coroutine.launch { offset.snapTo(offset.value + drag.x) }
                    }
                }
                .graphicsLayer {
                    translationX = offset.value
                    rotationZ = offset.value / width * 12f
                }
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF15191A)),
        ) {
            LargeImage(item, Modifier.fillMaxSize())
            val x = offset.value
            if (abs(x) > threshold / 3) Text(
                if (x < 0) "버리기" else "보관",
                Modifier.align(if (x < 0) Alignment.TopEnd else Alignment.TopStart).padding(20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (x < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                color = if (x < 0) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

@Composable
private fun PendingScreen(vm: PhotoViewModel, items: List<MediaItem>) {
    var preview by remember { mutableStateOf<MediaItem?>(null) }
    Page(vm, "버리기로 한 사진", bottom = {
        if (items.isNotEmpty()) ActionBar {
            Button({ vm.moveToTrash(items) }, Modifier.weight(1f)) {
                Text("${items.size}개 휴지통으로 · ${sizeText(items.bytes())}")
            }
        }
    }) { modifier ->
        if (items.isEmpty()) Empty("버리기로 한 사진이 없어요", modifier)
        else ThumbGrid(items, items.mapTo(HashSet()) { it.id }, modifier, "누르면 버리기를 취소해요. 길게 누르면 크게 보여요.",
            { null }, { vm.clearDecisions(listOf(it)) }, { preview = it })
    }
    preview?.let { PreviewDialog(it) { preview = null } }
}

// ---- 고르는 화면 ----

@Composable
private fun ActionBar(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content,
        )
    }
}

@Composable
private fun ThumbGrid(
    items: List<MediaItem>,
    selected: Set<Long>,
    modifier: Modifier,
    hint: String?,
    label: @Composable (MediaItem) -> String?,
    onToggle: (MediaItem) -> Unit,
    onPreview: (MediaItem) -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    LazyVerticalGrid(
        GridCells.Adaptive(108.dp), modifier,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (hint != null || header != null) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            Column {
                hint?.let { Hint(it) }
                header?.invoke()
            }
        }
        items(items, key = { it.id }) { item ->
            SelectableThumb(item, item.id in selected, label(item), onToggle = { onToggle(item) }, onPreview = { onPreview(item) })
        }
    }
}

@Composable
private fun GridScreen(
    vm: PhotoViewModel,
    title: String,
    hint: String?,
    items: List<MediaItem>,
    folderName: String,
    swipeScope: Scope? = null,
    showSize: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    var preview by remember { mutableStateOf<MediaItem?>(null) }
    var askFolder by remember { mutableStateOf(false) }
    val chosen = items.filter { it.id in picked }
    Page(
        vm, title,
        actions = {
            if (items.isNotEmpty()) TextButton({
                picked = if (chosen.size == items.size) emptySet() else items.mapTo(HashSet()) { it.id }
            }) { Text(if (chosen.size == items.size) "선택 해제" else "전체 선택") }
        },
        bottom = {
            if (chosen.isNotEmpty()) ActionBar {
                OutlinedButton({ askFolder = true }, Modifier.weight(1f)) { Text("폴더로 옮기기") }
                Button({ vm.moveToTrash(chosen) }, Modifier.weight(1f)) {
                    Text("${chosen.size}개 버리기 · ${sizeText(chosen.bytes())}", maxLines = 1)
                }
            }
        },
    ) { modifier ->
        ThumbGrid(
            items, picked, modifier, hint,
            { item -> if (showSize || item.isVideo) (if (item.isVideo) "▶ " else "") + sizeText(item.size) else null },
            { picked = if (it.id in picked) picked - it.id else picked + it.id },
            { preview = it },
        ) {
            header?.invoke()
            if (swipeScope != null && items.isNotEmpty()) OutlinedButton(
                { vm.open(Screen.Swipe(swipeScope)) }, Modifier.fillMaxWidth(),
            ) { Text("이 사진들 넘기면서 정리") }
            if (items.isEmpty()) Empty("해당하는 사진이 없어요", Modifier.fillMaxWidth())
        }
    }
    preview?.let { PreviewDialog(it) { preview = null } }
    if (askFolder) FolderDialog(folderName, chosen.size, { askFolder = false }) {
        askFolder = false
        vm.moveToFolders(mapOf(Folders.path(it) to chosen))
    }
}

private const val MOVE_NOTE =
    "사진 파일이 실제로 이동해요. Google 포토 등에서 카메라 폴더만 백업하고 있다면, 백업을 마친 뒤 옮기거나 새 폴더도 백업 대상으로 켜 주세요."

@Composable
private fun FolderDialog(initial: String, count: Int, onClose: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val valid = Folders.clean(name).isNotEmpty()
    AlertDialog(
        onClose,
        confirmButton = { TextButton({ onConfirm(name) }, enabled = valid) { Text("옮기기") } },
        dismissButton = { TextButton(onClose) { Text("취소") } },
        title = { Text("${count}개를 폴더로 옮기기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("폴더 이름") }, singleLine = true)
                if (valid) Text("위치: ${Folders.path(name)}")
                Text(MOVE_NOTE, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

@Composable
private fun GroupScreen(vm: PhotoViewModel, title: String, hint: String, lib: Library, groups: List<List<MediaItem>>) {
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    var preview by remember { mutableStateOf<MediaItem?>(null) }
    val chosen = groups.flatten().filter { it.id in picked }
    // 추천 선택은 즐겨찾기를 절대 고르지 않는다
    val recommended = groups.flatMap { it.drop(1) }.filter { !it.isFavorite }.mapTo(HashSet()) { it.id }
    Page(
        vm, title,
        actions = {
            if (groups.isNotEmpty()) TextButton({ picked = if (chosen.isEmpty()) recommended else emptySet() }) {
                Text(if (chosen.isEmpty()) "추천 선택" else "선택 해제")
            }
        },
        bottom = {
            if (chosen.isNotEmpty()) ActionBar {
                Button({ vm.moveToTrash(chosen) }, Modifier.weight(1f)) {
                    Text("${chosen.size}개 버리기 · ${sizeText(chosen.bytes())}")
                }
            }
        },
    ) { modifier ->
        if (groups.isEmpty()) {
            Empty(if (lib.progress != null) "분석하고 있어요…" else "해당하는 사진이 없어요", modifier)
            return@Page
        }
        LazyColumn(modifier, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Hint(hint) }
            items(groups, key = { it.first().id }) { group ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${group.first().dateText()} · ${group.size}개", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(group, key = { it.id }) { item ->
                            SelectableThumb(
                                item, item.id in picked,
                                if (item == group.first()) "추천" else if (item.isFavorite) "즐겨찾기" else null,
                                Modifier.size(136.dp),
                                { picked = if (item.id in picked) picked - item.id else picked + item.id },
                                { preview = item },
                            )
                        }
                    }
                    if (group.all { it.id in picked }) Text(
                        "이 묶음은 모두 선택했어요. 남는 사진이 없어요.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
    preview?.let { PreviewDialog(it) { preview = null } }
}

private const val BLUR_NORMAL = 80.0
private const val MB = 1_000_000L
private const val LARGE_DEFAULT = 50 * MB

@Composable
private fun <T> Chips(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (text, value) -> FilterChip(value == selected, { onSelect(value) }, { Text(text) }) }
    }
}

@Composable
private fun BlurryScreen(vm: PhotoViewModel, lib: Library) {
    var threshold by remember { mutableStateOf(BLUR_NORMAL) }
    val items = remember(lib.items, lib.analysis, threshold) { lib.blurry(threshold) }
    GridScreen(vm, "흐린 사진", "많이 흐린 순서예요. 하늘이나 벽처럼 단조로운 사진도 섞일 수 있으니 확인하고 골라 주세요.", items, folderName = "흐린 사진") {
        Chips(listOf("아주 흐린 것만" to 30.0, "보통" to BLUR_NORMAL, "넓게" to 200.0), threshold) { threshold = it }
    }
}

@Composable
private fun LargeScreen(vm: PhotoViewModel, lib: Library) {
    var min by remember { mutableStateOf(LARGE_DEFAULT) }
    GridScreen(vm, "큰 파일", "용량이 큰 순서예요.", lib.large(min), folderName = "큰 파일", showSize = true) {
        Chips(listOf("10MB 이상" to 10 * MB, "50MB 이상" to LARGE_DEFAULT, "200MB 이상" to 200 * MB), min) { min = it }
    }
}

// ---- 날짜·장소 ----

private data class AlbumEntry(val name: String, val items: List<MediaItem>, val scope: Scope)

@Composable
private fun AlbumList(
    vm: PhotoViewModel,
    title: String,
    kind: String,
    entries: List<AlbumEntry>,
    plans: List<Pair<String, Map<String, List<MediaItem>>>>,
    emptyText: String,
) {
    var confirm by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf(0) }
    val plan = plans[choice].second
    val total = plan.values.sumOf { it.size }
    val available = plans.any { it.second.isNotEmpty() }
    Page(vm, title, bottom = {
        if (available) ActionBar {
            Button({ confirm = true }, Modifier.weight(1f)) { Text("$kind 폴더로 자동 정리") }
        }
    }) { modifier ->
        if (entries.isEmpty()) {
            Empty(emptyText, modifier)
            return@Page
        }
        LazyColumn(modifier) {
            items(entries, key = { it.name }) { entry ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.open(Screen.Album(entry.scope)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Thumb(entry.items.first(), Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)))
                    Column {
                        Text(entry.name, style = MaterialTheme.typography.titleMedium)
                        Hint("${entry.items.size}개 · ${sizeText(entry.items.bytes())}")
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        { confirm = false },
        confirmButton = {
            TextButton({
                confirm = false
                vm.moveToFolders(plan)
            }, enabled = total > 0) { Text("정리 시작") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("취소") } },
        title = { Text("$kind 폴더로 자동 정리") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (plans.size > 1) Chips(plans.mapIndexed { i, p -> p.first to i }, choice) { choice = it }
                if (total == 0) Text("이미 이렇게 정리되어 있어요.")
                else {
                    Text("${Folders.ROOT} 안의 폴더 ${plan.size}개로 ${total}개를 옮겨요. 없는 폴더는 새로 만들어요.")
                    Text("예: " + plan.keys.take(3).joinToString(", ", transform = Folders::shortName))
                }
                Text("카메라 앨범과 이 앱이 자동으로 만든 폴더의 사진만 옮겨요. 직접 만든 앨범, 카톡 같은 다른 앱의 앨범, 스크린샷은 그대로 둬요.")
                Text(MOVE_NOTE, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

// ---- 여행 ----

private val tripDay = java.time.format.DateTimeFormatter.ofPattern("yyyy.M.d")
private fun Trips.Trip.period() = listOf(first, last).distinct()
    .joinToString(" ~ ") { java.time.LocalDate.ofEpochDay(it).format(tripDay) }

private fun Trips.Trip.title() = album?.trimEnd('/')?.substringAfterLast('/')
    ?: "${place ?: "여행"} ${YearMonth.from(java.time.LocalDate.ofEpochDay(first))}"

@Composable
private fun TripList(vm: PhotoViewModel, lib: Library) {
    val byId = remember(lib.items) { lib.items.associateBy { it.id } }
    Page(vm, "여행 사진 찾기") { modifier ->
        if (lib.trips.isEmpty()) {
            Empty(
                if (lib.progress != null || !lib.loaded) "사진을 분석하고 있어요…"
                else "빠진 여행 사진을 찾지 못했어요. 자동 정리한 폴더에 여행 기간의 사진이 없어요.",
                modifier,
            )
            return@Page
        }
        LazyColumn(modifier) {
            item {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    Hint("여행 기간에 찍었는데 지역별·월별 폴더로 옮겨진 사진이에요. 눌러서 확인한 뒤 앨범으로 되돌리세요.")
                }
            }
            items(lib.trips, key = { "${it.album}/${it.first}" }) { trip ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.open(Screen.Trip(trip.album, trip.first)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    byId[trip.suggested.firstOrNull() ?: trip.received.first()]?.let { Thumb(it, Modifier.size(64.dp).clip(RoundedCornerShape(10.dp))) }
                    Column {
                        Text(trip.title(), style = MaterialTheme.typography.titleMedium)
                        val found = if (trip.album != null) "빠진 사진 ${trip.suggested.size}개" else "앨범 없는 여행 · ${trip.suggested.size}개"
                        val kakao = if (trip.received.isEmpty()) "" else " · 카톡 사진 ${trip.received.size}개"
                        Hint("${trip.period()}\n$found$kakao")
                    }
                }
            }
        }
    }
}

@Composable
private fun TripScreen(vm: PhotoViewModel, lib: Library, screen: Screen.Trip) {
    val trip = lib.trips.firstOrNull { it.album == screen.album && it.first == screen.first }
    if (trip == null) {
        Page(vm, "여행 사진 찾기") { Empty("이 여행 사진은 모두 정리됐어요", it) }
        return
    }
    var withKakao by remember { mutableStateOf(trip.suggested.isEmpty()) }
    val ids = (if (withKakao) trip.ids + trip.received else trip.ids).toSet()
    val items = lib.items.filter { it.id in ids }
    // 사용자가 바꾼 것만 기억해서, 분석이 진행돼 목록이 늘어도 선택이 풀리지 않게 한다
    var toggled by remember { mutableStateOf(emptySet<Long>()) }
    var preview by remember { mutableStateOf<MediaItem?>(null) }
    var askFolder by remember { mutableStateOf(false) }
    val picked = items.map { it.id }.filterTo(HashSet()) { (it in trip.suggested) != (it in toggled) }
    val chosen = items.filter { it.id in picked }
    Page(
        vm, trip.title(),
        actions = {
            TextButton({
                val all = chosen.size == items.size
                toggled = ids.filterTo(HashSet()) { (it in trip.suggested) == all }
            }) { Text(if (chosen.size == items.size) "선택 해제" else "전체 선택") }
        },
        bottom = {
            if (chosen.isNotEmpty()) ActionBar {
                Button({
                    if (trip.album != null) vm.moveToFolders(mapOf(trip.album to chosen)) else askFolder = true
                }, Modifier.weight(1f)) {
                    Text(if (trip.album != null) "${chosen.size}개를 이 앨범으로 되돌리기" else "${chosen.size}개로 앨범 만들기")
                }
            }
        },
    ) { modifier ->
        ThumbGrid(
            items, picked, modifier,
            "${trip.period()}\n여행지에서 찍은 사진을 미리 골라 뒀어요. 여행 사진이 아니면 눌러서 빼고, 길게 누르면 크게 보여요.",
            { lib.placeOf(it) ?: if (Folders.isKakao(it.path)) "카톡" else if (it.isVideo) "▶" else null },
            { toggled = if (it.id in toggled) toggled - it.id else toggled + it.id },
            { preview = it },
        ) {
            if (trip.received.isNotEmpty()) FilterChip(
                withKakao, { withKakao = !withKakao }, { Text("이 기간에 받은 카톡 사진 ${trip.received.size}개도 보기") },
            )
        }
    }
    preview?.let { PreviewDialog(it) { preview = null } }
    if (askFolder) FolderDialog(trip.title(), chosen.size, { askFolder = false }) {
        askFolder = false
        vm.moveToFolders(mapOf(Folders.path(it) to chosen))
    }
}

// ---- 휴지통 ----

@Composable
private fun TrashScreen(vm: PhotoViewModel) {
    val items by vm.trash.collectAsState()
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    var preview by remember { mutableStateOf<MediaItem?>(null) }
    val list = items.orEmpty()
    val chosen = list.filter { it.id in picked }
    Page(
        vm, "휴지통",
        actions = {
            if (list.isNotEmpty()) TextButton({
                picked = if (chosen.size == list.size) emptySet() else list.mapTo(HashSet()) { it.id }
            }) { Text(if (chosen.size == list.size) "선택 해제" else "전체 선택") }
        },
        bottom = {
            if (chosen.isNotEmpty()) ActionBar {
                OutlinedButton({ vm.deleteForever(chosen) }, Modifier.weight(1f)) { Text("완전히 삭제") }
                Button({ vm.restore(chosen) }, Modifier.weight(1f)) { Text("${chosen.size}개 복원") }
            }
        },
    ) { modifier ->
        if (list.isEmpty()) Empty(if (items == null) "불러오는 중…" else "휴지통이 비어 있어요", modifier)
        else ThumbGrid(
            list, picked, modifier,
            "30일이 지나면 자동으로 삭제돼요. 저장 공간은 완전히 삭제해야 늘어나요.",
            { sizeText(it.size) },
            { picked = if (it.id in picked) picked - it.id else picked + it.id },
            { preview = it },
        )
    }
    preview?.let { PreviewDialog(it) { preview = null } }
}
