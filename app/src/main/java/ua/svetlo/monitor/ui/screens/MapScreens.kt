package ua.svetlo.monitor.ui.screens

import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.data.Visicom
import ua.svetlo.monitor.data.Pins

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ua.svetlo.monitor.data.Building
import ua.svetlo.monitor.data.CityMap
import ua.svetlo.monitor.data.MapLine
import ua.svetlo.monitor.data.MapAssets
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.OutageType
import ua.svetlo.monitor.data.RegionStatus
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.between
import ua.svetlo.monitor.data.formatDuration
import ua.svetlo.monitor.data.formatShort
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.ui.BottomBarSpace
import ua.svetlo.monitor.ui.LocalWindow
import ua.svetlo.monitor.ui.components.Dot
import ua.svetlo.monitor.ui.components.LegendItem
import ua.svetlo.monitor.ui.components.Pill
import ua.svetlo.monitor.ui.components.PrimaryButton
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.components.SectionHeader
import ua.svetlo.monitor.ui.components.Segmented
import ua.svetlo.monitor.ui.components.color
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type
import java.time.LocalDateTime
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------------------------------------
// Карта Украины
// ---------------------------------------------------------------------------------------------

private class RegionShape(val id: String, val path: Path, val bounds: android.graphics.RectF, val region: android.graphics.Region)

@Composable
fun MapUkraineScreen(repo: OutageRepository, s: Settings, onCity: (String) -> Unit) {
    val ctx = LocalContext.current
    val map = remember { MapAssets.ukraine(ctx) }
    val shapes = remember(map) {
        map.regions.map { r ->
            val p = PathParser().parsePathString(r.pathData).toPath().apply { fillType = PathFillType.EvenOdd }
            val b = android.graphics.RectF(); p.asAndroidPath().computeBounds(b, true)
            val reg = android.graphics.Region().apply { setPath(p.asAndroidPath(), android.graphics.Region(0, 0, map.width.toInt(), map.height.toInt())) }
            RegionShape(r.id, p, b, reg)
        }.sortedBy { if (it.id == "kyiv-city") 1 else 0 }
    }
    val ver by repo.version.collectAsState()
    val statuses = remember(ver) { repo.regions().associateBy { it.id } }
    var selected by remember { mutableStateOf<String?>(s.selected.region.takeIf { r -> r in MapAssets.CityRegions } ?: "kyiv-city") }
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var noCity by remember { mutableStateOf(false) }
    val w = LocalWindow.current

    val search: @Composable () -> Unit = {
        SearchField(query, { query = it }, tr("Місто, область або адреса", "Город, область или адрес", "City, oblast or address"))
        Segmented(listOf(tr("Україна", "Украина", "Ukraine"), tr("Моє місто", "Мой город", "My city")), 0, {
            if (it == 1) MapAssets.CityRegions[s.selected.region]?.let(onCity) ?: run { noCity = true }
        }, Modifier.fillMaxWidth())
        if (noCity) SCard(Modifier.fillMaxWidth()) {
            // Раньше открывался Печерськ Києва для любой области.
            Text(tr("Мапа будинків поки є лише для Запоріжжя і Печерського району Києва. Для вашого міста додамо згодом.",
                "Карта домов пока есть только для Запорожья и Печерского района Киева. Для вашего города добавим позже.", "The building map is only available for Zaporizhzhia and Kyiv's Pechersk district so far. We will add your city later."), style = Type.small, color = Svetlo.colors.ink2)
        }
    }
    val mapCard: @Composable () -> Unit = {
        SCard(padding = PaddingValues(10.dp)) {
            UkraineCanvas(map.width, map.height, shapes, statuses, selected) { id ->
                if (id in MapAssets.CityRegions && selected == id) onCity(MapAssets.cityIdFor(id)) else selected = id
            }
            FlowRow(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LegendItem(Status.Green, tr("Ні", "Нет", "None")); LegendItem(Status.Yellow, tr("Стабіліз.", "Стабилиз.", "Stabiliz.")); LegendItem(Status.Red, tr("Аварійні", "Аварийные", "Emergency"))
                LegendItem(Status.Black, tr("Блекаут", "Блэкаут", "Blackout")); LegendItem(Status.NoData, tr("Немає даних", "Нет данных", "No data"))
            }
            Text(tr("Статус за графіками обленерго. Сірі області — поки без даних.", "Статус по графикам облэнерго. Серые области — пока без данных.", "Status from oblenergo schedules. Grey oblasts have no data yet."),
                style = Type.caption.copy(fontWeight = FontWeight.Medium), color = Svetlo.colors.muted, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
        selected?.let { id -> statuses[id]?.let { RegionCard(it, onCity = if (id in MapAssets.CityRegions) ({ onCity(MapAssets.cityIdFor(id)) }) else null) } }
    }
    val list: @Composable () -> Unit = {
        val sorted = statuses.values.filter { it.avgMinutes != null }
            .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
            .sortedByDescending { it.avgMinutes }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(tr("Регіони · без світла сьогодні", "Регионы · без света сегодня", "Oblasts · without power today"), if (showAll) tr("Згорнути", "Свернуть", "Collapse") else tr("Усі ${sorted.size}", "Все ${sorted.size}", "All ${sorted.size}")) { showAll = !showAll }
            (if (showAll || query.isNotBlank()) sorted else sorted.take(5)).forEach { r ->
                RegionRow(r) { selected = r.id }
            }
        }
    }

    if (w.twoPane) {
        Row(Modifier.fillMaxSize().padding(horizontal = w.gutter), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1.3f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { search(); mapCard() }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp)) { list() }
        }
    } else {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = w.gutter, end = w.gutter, top = 16.dp, bottom = if (w.useRail) 24.dp else BottomBarSpace + 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { search(); mapCard(); list() }
        }
    }
}

