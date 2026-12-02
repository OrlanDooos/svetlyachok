package ua.svetlo.monitor.ui.screens

import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.data.MapAssets

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.OutageType
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.Slot
import ua.svetlo.monitor.data.between
import ua.svetlo.monitor.data.formatDuration
import ua.svetlo.monitor.data.formatShort
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.data.ruShort
import ua.svetlo.monitor.ui.BottomBarSpace
import ua.svetlo.monitor.ui.LocalWindow
import ua.svetlo.monitor.ui.components.BackHeader
import ua.svetlo.monitor.ui.components.DayBar
import ua.svetlo.monitor.ui.components.Dot
import ua.svetlo.monitor.ui.components.LegendItem
import ua.svetlo.monitor.ui.components.EarlyLegendItem
import ua.svetlo.monitor.ui.components.Pill
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.components.SectionHeader
import ua.svetlo.monitor.ui.components.Segmented
import ua.svetlo.monitor.ui.components.SquareButton
import ua.svetlo.monitor.ui.components.ToggleRow
import ua.svetlo.monitor.ui.components.color
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type
import java.time.LocalDateTime

/** Общий каркас экрана: прокрутка, отступы по размеру окна, ограничение ширины, место под нижнюю панель. */
@Composable
fun ScreenColumn(maxWidth: androidx.compose.ui.unit.Dp = 720.dp, content: @Composable ColumnScope.() -> Unit) {
    val w = LocalWindow.current
    // imePadding: окно edge-to-edge не сжимается под клавиатуру, поэтому без отступа поля ввода внизу экрана
    // («Підпис», «Вулиця і будинок» в «Мої адреси») оказывались под клавиатурой.
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
            .padding(start = w.gutter + 4.dp, end = w.gutter + 4.dp, top = 16.dp, bottom = if (w.useRail) 24.dp else BottomBarSpace + 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = maxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

/** Элемент появляется снизу с небольшой задержкой (как .rise в дизайне). */
@Composable
fun Rise(delay: Int = 0, content: @Composable () -> Unit) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(500, delayMillis = delay, easing = FastOutSlowInEasing)) }
    Box(Modifier.graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 16.dp.toPx() }) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleScreen(repo: OutageRepository, s: Settings, now: LocalDateTime, onRefresh: () -> Unit = {}, onWindows: () -> Unit, onRemind: (Boolean) -> Unit, onDetail: (Int) -> Unit = {}, onFeedback: () -> Unit = {}) {
    // Открыли график — сразу проверяем, нет ли нового (сама проверка не чаще раза в минуту).
    LaunchedEffect(Unit) { onRefresh() }
    var queue by remember(s.selected.queue) { mutableStateOf(s.selected.queue) }
    val c = Svetlo.colors
    val w = LocalWindow.current
    val region = s.selected.region
    val ver by repo.version.collectAsState()
    val days = remember(ver, queue, region, now.toLocalDate()) { (0..1).map { repo.schedule(region, queue, now.toLocalDate().plusDays(it.toLong())) } }
    val mode = remember(ver, region) { repo.summary(region)?.mode }
    val queueList = remember(ver, region) { repo.queues(region) }
    val today = days.first()
    val offColor = ua.svetlo.monitor.ui.components.offColorFor(mode)
    val nowSlot = now.hour * 2 + now.minute / 30

    val weekCard: @Composable () -> Unit = {
        Rise {
            SCard(Modifier.fillMaxWidth()) {
                SectionHeader(tr("Сьогодні і завтра", "Сегодня и завтра", "Today and tomorrow"), tr("Детально по годинах", "Подробно по часам", "Hour by hour")) { onDetail(0) }
                days.forEachIndexed { i, d ->
                    Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onDetail(i) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (i == 0) tr("Сьогодні", "Сегодня", "Today") else tr("Завтра", "Завтра", "Tomorrow"),
                            style = Type.caption.copy(fontWeight = if (i == 0) FontWeight.ExtraBold else FontWeight.SemiBold),
                            color = if (i == 0) c.ink else c.muted, modifier = Modifier.width(60.dp))
                        if (!d.known) Box(Modifier.weight(1f).height(if (w.widthClass == ua.svetlo.monitor.ui.WidthClass.Compact) 20.dp else 26.dp).clip(RoundedCornerShape(3.dp)).background(c.divider), contentAlignment = Alignment.Center) {
                            Text(if (i == 0) tr("графіка ще немає", "графика ещё нет", "no schedule yet") else tr("з'явиться ввечері", "появится вечером", "comes in the evening"), style = Type.caption, color = c.muted)
                        } else Box(Modifier.weight(1f).graphicsLayer { alpha = if (d.forecast) 0.75f else 1f }) {
                            DayBar(d.slots, height = if (w.widthClass == ua.svetlo.monitor.ui.WidthClass.Compact) 20.dp else 26.dp, forecast = d.forecast, gap = 1.dp, radius = 3.dp, offColor = offColor,
                                nowFraction = if (i == 0) (now.hour * 60 + now.minute) / 1440f else null)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    ua.svetlo.monitor.ui.components.ScheduleLegend(offColor, early = true)
                }
                Text(tr("Графік на завтра обленерго зазвичай публікує ввечері, ближче до 23:00. Ми перевіряємо кожні 10 хвилин і повідомимо, щойно він з'явиться.", "График на завтра облэнерго обычно публикует вечером, ближе к 23:00. Мы проверяем каждые 10 минут и сообщим, как только он появится.", "The oblenergo usually publishes tomorrow's schedule in the evening, around 23:00. We check every 10 minutes and will let you know as soon as it appears."), style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted)
            }
        }
    }
    val todayList: @Composable () -> Unit = {
        Rise(80) {
            SCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                val windows = (today.windows(Slot.Off).map { it to false } + today.windows(Slot.Maybe).map { it to true }).sortedBy { it.first.first }
                if (!today.known) Text(tr("Графік на сьогодні ще не опубліковано", "График на сегодня ещё не опубликован", "Today's schedule has not been published yet"), style = Type.body, color = c.ink2, modifier = Modifier.padding(vertical = 12.dp))
                else if (windows.isEmpty()) Text(tr("Сьогодні відключень немає", "Сегодня отключений нет", "No outages today"), style = Type.body, color = c.ink2, modifier = Modifier.padding(vertical = 12.dp))
                windows.forEachIndexed { i, (r, maybe) ->
                    val start = now.toLocalDate().atStartOfDay().plusMinutes(r.first * 30L)
                    val end = now.toLocalDate().atStartOfDay().plusMinutes((r.last + 1) * 30L)
                    val past = r.last < nowSlot
                    val active = nowSlot in r
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.width(6.dp).height(36.dp).clip(CircleShape).background(if (maybe) ua.svetlo.monitor.ui.components.maybeColorFor(offColor) else offColor))
                        Column(Modifier.weight(1f)) {
                            Text("${start.hm()} – ${end.hm()}", style = Type.bodyBold.copy(fontFamily = ua.svetlo.monitor.ui.theme.Onest, fontWeight = FontWeight.SemiBold), color = c.ink)
                            val note = when {
                                past -> if (maybe) tr("Можливе відключення · минуло", "Возможное отключение · прошло", "Possible outage · over") else tr("Минуло · ${formatDuration((r.last - r.first + 1) * 30L)}", "Прошло · ${formatDuration((r.last - r.first + 1) * 30L)}", "Over · ${formatDuration((r.last - r.first + 1) * 30L)}")
                                active -> tr("Триває зараз · увімкнуть о ${end.hm()}", "Идёт сейчас · включат в ${end.hm()}", "In progress · back on at ${end.hm()}")
                                maybe -> tr("Можливе відключення", "Возможное отключение", "Possible outage")
                                else -> tr("Через ${formatDuration(between(now, start))}", "Через ${formatDuration(between(now, start))}", "In ${formatDuration(between(now, start))}")
                            }
                            val earlyOn = !maybe && !past && r.last < 47 && today.slots.getOrElse(r.last + 1) { Slot.On } == Slot.On
                            Text(note, style = if (!past) Type.smallBold else Type.small, color = if (!past) c.yellowInk else c.muted)
                            if (earlyOn) Text(tr("Можуть дати раніше: з ${end.minusMinutes(30).hm()}", "Могут дать раньше: с ${end.minusMinutes(30).hm()}", "May come back earlier: from ${end.minusMinutes(30).hm()}"), style = Type.caption, color = c.greenInk)
                        }
                        if (!past && queue == s.selected.queue && s.remindMinutes > 0 && mode != ua.svetlo.monitor.data.RegionMode.Blackout) Pill(tr("за ${s.remindMinutes} хв", "за ${s.remindMinutes} мин", "${s.remindMinutes} min before"), bg = c.accentSoft, fg = c.accent, border = null, icon = Icons.Rounded.NotificationsActive)
                    }
                    if (i < windows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
                }
            }
        }
    }
    val remind: @Composable () -> Unit = {
        Rise(160) {
            SCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                ToggleRow(tr("Нагадувати перед відключенням", "Напоминать перед отключением", "Remind before an outage"),
                    if (s.remindMinutes > 0) tr("За ${s.remindMinutes} хв до початку · для всіх адрес", "За ${s.remindMinutes} мин до начала · для всех адресов", "${s.remindMinutes} min before start · for all addresses") else tr("Вимкнено", "Выключено", "Off"), s.remindMinutes > 0, onRemind)
            }
        }
        if (ua.svetlo.monitor.data.Feedback.enabled) {
            Text(tr("Графік не збігається з тим, що відбувається у вас? Напишіть нам", "График не совпадает с тем, что происходит у вас? Напишите нам", "Schedule doesn't match what is happening at your place? Write to us"),
                style = Type.smallBold, color = c.accent,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onFeedback).padding(vertical = 10.dp, horizontal = 4.dp))
        }
    }
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Графік", "График", "Schedule"), style = Type.h1, color = c.ink, modifier = Modifier.weight(1f))
            Pill(if (queue == s.selected.queue) "${s.selected.labelName} · ${s.selected.queue}" else tr("Черга $queue", "Очередь $queue", "Queue $queue"), border = c.line, style = Type.smallBold.copy(fontSize = Type.body.fontSize * 0.93f))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(queueList) { q ->
                val on = q == queue
                Box(
                    Modifier.heightIn(min = 40.dp).widthIn(min = 52.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) c.inverse else c.surface).then(if (on) Modifier else Modifier.border(1.dp, c.line, RoundedCornerShape(12.dp)))
                        .clickable { queue = q }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center,
                ) { Text(q, style = Type.bodyBold.copy(fontSize = Type.body.fontSize * 0.93f), color = if (on) c.onInverse else c.ink) }
            }
        }
        if (mode == ua.svetlo.monitor.data.RegionMode.Emergency || mode == ua.svetlo.monitor.data.RegionMode.Blackout) {
            Pill(if (mode == ua.svetlo.monitor.data.RegionMode.Blackout) tr("Зараз графіки не діють: блекаут", "Сейчас графики не действуют: блэкаут", "Schedules do not apply now: blackout") else tr("Аварійні відключення: графік може не діяти", "Аварийные отключения: график может не действовать", "Emergency outages: the schedule may not apply"), bg = c.redSoft, fg = c.redInk, border = null, dot = Status.Red, blink = true)
        }
    }
    if (w.twoPane) {
        Row(Modifier.fillMaxSize().padding(horizontal = w.gutter), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1.4f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { header(); weekCard() }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { todayList(); ChoresEntryCard(repo, s, now, onWindows); remind() }
        }
    } else {
        ScreenColumn { header(); weekCard(); todayList(); ChoresEntryCard(repo, s, now, onWindows); remind() }
    }
}

