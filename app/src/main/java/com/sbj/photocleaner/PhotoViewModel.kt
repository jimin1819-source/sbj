package com.sbj.photocleaner

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data class Swipe(val scope: Scope) : Screen
    data object PendingTrash : Screen
    data object Exact : Screen
    data object Similar : Screen
    data object Screenshots : Screen
    data object Blurry : Screen
    data object Large : Screen
    data object Videos : Screen
    data object Months : Screen
    data object Places : Screen
    data object Trips : Screen
    data class Trip(val album: String?, val first: Long) : Screen
    data class Album(val scope: Scope) : Screen
    data object Trash : Screen
}

sealed interface Scope {
    data object All : Scope
    data class Month(val month: YearMonth) : Scope
    data class Place(val name: String) : Scope
}

data class Library(
    val loaded: Boolean = false,
    val items: List<MediaItem> = emptyList(),
    val analysis: Map<Long, Analysis> = emptyMap(),
    /** 묶음마다 첫 번째가 남길 사진으로 추천하는 것 */
    val exact: List<List<MediaItem>> = emptyList(),
    val similar: List<List<MediaItem>> = emptyList(),
    val places: Map<String, String> = emptyMap(),
    val oldPlaces: Set<String> = emptySet(),
    /** 마지막 폴더 정리 기록: 사진 번호 → (원래 폴더, 옮긴 폴더) */
    val moves: Map<Long, Pair<String, String>> = emptyMap(),
    /** 분석 중이면 (끝난 수, 전체 수) */
    val progress: Pair<Int, Int>? = null,
) {
    val months: Map<YearMonth, List<MediaItem>> by lazy {
        items.groupBy { YearMonth.from(Instant.ofEpochMilli(it.takenAt).atZone(ZoneId.systemDefault())) }
    }
    val byPlace: Map<String, List<MediaItem>> by lazy {
        items.mapNotNull { item -> placeOf(item)?.let { it to item } }
            .groupBy({ it.first }, { it.second })
            .toList().sortedByDescending { it.second.size }.toMap()
    }
    val screenshots by lazy { items.filter { it.isScreenshot } }
    val videos by lazy { items.filter { it.isVideo }.sortedByDescending { it.size } }

    fun placeOf(item: MediaItem): String? =
        analysis[item.id]?.cell?.let { places[it] ?: UNKNOWN_PLACE }

    fun blurry(threshold: Double): List<MediaItem> = items
        .filter { !it.isVideo && !it.isScreenshot }
        .mapNotNull { item -> analysis[item.id]?.sharpness?.takeIf { it in 0.0..threshold }?.let { item to it } }
        .sortedBy { it.second }.map { it.first }

    fun large(minBytes: Long): List<MediaItem> = items.filter { it.size >= minBytes }.sortedByDescending { it.size }

    fun inScope(scope: Scope): List<MediaItem> = when (scope) {
        Scope.All -> items
        is Scope.Month -> months[scope.month].orEmpty()
        is Scope.Place -> byPlace[scope.name].orEmpty()
    }

    /** 자동 정리 계획: 폴더 경로 → 옮길 사진 */
    fun monthPlan(): Map<String, List<MediaItem>> =
        plan(months.mapKeys { Folders.path(it.key.toString()) })

    fun placePlan(): Map<String, List<MediaItem>> =
        plan((byPlace - UNKNOWN_PLACE).mapKeys { Folders.path(it.key) })

    fun placeMonthPlan(): Map<String, List<MediaItem>> = plan(
        months.toSortedMap(reverseOrder()).flatMap { (month, list) ->
            list.mapNotNull { item ->
                placeOf(item)?.takeIf { it != UNKNOWN_PLACE }?.let { Folders.placeMonth(it, month.toString()) to item }
            }
        }.groupBy({ it.first }, { it.second }),
    )

    /** 카메라 폴더 등에 남은 것 중 지역을 알 수 없는 사진과 동영상 */
    fun leftoverPlan(): Map<String, List<MediaItem>> = plan(
        items.filter { item ->
            Folders.isGeneral(item.path) &&
                (item.isVideo || analysis[item.id]?.let { it.locationChecked && it.cell == null } == true)
        }.groupBy { item ->
            if (item.isVideo) Folders.path("동영상")
            else Folders.path("위치 없음 ${Instant.ofEpochMilli(item.takenAt).atZone(ZoneId.systemDefault()).year}")
        },
    )

    private val placeNames by lazy { (byPlace.keys + oldPlaces + UNKNOWN_PLACE).mapTo(HashSet(), Folders::clean) }

    val trips: List<Trips.Trip> by lazy {
        Trips.find(
            items.filter { it.dateKnown && !it.isScreenshot }.map { item ->
                val sorted = Folders.isAuto(item.path, placeNames)
                Trips.Photo(
                    id = item.id,
                    day = Instant.ofEpochMilli(item.takenAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay(),
                    // 지역 이름을 아직 못 찾았으면 옮겨진 폴더 이름으로 대신한다
                    place = placeOf(item)?.takeIf { it != UNKNOWN_PLACE } ?: if (sorted) Folders.placeIn(item.path) else null,
                    album = item.path.takeIf(Folders::isUserAlbum),
                    sorted = sorted,
                    received = Folders.isKakao(item.path),
                )
            },
        )
    }

    /** 마지막 정리를 되돌릴 계획. 그 뒤에 다른 곳으로 옮긴 사진은 건드리지 않는다. */
    val undoPlan: Map<String, List<MediaItem>> by lazy {
        items.filter { moves[it.id]?.second == it.path }.groupBy { moves.getValue(it.id).first }
    }

    private fun plan(groups: Map<String, List<MediaItem>>): Map<String, List<MediaItem>> {
        return groups.mapValues { (path, list) ->
            list.filter { !it.isScreenshot && Folders.canAutoMove(it.path, path, placeNames) }
        }.filterValues { it.isNotEmpty() }
    }

    companion object {
        const val UNKNOWN_PLACE = "이름을 찾지 못한 장소"
    }
}

object Folders {
    const val ROOT = "Pictures/정리"

    /** 폴더 이름에 쓸 수 없는 문자를 바꾼다. 점으로 시작하면 갤러리에서 숨겨지므로 앞의 점도 뗀다. */
    fun clean(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').trim().take(60)

    fun path(name: String): String = "$ROOT/${clean(name).ifEmpty { "기타" }}/"

    /** 갤러리는 맨 안쪽 폴더 이름만 보여 주므로 도 이름을 한 번 더 붙여 서로 구별되게 한다. */
    fun placeMonth(place: String, month: String): String = clean(place).let { "$ROOT/$it/$it $month/" }

    /** 앨범으로 나누지 않은 사진이 쌓이는 기본 폴더 */
    fun isGeneral(path: String): Boolean = path in setOf("DCIM/Camera/", "DCIM/", "Pictures/")

    // 다른 앱이 저절로 만드는 앨범
    private val appAlbums = setOf(
        "camera", "screenshots", "kakaotalk", "kakaostory", "snow", "naver", "naver mybox", "instagram", "facebook",
        "band", "daumcafe", "cymera2", "chatgpt", "samsung notes", "screen recordings", "videocaptures", "whatsapp", "line", "wechat", "weixin",
    )

    fun isKakao(path: String): Boolean = path.startsWith("Pictures/KakaoTalk/")

    /** 갤러리에서 직접 만든 앨범. 갤러리는 DCIM이나 Pictures 바로 아래에 폴더를 만든다. */
    fun isUserAlbum(path: String): Boolean {
        val parts = path.trimEnd('/').split("/")
        return parts.size == 2 && parts[0] in setOf("DCIM", "Pictures") && !path.startsWith("$ROOT/") && parts[1].lowercase() !in appAlbums
    }

    /** 자동으로 만든 폴더 이름에 든 지역. 월별 폴더면 null */
    fun placeIn(path: String): String? =
        shortName(path).split("/")[0].takeIf { !month.matches(it) && it != clean(Library.UNKNOWN_PLACE) }

    fun shortName(path: String): String = path.removePrefix("$ROOT/").trimEnd('/')

    private val month = Regex("""\d{4}-\d{2}""")

    /**
     * 카메라 기본 폴더와 이 앱이 자동으로 만든 폴더의 사진만 옮긴다.
     * 갤러리에서 직접 만든 앨범(DCIM/칭다오 등)과 다른 앱의 폴더는 절대 건드리지 않는다.
     */
    fun canAutoMove(path: String, target: String, placeNames: Set<String>): Boolean {
        if (path == target) return false
        return isGeneral(path) || isAuto(path, placeNames)
    }

    fun isAuto(path: String, placeNames: Set<String>): Boolean {
        if (!path.startsWith("$ROOT/")) return false
        val parts = shortName(path).split("/")
        val folder = parts[0]
        // 폴더 안의 폴더는 "경기도/경기도 2026-05"처럼 자동으로 만든 모양일 때만 자동 폴더로 본다
        val nested = parts.size == 2 && parts[1].startsWith("$folder ") && month.matches(parts[1].removePrefix("$folder "))
        if (parts.size > 1 && !nested) return false
        // 이전 버전이 만든 "경기도 수원시" 같은 폴더도 자동 폴더로 본다
        val oldPlace = folder.split(" ").let { it.size == 2 && Regions.province(it[0]) != null && it[1].last() in "시군구" }
        return month.matches(folder) || folder in placeNames || oldPlace
    }
}

class PhotoViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = MediaRepository(app)
    private val store = Store(app)

    val library = MutableStateFlow(Library())
    val decisions = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    val trash = MutableStateFlow<List<MediaItem>?>(null)
    val screens = mutableStateListOf<Screen>(Screen.Home)
    private val undoStack = MutableStateFlow<List<MediaItem>>(emptyList())
    val undo get() = undoStack

    private val intentChannel = Channel<IntentSender>(Channel.BUFFERED)
    val systemRequests = intentChannel.receiveAsFlow()
    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private var refreshJob: Job? = null
    private var placeJob: Job? = null

    fun open(screen: Screen) {
        screens += screen
        if (screen == Screen.Trash) loadTrash()
        if (screen == Screen.Places || screen == Screen.Trips) resolvePlaces()
    }

    fun back() {
        if (screens.size > 1) screens.removeAt(screens.lastIndex)
    }

    // ---- 불러오기와 분석 ----

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch(Dispatchers.Default) {
            val items = repository.load()
            val byId = items.associateBy { it.id }
            val results = ConcurrentHashMap(store.loadAnalysis(byId))
            val saved = store.loadDecisions(byId)
            ensureActive()
            decisions.value = saved
            library.update { it.copy(places = store.loadPlaces(), oldPlaces = store.loadOldPlaces(), moves = store.loadMoves()) }
            publish(items, results, null)

            val canLocate = getApplication<Application>()
                .checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
            val todo = items.filter { item ->
                val a = results[item.id]
                !item.isVideo && (a == null || !a.imageDone || (canLocate && !a.locationChecked))
            }
            analyze(items, todo, results) { item ->
                repository.analyzeImage(item, canLocate, results[item.id])
            }
            // 크기가 같은 파일끼리만 내용을 끝까지 비교한다
            val sameSize = items.filter { it.size > 0 }.groupBy { it.size }.values
                .filter { it.size > 1 }.flatten().filter { results[it.id]?.sha == null }
            analyze(items, sameSize, results) { item ->
                (results[item.id] ?: Analysis()).copy(sha = repository.sha256(item))
            }
            publish(items, results, null)
        }
    }

    private suspend fun analyze(
        items: List<MediaItem>,
        todo: List<MediaItem>,
        results: ConcurrentHashMap<Long, Analysis>,
        work: (MediaItem) -> Analysis,
    ) {
        if (todo.isEmpty()) return
        val next = AtomicInteger()
        val done = AtomicInteger()
        coroutineScope {
            val reporter = launch {
                while (isActive) {
                    publish(items, results, done.get() to todo.size)
                    delay(2000)
                }
            }
            val workers = List(4) {
                launch(Dispatchers.IO) {
                    while (true) {
                        ensureActive()
                        val item = todo.getOrNull(next.getAndIncrement()) ?: break
                        val result = work(item)
                        results[item.id] = result
                        store.saveAnalysis(item, result)
                        done.incrementAndGet()
                    }
                }
            }
            workers.forEach { it.join() }
            reporter.cancel()
        }
    }

    private suspend fun publish(found: List<MediaItem>, results: Map<Long, Analysis>, progress: Pair<Int, Int>?) =
        withContext(Dispatchers.Default) {
            val analysis = HashMap(results)
            val items = found.map { item -> analysis[item.id]?.exifTime?.let { item.copy(takenAt = it, dateKnown = true) } ?: item }
                .sortedByDescending { it.takenAt }
            val exact = exactGroups(items, analysis)
            val similar = similarGroups(items, analysis, exact)
            ensureActive()
            library.update { it.copy(loaded = true, items = items, analysis = analysis, exact = exact, similar = similar, progress = progress) }
        }

    private fun exactGroups(items: List<MediaItem>, analysis: Map<Long, Analysis>): List<List<MediaItem>> = items
        .filter { analysis[it.id]?.sha != null }
        .groupBy { analysis.getValue(it.id).sha }.values
        .filter { it.size > 1 }
        .map { group ->
            // 즐겨찾기, 카메라 폴더, 먼저 저장된 순으로 원본을 고른다
            group.sortedWith(
                compareByDescending<MediaItem> { it.isFavorite }
                    .thenByDescending { it.path.startsWith("DCIM/Camera") }
                    .thenBy { it.modified },
            )
        }

    private fun similarGroups(
        items: List<MediaItem>,
        analysis: Map<Long, Analysis>,
        exact: List<List<MediaItem>>,
    ): List<List<MediaItem>> {
        val copies = exact.flatMap { it.drop(1) }.mapTo(HashSet()) { it.id }
        val byId = items.associateBy { it.id }
        val shots = items.filter { !it.isVideo && !it.isScreenshot && it.id !in copies }
            .mapNotNull { item -> analysis[item.id]?.let { ImageMath.Shot(item.id, item.takenAt, it.hash) } }
        return ImageMath.groupSimilar(shots).map { ids ->
            ids.map { byId.getValue(it) }.sortedWith(
                compareByDescending<MediaItem> { it.isFavorite }
                    .thenByDescending { analysis[it.id]?.sharpness ?: -1.0 }
                    .thenByDescending { it.size },
            )
        }
    }

    private fun resolvePlaces() {
        if (placeJob?.isActive == true) return
        placeJob = viewModelScope.launch(Dispatchers.IO) {
            val lib = library.value
            val cells = lib.analysis.values.mapNotNull { it.cell }.groupingBy { it }.eachCount()
                .filterKeys { it !in lib.places }.toList().sortedByDescending { it.second }
            var failures = 0
            for ((cell, _) in cells) {
                ensureActive()
                val name = repository.placeName(cell)
                if (name == null) {
                    if (++failures >= 5) break // 오프라인이면 계속 기다리지 않는다
                    continue
                }
                failures = 0
                store.savePlace(cell, name)
                library.update { it.copy(places = it.places + (cell to name)) }
            }
        }
    }

    // ---- 넘기며 정리 ----

    fun decide(item: MediaItem, toTrash: Boolean) {
        decisions.update { it + (item.id to toTrash) }
        undoStack.update { it + item }
        viewModelScope.launch(Dispatchers.IO) { store.saveDecision(item, toTrash) }
    }

    fun undoLast() {
        val item = undoStack.value.lastOrNull() ?: return
        undoStack.update { it.dropLast(1) }
        clearDecisions(listOf(item))
    }

    fun clearDecisions(items: List<MediaItem>) {
        decisions.update { it - items.map { i -> i.id }.toSet() }
        viewModelScope.launch(Dispatchers.IO) { items.forEach { store.saveDecision(it, null) } }
    }

    // ---- 시스템 확인 창이 필요한 작업 ----

    private sealed interface Kind {
        data object Trash : Kind
        data object Restore : Kind
        data object Delete : Kind
        /** 사진 번호 → 옮길 폴더. 없는 폴더는 시스템이 만든다. */
        data class Move(val folders: Map<Long, String>, val undo: Boolean) : Kind
    }

    private class Work(val kind: Kind, val chunks: List<List<MediaItem>>) {
        val batch = System.currentTimeMillis()
        var index = 0
        var succeeded = 0
        var failed = 0
    }

    private var work: Work? = null

    fun moveToTrash(items: List<MediaItem>) = start(Kind.Trash, items)
    fun restore(items: List<MediaItem>) = start(Kind.Restore, items)
    fun deleteForever(items: List<MediaItem>) = start(Kind.Delete, items)
    fun moveToFolders(plan: Map<String, List<MediaItem>>, undo: Boolean = false) {
        val folders = HashMap<Long, String>()
        val todo = ArrayList<MediaItem>()
        for ((path, items) in plan) {
            for (item in items) if (item.path != path) {
                folders[item.id] = path
                todo += item
            }
        }
        if (todo.isEmpty()) messageChannel.trySend("이미 모두 정리되어 있어요") else start(Kind.Move(folders, undo), todo)
    }

    private fun start(kind: Kind, items: List<MediaItem>) {
        if (items.isEmpty() || work != null) return
        // 한 번에 너무 많이 보내면 시스템 한도를 넘으므로 나눠서 요청한다
        work = Work(kind, items.chunked(500))
        requestNext()
    }

    private fun requestNext() {
        val w = work ?: return
        val uris: List<Uri> = w.chunks[w.index].map { it.uri }
        val resolver = getApplication<Application>().contentResolver
        try {
            val pending = when (w.kind) {
                Kind.Trash -> MediaStore.createTrashRequest(resolver, uris, true)
                Kind.Restore -> MediaStore.createTrashRequest(resolver, uris, false)
                Kind.Delete -> MediaStore.createDeleteRequest(resolver, uris)
                is Kind.Move -> MediaStore.createWriteRequest(resolver, uris)
            }
            intentChannel.trySend(pending.intentSender)
        } catch (e: Exception) {
            messageChannel.trySend("요청을 처리하지 못했어요. 다시 시도해 주세요")
            finish(w)
        }
    }

    fun onSystemResult(approved: Boolean) {
        val w = work ?: return refresh()
        if (!approved) return finish(w)
        val chunk = w.chunks[w.index]
        viewModelScope.launch {
            if (w.kind is Kind.Move) {
                val ok = withContext(Dispatchers.IO) { chunk.count { move(it, w.kind.folders.getValue(it.id), w.kind.undo, w.batch) } }
                w.succeeded += ok
                w.failed += chunk.size - ok
            } else {
                w.succeeded += chunk.size
                if (w.kind == Kind.Trash) {
                    val ids = chunk.mapTo(HashSet()) { it.id }
                    clearDecisions(chunk)
                    undoStack.update { list -> list.filter { it.id !in ids } }
                }
            }
            w.index++
            if (w.index < w.chunks.size) requestNext() else finish(w)
        }
    }

    private fun move(item: MediaItem, folder: String, undo: Boolean, batch: Long): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, folder) }
        val ok = getApplication<Application>().contentResolver.update(item.uri, values, null, null) > 0
        if (ok) if (undo) store.clearMove(item.id) else store.saveMove(item.id, item.path, folder, batch)
        ok
    } catch (e: Exception) {
        false
    }

    private fun finish(w: Work) {
        work = null
        if (w.succeeded > 0) {
            val n = w.succeeded
            messageChannel.trySend(
                when (w.kind) {
                    Kind.Trash -> "${n}개를 휴지통으로 옮겼어요. 30일 안에 되돌릴 수 있어요"
                    Kind.Restore -> "${n}개를 되돌렸어요"
                    Kind.Delete -> "${n}개를 완전히 삭제했어요"
                    is Kind.Move -> if (w.kind.undo) "${n}개를 원래 폴더로 되돌렸어요" else "${n}개를 폴더로 옮겼어요"
                },
            )
        }
        if (w.failed > 0) messageChannel.trySend("${w.failed}개는 옮기지 못했어요")
        refresh()
        if (trash.value != null) loadTrash()
    }

    private fun loadTrash() {
        viewModelScope.launch(Dispatchers.IO) { trash.value = repository.load(trashed = true) }
    }

    override fun onCleared() = store.close()
}