@Composable
private fun UkraineCanvas(
    mw: Float, mh: Float, shapes: List<RegionShape>, statuses: Map<String, RegionStatus>, selected: String?, onTap: (String) -> Unit,
) {
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val pulse = rememberInfiniteTransition(label = "sel").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "p")
    val c = Svetlo.colors
    val outline = c.surface
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(mw / mh)) {
        val scale = constraints.maxWidth / mw
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = tr("Мапа України: області забарвлені за поточним типом відключень", "Карта Украины: области окрашены по текущему типу отключений", "Map of Ukraine: oblasts coloured by the current outage type") }
                .pointerInput(shapes) {
                    detectTapGestures { o ->
                        val x = (o.x / scale).toInt(); val y = (o.y / scale).toInt()
                        shapes.lastOrNull { it.region.contains(x, y) }?.let { onTap(it.id) }
                    }
                },
        ) {
            withTransform({ scale(scale, scale, Offset.Zero) }) {
                shapes.forEachIndexed { i, sh ->
                    val st = statuses[sh.id]?.type ?: OutageType.NoData
                    val a = ((appear.value * shapes.size * 1.4f) - i * 0.9f).coerceIn(0f, 1f)
                    val base = st.color
                    val col = if (st == OutageType.Blackout || st == OutageType.NoData) base else base.copy(alpha = 0.88f)
                    drawPath(sh.path, col.copy(alpha = col.alpha * a))
                    drawPath(sh.path, outline, style = Stroke(width = 2.2f, join = StrokeJoin.Round))
                }
                shapes.firstOrNull { it.id == selected }?.let { sh ->
                    drawPath(sh.path, c.ink, style = Stroke(width = 4f + 3f * pulse.value, join = StrokeJoin.Round))
                    drawPath(sh.path, c.ink.copy(alpha = 0.25f * (1f - pulse.value)), style = Stroke(width = 14f * pulse.value + 4f, join = StrokeJoin.Round))
                }
            }
        }
    }
}

private val PartlyOccupied = setOf("zaporizhia", "kherson", "donetsk", "kharkiv")

@Composable
private fun RegionCard(r: RegionStatus, onCity: (() -> Unit)?) {
    val c = Svetlo.colors
    SCard(Modifier.fillMaxWidth(), radius = 20.dp, padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(r.type.color))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = Type.bodyBold, color = c.ink)
                Text(if (r.hasData) r.type.title else tr("Немає даних", "Нет данных", "No data"), style = Type.small, color = c.muted)
            }
            if (r.avgMinutes != null) Column(horizontalAlignment = Alignment.End) {
                Text(formatShort(r.avgMinutes), style = Type.number.copy(fontSize = Type.section.fontSize * 1.1f), color = c.ink)
                Text(tr("сьогодні в сер.", "сегодня в сред.", "today on average"), style = Type.caption, color = c.muted)
            }
        }
        if (!r.hasData) Text(tr("Графіки цієї області ще не підключені або сайт обленерго недоступний. Ми додаємо джерела поступово.", "Графики этой области ещё не подключены или сайт облэнерго недоступен. Мы добавляем источники постепенно.", "Schedules for this oblast are not connected yet or the oblenergo website is unavailable. We are adding sources gradually."), style = Type.small, color = c.ink2)
        if (r.id in PartlyOccupied) Text(tr("Дані лише для підконтрольної Україні території.", "Данные только для подконтрольной Украине территории.", "Data only for territory controlled by Ukraine."), style = Type.small, color = c.ink2)
        if (onCity != null) PrimaryButton(if (r.id == "zaporizhia") tr("Відкрити мапу будинків Запоріжжя", "Открыть карту домов Запорожья", "Open the Zaporizhzhia building map") else tr("Відкрити мапу будинків Києва", "Открыть карту домов Киева", "Open the Kyiv building map"), onCity, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RegionRow(r: RegionStatus, onClick: () -> Unit) {
    val c = Svetlo.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(c.surface).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(r.type.color))
        Column(Modifier.weight(1f)) {
            Text(r.name, style = Type.smallBold.copy(fontSize = Type.body.fontSize * 0.93f), color = c.ink)
            Text(r.type.title, style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted)
        }
        Text(formatShort(r.avgMinutes), style = Type.bodyBold.copy(fontFamily = ua.svetlo.monitor.ui.theme.Onest), color = c.ink)
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, elevated: Boolean = false) {
    val c = Svetlo.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp)
            .then(if (elevated) Modifier.shadow(10.dp, RoundedCornerShape(16.dp), ambientColor = Color(0x2016181D), spotColor = Color(0x2016181D)) else Modifier)
            .clip(RoundedCornerShape(16.dp)).background(c.surface)
            .then(if (!elevated) Modifier.border(1.dp, c.line, RoundedCornerShape(16.dp)) else Modifier)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.Search, null, tint = c.muted, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = Type.body, color = c.muted, maxLines = 1)
            BasicTextField(value, onChange, singleLine = true, textStyle = Type.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth()
                .semantics { contentDescription = placeholder })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Карта города: дома, окрашенные по статусу своей очереди (как на карте ЛУН)
// ---------------------------------------------------------------------------------------------

/** Сетка для быстрой отрисовки большого города: дома и линии разложены по клеткам 500×500 м. */
internal const val CELL = 500f
internal fun cellKey(cx: Int, cy: Int): Long = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)