@Composable
fun AreaScreen(repo: OutageRepository, s: Settings, onBack: () -> Unit) {
    val ver by repo.version.collectAsState()
    val a0 = remember(ver, s.selected) { repo.area(s.selected.region, s.selected.queue) }
    val c = Svetlo.colors
    if (a0 == null) {
        ScreenColumn {
            BackHeader(s.selected.cityName, tr("Статистика області", "Статистика области", "Oblast statistics"), onBack)
            SCard(Modifier.fillMaxWidth()) { Text(tr("Для цієї області ще немає даних. Статистика з'явиться, щойно ми почнемо збирати графіки.", "Для этой области ещё нет данных. Статистика появится, как только мы начнём собирать графики.", "No data for this oblast yet. Statistics will appear as soon as we start collecting schedules."), style = Type.body, color = c.ink2) }
        }
        return
    }
    val a = a0
    val w = LocalWindow.current

    val head: @Composable () -> Unit = {
        BackHeader(a.title, a.city, onBack)
        SCard(Modifier.fillMaxWidth()) {
            val soft = when (a.type) { OutageType.Emergency -> c.redSoft; OutageType.Blackout -> c.blackSoft; OutageType.None -> c.greenSoft; else -> c.yellowSoft }
            val ink = when (a.type) { OutageType.Emergency -> c.redInk; OutageType.Blackout -> c.ink; OutageType.None -> c.greenInk; else -> c.yellowInk }
            Pill(tr("Зараз: ${a.type.title.lowercase()}", "Сейчас: ${a.type.title.lowercase()}", "Now: ${a.type.title.lowercase()}"), bg = soft, fg = ink, border = null, dot = a.type.color, blink = a.type == OutageType.Emergency)
            Text(formatDuration(a.avgMinutes.toLong()), style = Type.bigNumber, color = c.ink)
            Text(tr("в середньому без світла на день за ${a.days.size} дн. (усі черги області)", "в среднем без света в день за ${a.days.size} дн. (все очереди области)", "average time without power per day over ${a.days.size} d (all queues of the oblast)"), style = Type.body, color = c.ink2)
        }
    }
    val chart: @Composable () -> Unit = {
        SCard(Modifier.fillMaxWidth()) {
            Text(tr("Години без світла за ${a.days.size} дн.", "Часы без света за ${a.days.size} дн.", "Hours without power over ${a.days.size} d"), style = Type.section, color = c.ink)
            Text(tr("У середньому по всіх чергах області, за графіками", "В среднем по всем очередям области, по графикам", "Average over all queues of the oblast, by schedules"), style = Type.caption, color = c.muted)
            val grow = remember { Animatable(0f) }
            LaunchedEffect(Unit) { grow.snapTo(0f); grow.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
            val maxMin = a.days.maxOf { it.first + it.second + it.third }.coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                a.days.forEachIndexed { i, d ->
                    val k = ((grow.value * 1.4f) - i * 0.06f).coerceIn(0f, 1f)
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.Bottom)) {
                        listOf(d.third to Status.Black, d.second to Status.Red, d.first to Status.Yellow).forEach { (m, col) ->
                            if (m > 0) Box(Modifier.fillMaxWidth().height(100.dp * (m.toFloat() / maxMin) * k).clip(RoundedCornerShape(6.dp)).background(col))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                a.dayLabels.forEachIndexed { i, l -> Text(l, style = Type.caption, color = if (i == a.dayLabels.lastIndex) c.ink else c.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
            }
        }
    }
    val queues: @Composable () -> Unit = {
        SCard(Modifier.fillMaxWidth()) {
            SectionHeader(tr("Черги області", "Очереди области", "Oblast queues"), tr("зараз", "сейчас", "now"))
            a.queueOff.entries.chunked(6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (q, t) ->
                        val (bg, fg) = when (t) {
                            OutageType.None -> c.greenSoft to c.greenInk
                            OutageType.NoData -> c.track to c.muted
                            OutageType.Stabilization -> Status.Yellow to c.ink
                            else -> t.color to androidx.compose.ui.graphics.Color.White
                        }
                        Box(Modifier.weight(1f).heightIn(min = 34.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) {
                            Text(q, style = Type.caption.copy(fontWeight = FontWeight.ExtraBold), color = fg)
                        }
                    }
                    repeat(6 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (w.twoPane) {
        Row(Modifier.fillMaxSize().padding(horizontal = w.gutter), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { head(); chart() }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { Box(Modifier.height(56.dp)); queues() }
        }
    } else ScreenColumn { head(); chart(); queues() }
}