/** queueKeys[i]: "crit" — критическая инфраструктура, "" — очередь неизвестна, иначе «6.1» или «1.2,5.1». */
internal class CityIndex(city: CityMap, private val queueKeys: Array<String>) {
    /** Линия карты: вид, путь, рамка в метрах, исходная линия (для подписей). */
    data class Line(val kind: String, val path: Path, val box: android.graphics.RectF, val line: MapLine)
    val cells = HashMap<Long, IntArray>()
    val lines: List<Line>
    init {
        val tmp = HashMap<Long, MutableList<Int>>()
        city.buildings.forEachIndexed { i, b -> tmp.getOrPut(cellKey(kotlin.math.floor(b.cx / CELL).toInt(), kotlin.math.floor(b.cy / CELL).toInt())) { mutableListOf() } += i }
        tmp.forEach { (k, v) -> cells[k] = v.toIntArray() }
        lines = city.lines.map { l ->
            val p = Path(); val n = l.points.size / 2
            var a = Float.MAX_VALUE; var b = Float.MAX_VALUE; var c = -Float.MAX_VALUE; var d = -Float.MAX_VALUE
            for (k in 0 until n) {
                val x = l.points[2 * k]; val y = l.points[2 * k + 1]
                if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
                if (x < a) a = x; if (y < b) b = y; if (x > c) c = x; if (y > d) d = y
            }
            if (l.kind == "park" || l.kind == "water") p.close()
            Line(l.kind, p, android.graphics.RectF(a, b, c, d), l)
        }
    }
    /** Пути домов клетки строим лениво, при первом показе. */
    val paths = HashMap<Long, Map<String, Path>>()
    fun pathsFor(key: Long, city: CityMap): Map<String, Path>? {
        paths[key]?.let { return it }
        val idx = cells[key] ?: return null
        val out = HashMap<String, Path>()
        idx.forEach { i ->
            val b = city.buildings[i]; val p = out.getOrPut(queueKeys[i]) { Path() }
            val n = b.points.size / 2
            for (k in 0 until n) { val x = b.points[2 * k]; val y = b.points[2 * k + 1]; if (k == 0) p.moveTo(x, y) else p.lineTo(x, y) }
            p.close()
        }
        return out.also { paths[key] = it }
    }
    fun hit(city: CityMap, x: Float, y: Float): Int? {
        val cx = kotlin.math.floor(x / CELL).toInt(); val cy = kotlin.math.floor(y / CELL).toInt()
        for (dx in -1..1) for (dy in -1..1) cells[cellKey(cx + dx, cy + dy)]?.forEach { i -> if (city.buildings[i].contains(x, y)) return i }
        return null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CityMapScreen(
    repo: OutageRepository, s: Settings, now: LocalDateTime, cityId: String?,
    onBack: () -> Unit, onArea: () -> Unit, onMyHome: (street: String, city: CityMap, queue: String?) -> Unit,
    onSetAddress: (houseKey: String, address: String?) -> Unit = { _, _ -> },
) {
    val ctx = LocalContext.current
    val cid = cityId ?: MapAssets.cityIdFor(s.selected.region)
    var mapVer by remember { mutableIntStateOf(0) }
    LaunchedEffect(cid) { if (repo.refreshMap(cid)) { MapAssets.invalidate(cid); mapVer++ } }
    val city = remember(cid, mapVer) { MapAssets.city(ctx, cid) }
    val ver by repo.version.collectAsState()
    LaunchedEffect(city.region) { repo.refreshAddresses(city.region) }
    val addrIdx = remember(ver, city.region) { repo.addresses(city.region) }
    // Адреса из Visicom для домов без адреса в OSM: только те, на которые нажимали в этот раз (хранить их нельзя).
    var visicomAddr by remember(city) { mutableStateOf(mapOf<Int, String>()) }
    var lookingUp by remember(city) { mutableStateOf<Int?>(null) }
    // Очередь каждого дома — только по точному совпадению адреса со списками облэнерго.
    val baseKeys = remember(city, addrIdx) {
        Array(city.buildings.size) { i -> val b = city.buildings[i]; if (b.critical) "crit" else addrIdx?.queuesFor(s.houseAddr[houseKey(city, b)] ?: b.address)?.joinToString(",") ?: "" }
    }
    val queueKeys = remember(baseKeys, visicomAddr) {
        if (visicomAddr.isEmpty()) baseKeys else baseKeys.copyOf().also { k ->
            visicomAddr.forEach { (i, a) -> if (k[i] == "") k[i] = addrIdx?.queuesFor(a)?.joinToString(",") ?: "" }
        }
    }
    // Адрес дома: указанный жителем важнее адреса из OpenStreetMap, а тот — адреса из Visicom.
    fun addrOf(i: Int): String? = city.buildings[i].let { b -> s.houseAddr[houseKey(city, b)] ?: b.address ?: visicomAddr[i] }
    val index = remember(city, queueKeys) { CityIndex(city, queueKeys) }
    val minute = now.withSecond(0).withNano(0)
    val keyColors = remember(ver, queueKeys, minute) {
        queueKeys.toHashSet().filter { it != "" && it != "crit" }.associateWith { k -> houseLook(repo, city.region, k.split(','), now).first }
    }
    // Мои адреса в этом городе: только их очередь мы знаем точно.
    val mine = remember(city, s.addresses, s.houseAddr) {
        s.addresses.filter { it.region == city.region && it.street.isNotBlank() }
            .mapNotNull { a -> city.buildings.indices.firstOrNull { addrOf(it).equals(a.street, ignoreCase = true) }?.let { it to a } }.toMap()
    }
    val home = remember(city, mine) {
        mine.keys.firstOrNull()?.let { city.buildings[it] } ?: city.buildings.firstOrNull { it.address == city.homeAddress }
    }
    var picked by remember { mutableStateOf<Int?>(mine.keys.firstOrNull()) }
    LaunchedEffect(picked, city) {
        val i = picked ?: return@LaunchedEffect
        val b = city.buildings[i]
        if (!Visicom.enabled || !city.hasOrigin || b.critical || addrOf(i) != null) return@LaunchedEffect
        lookingUp = i
        val a = Visicom.addressOf(city.ringLonLat(b), city.insideLonLat(b))
        if (a != null) visicomAddr = visicomAddr + (i to a)
        if (lookingUp == i) lookingUp = null
    }
    var query by remember { mutableStateOf("") }
    val w = LocalWindow.current
    val c = Svetlo.colors
    // Подложки Visicom больше нет (1.12.1): на всех тайлах стоял водяной знак, а тайлы считаются отдельно от адресов.
    // Улицы и номера домов подписываем сами (MapLabels); адреса из Visicom по-прежнему приходят в карте с сервера.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { java.io.File(ctx.cacheDir, "visicom-tiles").deleteRecursively() } } }
    val density = LocalDensity.current.density
    val neutral = if (c.dark) Color(0xFF3A3E48) else Color(0xFFD3D0C6)
    val critical = if (c.dark) Color(0xFF2A2D35) else Color(0xFFE6E3DA)

    // Камера: масштаб в пикселях на метр и центр в метрах.
    // Камера переживает догрузку свежей карты (тот же город — те же метры), но не смену города.
    val camera = remember(cid) { MapCamera(Offset(home?.cx ?: (city.minX + city.maxX) / 2, home?.cy ?: (city.minY + city.maxY) / 2)) }
    val scope = rememberCoroutineScope()
    val labels = remember(density, c.ink, c.mapBg) { MapLabels(density, c.ink, c.mapBg) }

    // Подсказки: дома на карте и адреса из списка облэнерго, даже если дома на карте нет (null вместо индекса).
    val suggestions: List<Pair<Int?, String>> = remember(query, city, addrIdx, visicomAddr) {
        if (query.length < 2) emptyList() else {
            val onMap = city.buildings.indices.filter { addrOf(it)?.contains(query.trim(), true) == true }.distinctBy { addrOf(it) }.take(5).map { it to addrOf(it)!! }
            val fromList = addrIdx?.search(query)?.filter { a -> onMap.none { addrIdx.same(it.second, a) } }?.map { a ->
                city.buildings.indices.firstOrNull { addrIdx.same(addrOf(it), a) } to a
            } ?: emptyList()
            (onMap + fromList).distinctBy { it.second }.take(6)
        }
    }
    // Адрес из списка, которого нет на карте: житель может отметить свой дом.
    var pending by remember(city) { mutableStateOf<String?>(null) }
    var placing by remember(city) { mutableStateOf(false) }
    fun place(i: Int) {
        val a = pending ?: return
        val b = city.buildings[i]
        onSetAddress(houseKey(city, b), a)
        if (city.hasOrigin) { val (lon, lat) = city.insideLonLat(b); scope.launch { Pins.submit(ctx, city.region, a, lon, lat) } }
        pending = null; placing = false; picked = i
    }

    Box(Modifier.fillMaxSize().clipToBounds().background(c.mapBg)) {
        Row(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                val wpx = constraints.maxWidth.toFloat(); val hpx = constraints.maxHeight.toFloat()
                camera.viewW = wpx; camera.viewH = hpx
                // Не даём отдалиться дальше ~12 км: иначе на экране слишком много домов.
                camera.minZoom = max(min(wpx / (city.maxX - city.minX), hpx / (city.maxY - city.minY)) * 0.9f, max(wpx, hpx) / 12000f)
                // Ближе всего — 4 dp на метр: дом 10 м шириной в полэкрана, номер дома читается.
                camera.maxZoom = MaxDpPerMeter * density
                camera.bounds = android.graphics.RectF(city.minX, city.minY, city.maxX, city.maxY)
                if (camera.zoom == 0f) camera.zoom = (min(wpx, hpx) / 650f).coerceIn(camera.minZoom, camera.maxZoom)
                val onTap by rememberUpdatedState { o: Offset ->
                    val m = camera.toWorld(o)
                    val hit = index.hit(city, m.x, m.y)
                    if (placing) { if (hit != null) place(hit) } else { picked = hit; if (hit != null) pending = null }
                }
                val drop = remember { Animatable(0f) }
                LaunchedEffect(picked) { drop.snapTo(0f); drop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
                val halo = rememberInfiniteTransition(label = "halo").animateFloat(0f, 1f, infiniteRepeatable(tween(2000)), label = "h")
                val pinColor = c.ink
                Canvas(
                    Modifier.fillMaxSize()
                        .semantics { contentDescription = tr("Мапа будинків міста", "Карта домов города", "City building map") }
                        // Ключ — сама камера: жест пишет в её состояние, а не в захваченные переменные
                        // (раньше из-за этого после догрузки карты не работал сдвиг).
                        .pointerInput(camera) { mapGestures(camera, scope) { o -> onTap(o) } },
                ) {
                    val center = camera.center
                    val z = camera.zoom
                    val left = center.x - wpx / 2f / z; val right = center.x + wpx / 2f / z
                    val top = center.y - hpx / 2f / z; val bottom = center.y + hpx / 2f / z
                    withTransform({
                        translate(wpx / 2f, hpx / 2f); scale(z, z, Offset.Zero); translate(-center.x, -center.y)
                    }) {
                        val visible = index.lines.filter { (_, _, r, _) -> r.right >= left && r.left <= right && r.bottom >= top && r.top <= bottom }
                        visible.forEach { (k, p, _, _) ->
                            when (k) { "park" -> drawPath(p, c.mapPark); "water" -> drawPath(p, c.mapWater) }
                        }
                        // Ширина дорог в метрах, но не тоньше 1,5 пикселя.
                        visible.forEach { (k, p, _, _) ->
                            val width = when (k) { "primary" -> 14f; "secondary" -> 11f; "tertiary" -> 9f; "pedestrian" -> 5f; else -> 7f }
                            if (k != "park" && k != "water") drawPath(p, c.mapRoad, style = Stroke(max(width, 1.5f / z), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        val cx0 = kotlin.math.floor(left / CELL).toInt(); val cx1 = kotlin.math.floor(right / CELL).toInt()
                        val cy0 = kotlin.math.floor(top / CELL).toInt(); val cy1 = kotlin.math.floor(bottom / CELL).toInt()
                        for (cx in cx0..cx1) for (cy in cy0..cy1) {
                            index.pathsFor(cellKey(cx, cy), city)?.forEach { (k, p) ->
                                drawPath(p, when (k) { "" -> neutral; "crit" -> critical; else -> keyColors[k] ?: neutral })
                            }
                        }
                    }
                    withTransform({
                        translate(wpx / 2f, hpx / 2f); scale(z, z, Offset.Zero); translate(-center.x, -center.y)
                    }) {
                        // Мои дома — цветом своей очереди и с обводкой.
                        mine.forEach { (i, a) ->
                            val b = city.buildings[i]
                            val p = Path().apply { val n = b.points.size / 2; for (k in 0 until n) { if (k == 0) moveTo(b.points[0], b.points[1]) else lineTo(b.points[2 * k], b.points[2 * k + 1]) }; close() }
                            drawPath(p, houseLook(repo, a.region, listOf(a.queue), now).first, )
                            drawPath(p, c.ink, style = Stroke(2.4f / z))
                        }
                        picked?.let { i ->
                            val b = city.buildings[i]
                            val p = Path().apply { val n = b.points.size / 2; for (k in 0 until n) { if (k == 0) moveTo(b.points[0], b.points[1]) else lineTo(b.points[2 * k], b.points[2 * k + 1]) }; close() }
                            drawPath(p, c.accent, style = Stroke(3.5f / z, join = StrokeJoin.Round))
                        }
                    }
                    // Подписи улиц и номера домов на нашей схеме.
                    labels.draw(this, city, index, z, left, top, right, bottom, center, wpx, hpx) { i -> addrOf(i) }
                    // Метка выбранного дома (в экранных координатах, чтобы не масштабировалась).
                    picked?.let { i ->
                        val b = city.buildings[i]
                        val sx = wpx / 2f + (b.cx - center.x) * z
                        val sy = hpx / 2f + (b.cy - center.y) * z
                        val r = 12.dp.toPx()
                        drawCircle(pinColor.copy(alpha = 0.4f * (1f - halo.value)), r * (0.6f + 1.6f * halo.value), Offset(sx, sy))
                        val lift = (1f - drop.value) * 28.dp.toPx()
                        val topY = sy - 40.dp.toPx() - lift
                        val pin = Path().apply {
                            moveTo(sx, sy - lift)
                            cubicTo(sx - 4.dp.toPx(), sy - 10.dp.toPx() - lift, sx - 16.dp.toPx(), topY + 22.dp.toPx(), sx - 16.dp.toPx(), topY + 16.dp.toPx())
                            cubicTo(sx - 16.dp.toPx(), topY + 6.dp.toPx(), sx - 8.dp.toPx(), topY, sx, topY)
                            cubicTo(sx + 8.dp.toPx(), topY, sx + 16.dp.toPx(), topY + 6.dp.toPx(), sx + 16.dp.toPx(), topY + 16.dp.toPx())
                            cubicTo(sx + 16.dp.toPx(), topY + 22.dp.toPx(), sx + 4.dp.toPx(), sy - 10.dp.toPx() - lift, sx, sy - lift)
                            close()
                        }
                        drawPath(pin, pinColor)
                        drawCircle(Status.Yellow, 6.dp.toPx(), Offset(sx, topY + 16.dp.toPx()))
                    }
                }
                // Верхние элементы управления.
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        FloatingSquare(Icons.AutoMirrored.Rounded.ArrowBack, tr("Назад до мапи України", "Назад к карте Украины", "Back to the map of Ukraine"), onBack)
                        SearchField(query, { query = it }, tr("Вулиця і будинок", "Улица и дом", "Street and house"), Modifier.weight(1f), elevated = true)
                    }
                    if (addrIdx == null && query.isEmpty()) {
                        // Нет списков облэнерго «дом → очередь» (Київ): дома серые не по ошибке — объясняем.
                        Text(tr("Місто ${city.city}: переліків будинків за чергами поки немає, кольором позначені лише ваші адреси.",
                            "Город ${city.city}: списков домов по очередям пока нет, цветом отмечены только ваши адреса.", "${city.city}: there are no house lists by queue yet, only your addresses are coloured."),
                            style = Type.caption, color = c.ink2,
                            modifier = Modifier.shadow(6.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(c.surface).padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                    AnimatedVisibility(suggestions.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(c.surface)) {
                            suggestions.forEach { (i, a) ->
                                Text(a, style = Type.bodyBold, color = c.ink, modifier = Modifier.fillMaxWidth().clickable {
                                    if (i != null) { val b = city.buildings[i]; picked = i; pending = null; camera.flyTo(scope, b.cx, b.cy, max(camera.zoom, FocusDpPerMeter * density)) }
                                    else { picked = null; pending = a; placing = false }
                                    query = ""
                                }.padding(horizontal = 16.dp, vertical = 14.dp))
                            }
                        }
                    }
                }
                // Масштаб и «мой дом».
                Column(
                    Modifier.align(Alignment.CenterEnd).padding(horizontal = 16.dp)
                        .shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(c.surface),
                ) {
                    ZoomButton(Icons.Rounded.Add, tr("Наблизити", "Приблизить", "Zoom in")) { camera.animateZoomBy(scope, 2f) }
                    Box(Modifier.width(44.dp).height(1.dp).background(c.divider))
                    ZoomButton(Icons.Rounded.Remove, tr("Віддалити", "Отдалить", "Zoom out")) { camera.animateZoomBy(scope, 0.5f) }
                    Box(Modifier.width(44.dp).height(1.dp).background(c.divider))
                    ZoomButton(Icons.Rounded.Home, tr("Мій дім", "Мой дом", "My home"), tint = c.accent) {
                        mine.keys.firstOrNull()?.let { i -> val b = city.buildings[i]; picked = i; camera.flyTo(scope, b.cx, b.cy, max(camera.zoom, FocusDpPerMeter * density)) }
                    }
                }
                if (w.twoPane) MapLegend(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 32.dp), repo.summary(city.region)?.mode)
                Text(tr("© учасники OpenStreetMap", "© участники OpenStreetMap", "© OpenStreetMap contributors"), style = Type.tiny, color = c.muted,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = if (!w.twoPane && picked != null) 8.dp else if (w.useRail) 12.dp else BottomBarSpace + 4.dp))
            }
            if (w.twoPane) {
                Column(
                    Modifier.width(if (w.shortHeight) 320.dp else 380.dp).fillMaxHeight().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pending?.let { a -> PendingPanel(a, addrIdx?.queuesFor(a), city, repo, now, placing, onPlace = { placing = true }, onCancel = { pending = null; placing = false }) }
                        ?: picked?.let { BuildingPanel(city.buildings[it], addrOf(it), s.houseAddr.containsKey(houseKey(city, city.buildings[it])), city, mine[it], queueKeys[it].takeIf { k -> k != "" && k != "crit" }?.split(','), addrIdx, repo, now, onMyHome, onArea, fromVisicom = addrOf(it) != null && addrOf(it) == visicomAddr[it], lookingUp = lookingUp == it) { a -> onSetAddress(houseKey(city, city.buildings[it]), a) } }
                        ?: Text(tr("Натисніть на будинок, щоб побачити адресу і чергу. Колір — чи є зараз світло за графіком.", "Нажмите на дом, чтобы увидеть адрес и очередь. Цвет — есть ли сейчас свет по графику.", "Tap a building to see its address and queue. The colour shows whether there is power now according to the schedule."), style = Type.body, color = c.ink2)
                }
            }
        }

        // Нижняя шторка на телефоне.
        if (!w.twoPane) {
            // imePadding: шторка поднимается над клавиатурой (окно edge-to-edge, само оно не сжимается).
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding()) {
                MapLegend(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).align(Alignment.CenterHorizontally), repo.summary(city.region)?.mode)
                AnimatedVisibility(picked != null || pending != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                    Column(
                        Modifier.fillMaxWidth().widthIn(max = 640.dp)
                            .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.75f).dp)
                            .shadow(24.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(c.surface)
                            .verticalScroll(rememberScrollState())
                            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = if (w.useRail) 20.dp else BottomBarSpace + 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.align(Alignment.CenterHorizontally).width(40.dp).height(5.dp).clip(CircleShape).background(c.line))
                        pending?.let { a -> PendingPanel(a, addrIdx?.queuesFor(a), city, repo, now, placing, onPlace = { placing = true }, onCancel = { pending = null; placing = false }) }
                        ?: picked?.let { BuildingPanel(city.buildings[it], addrOf(it), s.houseAddr.containsKey(houseKey(city, city.buildings[it])), city, mine[it], queueKeys[it].takeIf { k -> k != "" && k != "crit" }?.split(','), addrIdx, repo, now, onMyHome, onArea, fromVisicom = addrOf(it) != null && addrOf(it) == visicomAddr[it], lookingUp = lookingUp == it) { a -> onSetAddress(houseKey(city, city.buildings[it]), a) } }
                    }
                }
                if (picked == null && pending == null && !w.useRail) Box(Modifier.height(BottomBarSpace))
            }
        }
    }
}

/** Цвет и подпись дома по его подочередям: все со светом — зелёный, все без — цвет отключения, по-разному — «частично». */
@Composable
private fun PendingPanel(
    address: String, queues: List<String>?, city: CityMap, repo: OutageRepository, now: LocalDateTime, placing: Boolean,
    onPlace: () -> Unit, onCancel: () -> Unit,
) {
    val c = Svetlo.colors
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(address, style = Type.h2, color = c.ink)
            Text(when {
                queues == null -> city.city
                queues.size == 1 -> tr("Черга ${queues[0]}", "Очередь ${queues[0]}", "Queue ${queues[0]}")
                else -> tr("Під'їзди в різних чергах: ${queues.joinToString(", ")}", "Подъезды в разных очередях: ${queues.joinToString(", ")}", "Entrances in different queues: ${queues.joinToString(", ")}")
            }, style = Type.small, color = c.muted)
        }
        if (queues != null) { val (col, label) = houseLook(repo, city.region, queues, now); Pill(label, bg = c.surface2, fg = c.ink, border = null, dot = col) }
    }
    if (placing) {
        Text(tr("Натисніть на свій будинок на мапі.", "Нажмите на свой дом на карте.", "Tap your building on the map."), style = Type.bodyBold, color = c.accent)
        Text(tr("Скасувати", "Отмена", "Cancel"), style = Type.smallBold, color = c.muted, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onCancel).padding(vertical = 8.dp))
    } else {
        Text(tr("Цей будинок ще не позначений на мапі. Знайдіть його і позначте — він з'явиться і в інших.", "Этот дом ещё не отмечен на карте. Найдите его и отметьте — он появится и у других.", "This building is not marked on the map yet. Find it and mark it, and others will see it too."), style = Type.small, color = c.ink2)
        PrimaryButton(tr("Вказати мій дім на мапі", "Указать мой дом на карте", "Mark my building on the map"), onPlace, Modifier.fillMaxWidth())
    }
}

private fun houseLook(repo: OutageRepository, region: String, queues: List<String>, now: LocalDateTime): Pair<Color, String> {
    val types = queues.map { repo.queueOffNow(region, it, now) }
    return when {
        types.all { it == OutageType.NoData } -> Status.NoData to tr("Немає графіка", "Нет графика", "No schedule")
        types.all { it == OutageType.None } -> Status.Green to tr("Світло є", "Свет есть", "Power on")
        types.none { it == OutageType.None || it == OutageType.NoData } -> types.first().color to tr("Світла немає", "Света нет", "No power")
        else -> Status.Maybe to tr("Частково", "Частично", "Partly")
    }
}

@Composable
private fun BuildingPanel(
    b: Building, address: String?, userSet: Boolean, city: CityMap, mine: ua.svetlo.monitor.data.Address?, queues: List<String>?, addrIdx: ua.svetlo.monitor.data.AddressIndex?,
    repo: OutageRepository, now: LocalDateTime, onMyHome: (String, CityMap, String?) -> Unit, onArea: () -> Unit,
    fromVisicom: Boolean = false, lookingUp: Boolean = false,
    onSetAddress: (String?) -> Unit,
) {
    val c = Svetlo.colors
    var picking by remember(b) { mutableStateOf(false) }
    if (picking && addrIdx != null) {
        HouseAddressPicker(addrIdx, address, onCancel = { picking = false }) { a -> picking = false; onSetAddress(a) }
        return
    }
    val ctx = LocalContext.current
    val qs = mine?.let { listOf(it.queue) } ?: queues
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(address ?: if (lookingUp) tr("Шукаємо адресу…", "Ищем адрес…", "Looking up the address…") else tr("Адреса невідома", "Адрес неизвестен", "Address unknown"), style = Type.h2, color = c.ink)
            // Подпись Visicom на карте пока убрана (Роман решит, где её показывать); в «Ще» она осталась.
            if (false && fromVisicom) Text(Visicom.Attribution, style = Type.caption, color = c.muted, modifier = Modifier.clickable {
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Visicom.Site)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            })
            Text(
                when {
                    b.critical -> tr("Об'єкт критичної інфраструктури", "Объект критической инфраструктуры", "Critical infrastructure facility")
                    mine != null -> tr("${mine.labelName} · черга ${mine.queue}", "${mine.labelName} · очередь ${mine.queue}", "${mine.labelName} · queue ${mine.queue}")
                    qs != null && qs.size == 1 -> tr("Черга ${qs[0]}", "Очередь ${qs[0]}", "Queue ${qs[0]}")
                    qs != null -> tr("Під'їзди в різних чергах: ${qs.joinToString(", ")}", "Подъезды в разных очередях: ${qs.joinToString(", ")}", "Entrances in different queues: ${qs.joinToString(", ")}")
                    else -> city.city
                },
                style = Type.small, color = c.muted,
            )
        }
        if (qs != null) {
            val (col, label) = houseLook(repo, city.region, qs, now)
            Pill(label, bg = c.surface2, fg = c.ink, border = null, dot = col)
        }
    }
    HouseFaultNote(repo.houseFaults(city.region, address, now), now)
    if (qs != null) {
        if (qs.size == 1) {
            val st = repo.now(city.region, qs[0], now)
            val today = repo.schedule(city.region, qs[0], now.toLocalDate())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniStat(if (st.lightOn == true) tr("Вимкнуть", "Отключат", "Off") else tr("Увімкнуть", "Включат", "On"), st.nextChange?.let { tr("о ${it.hm()}", "в ${it.hm()}", "at ${it.hm()}") } ?: "—", Modifier.weight(1f))
                MiniStat(tr("Сьогодні без світла", "Сегодня без света", "No power today"), if (today.known) formatDuration(today.offMinutes.toLong()) else "—", Modifier.weight(1f), onArea)
            }
        }
        if (mine == null) {
            Text(tr("Черга — з переліків адрес ${addrIdx?.title?.substringBefore(':') ?: "обленерго"}.", "Очередь — из списков адресов ${addrIdx?.title?.substringBefore(':') ?: "облэнерго"}.", "Queue from the address lists of ${addrIdx?.title?.substringBefore(':') ?: "the oblenergo"}."), style = Type.caption, color = c.muted)
            if (address != null) PrimaryButton(tr("Це мій дім", "Это мой дом", "This is my building"), { onMyHome(address, city, qs.singleOrNull()) }, Modifier.fillMaxWidth())
            if (userSet) UserAddressNote({ picking = true }, { onSetAddress(null) })
            else if (addrIdx != null) FixAddressLink { picking = true }
        }
        return
    }
    if (b.critical) {
        Text(tr("Такі будівлі зазвичай не відключають за графіком.", "Такие здания обычно не отключают по графику.", "Such buildings are usually not switched off by schedule."), style = Type.small, color = c.ink2)
        return
    }
    Text(
        when {
            address == null && lookingUp && !ua.svetlo.monitor.BuildConfig.OWN_DATA -> tr("Шукаємо адресу цього будинку у Visicom…", "Ищем адрес этого дома в Visicom…", "Looking up this building's address in Visicom…")
            address == null && !Visicom.enabled -> tr("У відкритих картах для цього будинку немає адреси, тому чергу не показуємо.", "В открытых картах у этого дома нет адреса, поэтому очередь не показываем.", "This building has no address in open maps, so we do not show its queue.")
            address == null && !ua.svetlo.monitor.BuildConfig.OWN_DATA -> tr("Для цього будинку немає точної адреси ні у відкритих картах, ні у Visicom, тому чергу не показуємо.", "Для этого дома нет точного адреса ни в открытых картах, ни в Visicom, поэтому очередь не показываем.", "There is no exact address for this building in open maps or in Visicom, so we do not show its queue.")
            addrIdx == null -> tr("Для цього міста ще немає переліку адрес за чергами. Свою чергу можна дізнатися на сайті оператора.", "Для этого города ещё нет списка адресов по очередям. Свою очередь можно узнать на сайте оператора.", "There is no address list by queue for this city yet. You can find your queue on the operator's website.")
            else -> tr("Цієї адреси немає в переліках обленерго для населення. Свою чергу можна уточнити на сайті оператора.", "Этого адреса нет в списках облэнерго для населения. Свою очередь можно уточнить на сайте оператора.", "This address is not in the oblenergo lists for households. You can check your queue on the operator's website.")
        }, style = Type.small, color = c.ink2,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (address != null) PrimaryButton(tr("Це мій дім", "Это мой дом", "This is my building"), { onMyHome(address, city, null) }, Modifier.weight(1f))
        LookupUrls[city.region]?.let { url ->
            PrimaryButton(tr("Дізнатися чергу", "Узнать очередь", "Find out the queue"), {
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, Modifier.weight(1f), outlined = true)
        }
    }
    if (addrIdx != null) {
        if (userSet) UserAddressNote({ picking = true }, { onSetAddress(null) })
        else if (address != null) FixAddressLink { picking = true }
        else Text(tr("Знаєте адресу цього будинку? Вкажіть її", "Знаете адрес этого дома? Укажите его", "Know this building's address? Add it"), style = Type.smallBold, color = c.accent,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { picking = true }.padding(vertical = 8.dp))
    }
}

/** Житель видит у своего дома не тот номер (14 вместо 14А) — выбирает правильный из списка облэнерго. */
@Composable
private fun FixAddressLink(onClick: () -> Unit) {
    Text(tr("Адреса неправильна? Виправити", "Адрес неправильный? Исправить", "Wrong address? Fix it"), style = Type.smallBold, color = Svetlo.colors.accent,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp))
}

private fun houseKey(city: CityMap, b: Building) = "${city.id}:${b.cx.toInt()}:${b.cy.toInt()}"

@Composable
private fun UserAddressNote(onChange: () -> Unit, onRemove: () -> Unit) {
    val c = Svetlo.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Адресу вказали ви", "Адрес указали вы", "You set this address"), style = Type.caption, color = c.muted, modifier = Modifier.weight(1f))
        Text(tr("Змінити", "Изменить", "Change"), style = Type.smallBold, color = c.accent, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onChange).padding(8.dp))
        Text(tr("Прибрати", "Убрать", "Remove"), style = Type.smallBold, color = c.muted, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onRemove).padding(8.dp))
    }
}

/** Выбор адреса дома из официального списка облэнерго: улица, потом номер. Ничего вписать «от себя» нельзя. */
@Composable
internal fun HouseAddressPicker(idx: ua.svetlo.monitor.data.AddressIndex, current: String? = null, cancelLabel: String = tr("Скасувати", "Отмена", "Cancel"), onCancel: () -> Unit, onPick: (String) -> Unit) {
    val c = Svetlo.colors
    var street by remember { mutableStateOf(idx.streetOf(current)) }
    var q by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (street == null) tr("Вулиця будинку", "Улица дома", "Building's street") else street!!.second, style = Type.h2, color = c.ink, modifier = Modifier.weight(1f))
        Text(cancelLabel, style = Type.smallBold, color = c.muted, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onCancel).padding(8.dp))
    }
    val st = street
    if (st == null) {
        SearchField(q, { q = it }, if (idx.places) tr("Населений пункт і вулиця", "Населённый пункт и улица", "Town and street") else tr("Почніть вводити назву вулиці", "Начните вводить название улицы", "Start typing the street name"))
        // «хлібна 47», «вул. Хлібна, 47» — сразу готовые адреса; «хлібна» — улицы.
        val houses = remember(q) { if (q.any { it.isDigit() }) idx.search(q, limit = 6) else emptyList() }
        val found = remember(q) {
            // Номер дома из запроса убираем; остальные слова ищем в названии улицы по отдельности
            // («гута карп» → «Гута, Карпатська» в областном списке).
            idx.findStreets(q.lowercase().replace(Regex("\\d+\\s*[а-яіїєґa-z]?\\b"), " "), limit = if (idx.places) 8 else 6)
        }
        houses.forEach { a ->
            Text(a, style = Type.bodyBold, color = c.ink, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(a) }.padding(horizontal = 4.dp, vertical = 12.dp))
        }
        found.filter { houses.isEmpty() || houses.none { a -> a.startsWith(it.second) } }.forEach { s ->
            Text(s.second, style = Type.bodyBold, color = c.ink, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { street = s; q = "" }.padding(horizontal = 4.dp, vertical = 12.dp))
        }
        if (q.trim().length >= 2 && houses.isEmpty() && found.isEmpty()) {
            Text(tr("Нічого не знайдено в переліку обленерго", "Ничего не найдено в списке облэнерго", "Nothing found in the oblenergo list"), style = Type.small, color = c.ink2)
        }
        Text(tr("Вулиці — з переліку обленерго. Якщо вашої немає, будинок не входить у графіки для населення.", "Улицы — из списка облэнерго. Если вашей нет, дом не входит в графики для населения.", "Streets come from the oblenergo list. If yours is missing, the building is not in the household schedules."), style = Type.caption, color = c.muted)
    } else {
        idx.wholeStreet(st.first)?.let { qs ->
            // Улица в списке обленерго без номеров домов — в подочереди вся улица.
            Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable { onPick(st.second) }.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                Text(tr("Уся вулиця · черга ${qs.joinToString(", ")}", "Вся улица · очередь ${qs.joinToString(", ")}", "Whole street · queue ${qs.joinToString(", ")}"), style = Type.bodyBold, color = c.ink)
            }
        }
        if (idx.houses(st.first).isNotEmpty()) Text(tr("Оберіть номер будинку", "Выберите номер дома", "Choose the house number"), style = Type.small, color = c.ink2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
            idx.houses(st.first).forEach { h ->
                Box(Modifier.heightIn(min = 40.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable { onPick("${st.second}, $h") }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text(h, style = Type.bodyBold, color = c.ink)
                }
            }
        }
        Text(tr("Інша вулиця", "Другая улица", "Another street"), style = Type.smallBold, color = c.accent, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { street = null }.padding(vertical = 8.dp))
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = Svetlo.colors
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(c.surface2).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = Type.tiny, color = c.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(value, style = Type.bodyBold.copy(fontFamily = ua.svetlo.monitor.ui.theme.Onest), color = c.ink, maxLines = 1)
    }
}

/** Легенда карты домов: цвета зависят от режима области (аварийные — красный вместо жёлтого). */
@Composable
private fun MapLegend(modifier: Modifier = Modifier, mode: ua.svetlo.monitor.data.RegionMode? = null) {
    val c = Svetlo.colors
    val emergency = mode == ua.svetlo.monitor.data.RegionMode.Emergency
    val blackout = mode == ua.svetlo.monitor.data.RegionMode.Blackout
    Column(
        modifier.widthIn(max = 360.dp).shadow(6.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(c.surface)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (emergency || blackout) {
            Text(if (blackout) tr("Блекаут: графіки не діють", "Блэкаут: графики не действуют", "Blackout: schedules do not apply") else tr("Аварійні: графік може не діяти", "Аварийные: график может не действовать", "Emergency: the schedule may not apply"),
                style = Type.caption.copy(fontWeight = FontWeight.Bold), color = c.redInk, maxLines = 1)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (!blackout) LegendItem(Status.Green, tr("світло є", "свет есть", "power on"))
            LegendItem(if (emergency) Status.Red else if (blackout) Status.Black else Status.Yellow, tr("немає", "нет", "none"))
            if (!blackout) LegendItem(Status.Maybe, tr("частково", "частично", "partly"))
            LegendItem(if (c.dark) Color(0xFF3A3E48) else Color(0xFFD3D0C6), tr("невідомо", "неизвестно", "unknown"))
        }
    }
}

@Composable
private fun FilterChip(text: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val c = Svetlo.colors
    Row(
        Modifier.heightIn(min = 38.dp).shadow(if (selected) 0.dp else 4.dp, CircleShape).clip(CircleShape)
            .background(if (selected) c.inverse else c.surface).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = if (selected) c.onInverse else c.accent, modifier = Modifier.size(16.dp))
        Text(text, style = Type.smallBold.copy(fontSize = Type.body.fontSize * 0.93f), color = if (selected) c.onInverse else c.ink, maxLines = 1)
    }
}

@Composable
private fun FloatingSquare(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    val c = Svetlo.colors
    Box(
        Modifier.size(50.dp).shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(c.surface)
            .clickable(onClickLabel = desc, onClick = onClick).semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = c.ink) }
}

@Composable
private fun ZoomButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: Color = Svetlo.colors.ink, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(onClickLabel = desc, onClick = onClick).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint)
    }
}

/** Самое близкое приближение, dp экрана на метр. */
private const val MaxDpPerMeter = 4f
/** Масштаб при переходе к дому из поиска и кнопкой «мой дом»: виден дом и соседние улицы. */
private const val FocusDpPerMeter = 1.2f
