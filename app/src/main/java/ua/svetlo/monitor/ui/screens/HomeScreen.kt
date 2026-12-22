package ua.svetlo.monitor.ui.screens

import ua.svetlo.monitor.data.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.svetlo.monitor.data.FaultKind
import ua.svetlo.monitor.data.HouseFault
import ua.svetlo.monitor.data.NowState
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.OutageType
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.between
import ua.svetlo.monitor.data.current
import ua.svetlo.monitor.data.formatDuration
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.data.now
import ua.svetlo.monitor.data.ruDayMonth
import ua.svetlo.monitor.data.ruLong
import ua.svetlo.monitor.data.scheduledOnAfter
import ua.svetlo.monitor.data.upcoming
import ua.svetlo.monitor.ui.BottomBarSpace
import ua.svetlo.monitor.ui.LocalWindow
import ua.svetlo.monitor.ui.components.BackupSourcesCard
import ua.svetlo.monitor.ui.components.DayBar
import ua.svetlo.monitor.ui.components.Dot
import ua.svetlo.monitor.ui.components.HourLabels
import ua.svetlo.monitor.ui.components.LegendItem
import ua.svetlo.monitor.ui.components.EarlyLegendItem
import ua.svetlo.monitor.ui.components.Pill
import ua.svetlo.monitor.ui.components.PrimaryButton
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.components.SectionHeader
import ua.svetlo.monitor.ui.components.SquareButton
import ua.svetlo.monitor.ui.components.StatTile
import ua.svetlo.monitor.ui.components.StatusOrb
import ua.svetlo.monitor.ui.theme.LocalLargeText
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type
import java.time.LocalDateTime

@Composable
fun HomeScreen(
    repo: OutageRepository,
    s: Settings,
    now: LocalDateTime,
    onAddresses: () -> Unit,
    onSchedule: () -> Unit,
    onArea: () -> Unit,
    onDetail: () -> Unit = onSchedule,
    onSources: () -> Unit,
    onNotif: () -> Unit,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit = {},
) {
    LaunchedEffect(Unit) { onRefresh() }
    val addr = s.selected
    // plan — только график очереди; state — с учётом аварии или ремонта именно в этом доме.
    val plan = repo.now(addr.region, addr.queue, now)
    val state = repo.now(addr, now)
    val faults = repo.houseFaults(addr.region, addr.street, now)
    val upcoming = faults?.upcoming(now)
    val faultThen = state.fault?.to?.takeIf { it.isAfter(now) }?.let { repo.scheduledOnAfter(addr, it) }
    val today = repo.schedule(addr.region, addr.queue, now.toLocalDate())
    val tomorrow = repo.schedule(addr.region, addr.queue, now.toLocalDate().plusDays(1))
    val supported = repo.summary(addr.region) != null
    val offColor = ua.svetlo.monitor.ui.components.offColorFor(repo.summary(addr.region)?.mode)
    // Данные устарели (сборщик или сайт облэнерго не отвечает), графика нет или он неофициальный:
    // тогда раскрываем запасные официальные источники.
    val stale = state.updatedAt?.let { java.time.Duration.between(it, java.time.OffsetDateTime.now()).toMinutes() > 45 } ?: true
    val backupProblem = stale || repo.summary(addr.region)?.ok == false || state.sourceNote != null ||
        (plan.lightOn == null && !plan.regionOnly && !plan.schedulesSuspended)
    if (LocalLargeText.current) {
        LargeHome(s, state, now, faultThen, upcoming, onAddresses, onSchedule, onDetail, backup = { BackupSourcesCard(addr.region, backupProblem) })
        return
    }
    val w = LocalWindow.current
    val header: @Composable () -> Unit = {
        HomeHeader(s, now, onAddresses, onNotif)
        AddressChips(s, onSelect)
        StatusChips(s, plan, onRefresh)
        ua.svetlo.monitor.ui.components.UpdateBanner()
        if (s.remindMinutes > 0 || s.notifyPowerBack) ua.svetlo.monitor.ui.components.ReliabilityCard()
    }
    val status: @Composable () -> Unit = { 
        StatusCard(state, now, supported, s.selected.queue, faultThen)
        upcoming?.let { UpcomingRepairCard(it, now) }
    }
    val todayCard: @Composable () -> Unit = {
        SCard(onClick = onDetail) {
            SectionHeader(tr("Сьогодні за графіком", "Сегодня по графику", "Today's schedule"), tr("Детально", "Подробно", "Details"), onDetail)
            val frac = (now.hour * 60 + now.minute) / 1440f
            if (plan.schedulesSuspended) {
                Text(tr("Діють аварійні відключення: графік може не діяти, світло можуть вимкнути й поза ним.", "Действуют аварийные отключения: график может не действовать, свет могут выключить и вне его.", "Emergency outages are in effect: the schedule may not apply, power may be cut outside it."), style = Type.small, color = Svetlo.colors.redInk)
            }
            if (!today.known) {
                Text(tr("Графік на сьогодні ще не опубліковано.", "График на сегодня ещё не опубликован.", "Today's schedule has not been published yet."), style = Type.small, color = Svetlo.colors.ink2)
            }
            DayBar(today.slots, nowFraction = frac, override = if ((plan.schedulesSuspended && plan.lightOn == null) || !today.known) Svetlo.colors.track else null, offColor = offColor)
            HourLabels()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ua.svetlo.monitor.ui.components.ScheduleLegend(offColor, early = today.known && !(plan.schedulesSuspended && plan.lightOn == null) && ua.svetlo.monitor.data.earlyOnSlots(today.slots).isNotEmpty())
            }
        }
    }
    val stats: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(tr("Без світла сьогодні", "Без света сегодня", "Without power today"), formatDuration(today.offMinutes.toLong()),
                if (today.maybeMinutes > 0) tr("+ ${formatDuration(today.maybeMinutes.toLong())} можливо", "+ ${formatDuration(today.maybeMinutes.toLong())} возможно", "+ ${formatDuration(today.maybeMinutes.toLong())} possible") else null, modifier = Modifier.weight(1f))
            if (tomorrow.known && !tomorrow.forecast) {
                StatTile(tr("Завтра без світла", "Завтра без света", "Without power tomorrow"), formatDuration(tomorrow.offMinutes.toLong()),
                    if (tomorrow.maybeMinutes > 0) tr("+ ${formatDuration(tomorrow.maybeMinutes.toLong())} можливо", "+ ${formatDuration(tomorrow.maybeMinutes.toLong())} возможно", "+ ${formatDuration(tomorrow.maybeMinutes.toLong())} possible") else null, modifier = Modifier.weight(1f), onClick = onSchedule)
            } else {
                StatTile(tr("Завтра", "Завтра", "Tomorrow"), "—", tr("графік ще не опубліковано", "график ещё не опубликован", "schedule not published yet"), modifier = Modifier.weight(1f), onClick = onSchedule)
            }
        }
    }
    val why: @Composable () -> Unit = {
        val att = plan.attention
        if (plan.schedulesSuspended || !att.isNullOrBlank()) {
            SCard(color = if (plan.schedulesSuspended) Svetlo.colors.redSoft else Svetlo.colors.surface) {
                Text(if (plan.schedulesSuspended) tr("Чому графік може не діяти?", "Почему график может не действовать?", "Why may the schedule not apply?") else tr("Повідомлення оператора", "Сообщение оператора", "Operator's message"),
                    style = Type.section, color = Svetlo.colors.ink, modifier = Modifier.semantics { heading() })
                Text(att ?: tr("Оператор оголосив аварійні відключення. Поки вони діють, світло можуть вимикати поза графіком черги.", "Оператор объявил аварийные отключения. Пока они действуют, свет могут выключать вне графика очереди.", "The operator announced emergency outages. While they are in effect, power may be cut outside your queue's schedule."),
                    style = Type.small.copy(lineHeight = 21.sp), color = Svetlo.colors.ink2)
                Text(tr("Джерело: ${plan.operator ?: "обленерго"}", "Источник: ${plan.operator ?: "облэнерго"}", "Source: ${plan.operator ?: "oblenergo"}"), style = Type.caption, color = Svetlo.colors.muted,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSources).padding(vertical = 4.dp))
            }
        }
    }

    val backup: @Composable () -> Unit = { BackupSourcesCard(addr.region, backupProblem) }

    if (w.twoPane) {
        Row(Modifier.fillMaxSize().padding(horizontal = w.gutter), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                header(); status()
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                why(); todayCard(); stats(); backup()
            }
        }
    } else {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = w.gutter + 4.dp, end = w.gutter + 4.dp, top = 20.dp, bottom = if (w.useRail) 24.dp else BottomBarSpace + 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // На большом телефоне и складном экране держим колонку читаемой ширины.
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                header(); status(); why(); todayCard(); stats(); backup()
            }
        }
    }
}

@Composable
private fun HomeHeader(s: Settings, now: LocalDateTime, onAddresses: () -> Unit, onNotif: () -> Unit) {
    val c = Svetlo.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${now.dayOfWeek.ruLong()}, ${now.toLocalDate().ruDayMonth()}", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.muted)
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = tr("Змінити адресу", "Сменить адрес", "Change address"), onClick = onAddresses).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(listOf(s.selected.labelName, s.selected.street.shortStreet()).filter { it.isNotBlank() }.joinToString(" · "), style = Type.h2, color = c.ink, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.ink)
            }
        }
        // Красная точка — только когда уведомления выключены в телефоне (есть что исправить).
        val ctx = androidx.compose.ui.platform.LocalContext.current
        SquareButton(Icons.Rounded.NotificationsNone, tr("Сповіщення", "Уведомления", "Notifications"), onNotif, size = 48.dp, badge = !ua.svetlo.monitor.notify.Notifications.allowed(ctx))
    }
}

/** «вулиця Лєскова, 9» → «Лєскова, 9». */
fun String.shortStreet(): String = replace(Regex("^(вулиця|вул\\.|улица|ул\\.|бульвар|провулок|проспект)\\s+"), "")
    .replace(Regex("\\s+(вулиця|улица|провулок|узвіз)(,)"), "$2")

@Composable
private fun AddressChips(s: Settings, onSelect: (String) -> Unit) {
    if (s.addresses.size < 2) return
    val c = Svetlo.colors
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(s.addresses, key = { it.id }) { a ->
            val on = a.id == s.selectedId
            Pill(
                a.labelName, bg = if (on) c.inverse else c.surface, fg = if (on) c.onInverse else c.ink,
                border = if (on) null else c.line, onClick = { onSelect(a.id) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusChips(s: Settings, state: NowState, onRefresh: () -> Unit) {
    val c = Svetlo.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(tr("Черга ${s.selected.queue}", "Очередь ${s.selected.queue}", "Queue ${s.selected.queue}"))
        Pill(s.selected.cityName, icon = Icons.Rounded.LocationOn, fg = c.ink2)
        if (state.schedulesSuspended) {
            Pill(if (state.lightOn != null) tr("Графік може не діяти", "График может не действовать", "The schedule may not apply") else tr("Графіки не діють", "Графики не действуют", "Schedules do not apply"), bg = c.redSoft, fg = c.redInk, border = null, dot = Status.Red, blink = true)
        }
        run {
            Text(tr("оновлено ", "обновлено ", "updated ") + ago(state.updatedAt), style = Type.caption, color = c.muted,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = tr("Оновити", "Обновить", "Update"), onClick = onRefresh).padding(horizontal = 4.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun StatusCard(state: NowState, now: LocalDateTime, supported: Boolean, queue: String, faultThen: LocalDateTime? = null) {
    val c = Svetlo.colors
    val (color, soft) = when {
        state.type == OutageType.Blackout -> Status.Black to c.blackSoft
        state.fault != null -> if (state.type == OutageType.LocalFault) Status.Orange to c.orangeSoft else Status.Blue to c.blueSoft
        state.type == OutageType.Emergency -> Status.Red to c.redSoft
        state.regionOnly && state.type == OutageType.Stabilization -> Status.Yellow to c.yellowSoft
        state.regionOnly && state.type == OutageType.None -> Status.Green to c.greenSoft
        state.lightOn == null -> Status.NoData to c.track
        state.lightOn -> Status.Green to c.greenSoft
        else -> Status.Yellow to c.yellowSoft
    }
    val title = when {
        state.regionOnly -> regionOnlyTitle(state)
        state.type == OutageType.Blackout -> tr("Блекаут", "Блэкаут", "Blackout")
        state.type == OutageType.Emergency && state.lightOn == true -> tr("За графіком світло є", "По графику свет есть", "Power on by schedule")
        state.type == OutageType.Emergency && state.lightOn == false -> tr("За графіком світла немає", "По графику света нет", "No power by schedule")
        state.type == OutageType.Emergency -> tr("Аварійні відключення", "Аварийные отключения", "Emergency outages")
        state.lightOn == null -> tr("Немає графіка", "Нет графика", "No schedule")
        state.lightOn -> tr("Світло є", "Свет есть", "Power on")
        else -> tr("Світла немає", "Света нет", "No power")
    }
    SCard(Modifier.fillMaxWidth().animateContentSize(), radius = 28.dp, padding = PaddingValues(horizontal = 20.dp, vertical = 18.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusOrb(color, soft, if (state.lightOn == true) Bolt else BoltOff, calm = state.lightOn != false)
            AnimatedContent(title, transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(200)) }, label = "title") { t ->
                Text(t, style = Type.display, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            }
            when {
                state.fault != null -> FaultBlock(state.fault, now, faultThen)
                state.schedulesSuspended && state.lightOn != null -> { ScheduledBlock(state, now); EmergencyNote() }
                state.schedulesSuspended -> EmergencyBlock(state, color)
                state.regionOnly -> Text(regionOnlyNote(state), style = Type.body, color = c.ink2, textAlign = TextAlign.Center)
                state.lightOn == null -> Text(
                    if (!supported) tr("Для цієї області ми ще не збираємо графіки. Щойно джерело запрацює, статус з'явиться тут.", "Для этой области мы ещё не собираем графики. Как только источник заработает, статус появится здесь.", "We do not collect schedules for this oblast yet. As soon as the source works, the status will appear here.")
                    else tr("Оператор ще не опублікував графік для черги $queue на сьогодні.", "Оператор ещё не опубликовал график для очереди $queue на сегодня.", "The operator has not published today's schedule for queue $queue yet."),
                    style = Type.body, color = c.ink2, textAlign = TextAlign.Center)
                state.type == OutageType.None -> Text(if (state.tomorrowKnown) tr("Відключень за графіком немає", "Отключений по графику нет", "No scheduled outages") else tr("Сьогодні відключень більше немає. Графік на завтра ще не опубліковано.", "Сегодня отключений больше нет. График на завтра ещё не опубликован.", "No more outages today. Tomorrow's schedule has not been published yet."), style = Type.body, color = c.ink2, textAlign = TextAlign.Center)
                else -> ScheduledBlock(state, now)
            }
            state.sourceNote?.let { Text(it, style = Type.caption, color = c.muted, textAlign = TextAlign.Center) }
        }
    }
}

/** Авария или ремонт в этом доме: что случилось, когда обещают свет и что будет по графику после. */
@Composable
private fun FaultBlock(f: HouseFault, now: LocalDateTime, scheduledOn: LocalDateTime?) {
    val c = Svetlo.colors
    val fault = f.kind == FaultKind.Fault
    Pill(f.title, bg = if (fault) c.orangeSoft else c.blueSoft, fg = if (fault) c.orangeInk else c.blueInk, border = null, dot = if (fault) Status.Orange else Status.Blue)
    Text(f.untilText(now), style = Type.bodyBold, color = c.ink, textAlign = TextAlign.Center)
    f.to?.takeIf { it.isAfter(now) }?.let { Text(formatDuration(between(now, it)), style = Type.number, color = c.ink) }
    scheduledOn?.let { Text(faultScheduleNote(it), style = Type.body, color = c.ink2, textAlign = TextAlign.Center) }
    Text(tr("За даними обленерго", "По данным облэнерго", "According to the oblenergo") + (f.from?.let { " · " + tr("з", "с", "since") + " " + (if (it.toLocalDate() == now.toLocalDate()) "" else it.toLocalDate().ruDayMonth() + " ") + it.hm() } ?: ""),
        style = Type.caption, color = c.muted, textAlign = TextAlign.Center)
}

private fun faultScheduleNote(on: LocalDateTime) = tr("Після цього ще діятиме відключення за графіком до ${on.hm()}", "После этого ещё будет отключение по графику до ${on.hm()}", "A scheduled outage will still be on after that, until ${on.hm()}")

/** Назначенный ремонт в этом доме. */
@Composable
private fun UpcomingRepairCard(f: HouseFault, now: LocalDateTime) {
    val c = Svetlo.colors
    SCard(Modifier.fillMaxWidth(), color = c.blueSoft) {
        Text(f.title, style = Type.section, color = c.blueInk, modifier = Modifier.semantics { heading() })
        Text(tr("За вашою адресою не буде світла", "По вашему адресу не будет света", "No power at your address") + " ${f.spanText(now)}.", style = Type.body, color = c.ink)
    }
}

/** В карточке дома на карте: авария или ремонт сейчас, иначе ближайший ремонт. */
@Composable
internal fun HouseFaultNote(faults: List<HouseFault>?, now: LocalDateTime) {
    val c = Svetlo.colors
    val cur = faults?.current(now)
    val f = cur ?: faults?.upcoming(now) ?: return
    val fault = f.kind == FaultKind.Fault
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (fault) c.orangeSoft else c.blueSoft).padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(if (fault) tr("Аварія в цьому будинку", "Авария в этом доме", "Fault in this building") else f.title, style = Type.bodyBold, color = if (fault) c.orangeInk else c.blueInk)
        Text(if (cur != null) f.untilText(now) else tr("Світла не буде", "Света не будет", "No power") + " ${f.spanText(now)}.", style = Type.small, color = c.ink)
    }
}

@Composable
private fun ScheduledBlock(state: NowState, now: LocalDateTime) {
    val c = Svetlo.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val next = state.nextChange
        if (next == null) {
            // Смена за пределами опубликованного графика: честно говорим, что время пока неизвестно.
            Text(if (state.lightOn == true) tr("Відключень за графіком більше немає", "Отключений по графику больше нет", "No more scheduled outages")
                else tr("Коли увімкнуть, поки невідомо: графік на завтра ще не опубліковано", "Когда включат, пока неизвестно: график на завтра ещё не опубликован", "Unknown when power returns: tomorrow's schedule has not been published yet"),
                style = Type.body, color = c.ink2, textAlign = TextAlign.Center)
        } else {
            Text(when {
                state.lightOn == true && state.maybeNow -> tr("Зараз можливе відключення. За графіком вимкнуть через", "Сейчас возможно отключение. По графику выключат через", "Possible outage now. Scheduled outage in")
                state.lightOn == true && state.nextMaybe -> tr("Можливе відключення через", "Возможное отключение через", "Possible outage in")
                state.lightOn == true -> tr("Наступне відключення через", "Следующее отключение через", "Next outage in")
                else -> tr("Світло увімкнуть через", "Свет включат через", "Power back in")
            }, style = Type.body, color = c.ink2, textAlign = TextAlign.Center)
            Text(formatDuration(between(now, next)), style = Type.number, color = c.ink)
        }
        earlyOnHint(state, now)?.let { Text(it, style = Type.smallBold, color = c.greenInk, textAlign = TextAlign.Center) }
    }
    state.nextWindow?.let { (a, b) ->
        val end = if (b.toLocalDate() != a.toLocalDate() && b.toLocalTime() == java.time.LocalTime.MIDNIGHT && !state.tomorrowKnown) "…" else b.hm()
        val kind = when {
            state.windowMaybe -> tr("можливо", "возможно", "possible")
            state.schedulesSuspended -> tr("за графіком", "по графику", "by schedule")
            else -> null
        }
        val (bg, fg, dot) = if (state.schedulesSuspended) Triple(c.redSoft, c.redInk, Status.Red) else Triple(c.yellowSoft, c.yellowInk, Status.Yellow)
        Pill("${a.hm()}–$end" + (kind?.let { " · $it" } ?: ""), bg = bg, fg = fg, border = null, dot = dot, singleLine = true)
    }
}

/**
 * Подсказка «світло можуть дати раніше»: за 30 минут до включения по графику.
 * Только подсказка, график остаётся источником правды.
 */
internal fun earlyOnHint(state: NowState, now: LocalDateTime): String? {
    if (state.lightOn != false || state.fault != null) return null
    val on = state.nextChange ?: return null
    val from = on.minusMinutes(ua.svetlo.monitor.data.EARLY_ON_MINUTES.toLong())
    return if (!now.isBefore(from)) tr("Світло можуть дати вже зараз, до графіка", "Свет могут дать уже сейчас, раньше графика", "Power may come back now, earlier than scheduled")
    else tr("Світло можуть дати раніше: з ${from.hm()}", "Свет могут дать раньше: с ${from.hm()}", "Power may come back earlier: from ${from.hm()}")
}

/** Аварийные при известном графике: график показан, но может не действовать. */
@Composable
private fun EmergencyNote() {
    val c = Svetlo.colors
    Pill(tr("Аварійні відключення · графік може не діяти", "Аварийные отключения · график может не действовать", "Emergency outages · the schedule may not apply"), bg = c.redSoft, fg = c.redInk, border = null, dot = Status.Red, blink = true)
}

@Composable
private fun EmergencyBlock(state: NowState, color: Color) {
    val c = Svetlo.colors
    val soft = if (state.type == OutageType.Blackout) c.blackSoft else c.redSoft
    val ink = if (state.type == OutageType.Blackout) c.ink else c.redInk
    Pill(tr("Графіки не діють", "Графики не действуют", "Schedules do not apply"), bg = soft, fg = ink, border = null, dot = color, blink = true)
    Text(tr("Світло можуть вимкнути або увімкнути в будь-який момент. Стежте за повідомленнями оператора.", "Свет могут выключить или включить в любой момент. Следите за сообщениями оператора.", "Power may go off or come back at any moment. Follow the operator's announcements."),
        style = Type.body, color = c.ink2, textAlign = TextAlign.Center)
}

/** Упрощённая главная для режима крупного шрифта: контрастно, только главное. */
@Composable
private fun LargeHome(s: Settings, state: NowState, now: LocalDateTime, faultThen: LocalDateTime?, upcoming: HouseFault?, onAddresses: () -> Unit, onSchedule: () -> Unit, onDetail: () -> Unit, backup: @Composable () -> Unit = {}) {
    val c = Svetlo.colors
    val w = LocalWindow.current
    val bg = when {
        state.type == OutageType.Blackout -> Status.Black
        state.fault != null -> if (state.type == OutageType.LocalFault) Color(0xFFB84A00) else Color(0xFF1D4ED8)
        state.type == OutageType.Emergency -> Color(0xFFB91C1F)
        state.regionOnly && state.type == OutageType.Stabilization -> Color(0xFF8A6A00)
        state.regionOnly && state.type == OutageType.None -> Color(0xFF1E8E57)
        state.lightOn == null -> Color(0xFF4A4E57)
        state.lightOn -> Color(0xFF1E8E57)
        else -> Color(0xFF8A6A00)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = w.gutter + 4.dp, end = w.gutter + 4.dp, top = 20.dp, bottom = if (w.useRail) 24.dp else BottomBarSpace + 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onAddresses).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(listOf(s.selected.labelName, s.selected.street.shortStreet()).filter { it.isNotBlank() }.joinToString(" · "), style = Type.h2, color = c.ink, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.ink, modifier = Modifier.size(32.dp))
        }
        ua.svetlo.monitor.ui.components.UpdateBanner()
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(bg).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (state.lightOn == true) Bolt else BoltOff, null, tint = Color.White, modifier = Modifier.size(48.dp))
                Text(when {
                    state.lightOn == true -> tr("Світло є", "Свет есть", "Power on")
                    state.lightOn == false -> tr("Світла немає", "Света нет", "No power")
                    state.type == OutageType.Blackout -> tr("Блекаут", "Блэкаут", "Blackout")
                    state.type == OutageType.Emergency -> tr("Аварійні", "Аварийные", "Emergency")
                    state.regionOnly -> regionOnlyTitle(state)
                    else -> tr("Немає графіка", "Нет графика", "No schedule")
                }, style = Type.display.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold), color = Color.White)
            }
            val line1 = when {
                state.fault != null -> "${state.fault.title}. ${state.fault.untilText(now)}" + (faultThen?.let { " " + faultScheduleNote(it) + "." } ?: "")
                state.lightOn == true && state.nextChange == null -> tr("Відключень за графіком більше немає", "Отключений по графику больше нет", "No more scheduled outages")
                state.lightOn == false && state.nextChange == null -> tr("Коли увімкнуть, поки невідомо: графіка на завтра ще немає", "Когда включат, пока неизвестно: графика на завтра ещё нет", "Unknown when power returns: there is no schedule for tomorrow yet")
                state.lightOn == true && state.nextMaybe && !state.schedulesSuspended -> tr("Можливо вимкнуть о ${state.nextChange?.hm()}", "Возможно выключат в ${state.nextChange?.hm()}", "Possibly off at ${state.nextChange?.hm()}")
                state.schedulesSuspended && state.lightOn != null -> (if (state.lightOn == true) tr("Вимкнуть о ${state.nextChange?.hm()}", "Выключат в ${state.nextChange?.hm()}", "Off at ${state.nextChange?.hm()}") else tr("Увімкнуть о ${state.nextChange?.hm()}", "Включат в ${state.nextChange?.hm()}", "On at ${state.nextChange?.hm()}")) + tr(" за графіком · аварійні, графік може не діяти", " по графику · аварийные, график может не действовать", " by schedule · emergency, the schedule may not apply")
                state.schedulesSuspended -> tr("Графіки не діють. Світло можуть вимкнути або увімкнути будь-коли.", "Графики не действуют. Свет могут выключить или включить в любой момент.", "Schedules do not apply. Power may go off or come back at any moment.")
                state.regionOnly -> regionOnlyNote(state)
                state.lightOn == null -> tr("Оператор ще не опублікував графік на сьогодні", "Оператор ещё не опубликовал график на сегодня", "The operator has not published today's schedule yet")
                state.type == OutageType.None -> tr("Відключень немає", "Отключений нет", "No outages")
                state.lightOn == true -> tr("Вимкнуть о ${state.nextChange?.hm()}", "Выключат в ${state.nextChange?.hm()}", "Off at ${state.nextChange?.hm()}")
                else -> tr("Увімкнуть о ${state.nextChange?.hm()}", "Включат в ${state.nextChange?.hm()}", "On at ${state.nextChange?.hm()}")
            }
            Text(line1, style = Type.h2.copy(fontSize = 26.sp, lineHeight = 32.sp), color = Color.White)
            earlyOnHint(state, now)?.let { Text(it, style = Type.bodyBold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = Color.White) }
            state.nextChange?.let {
                Text(tr("Через ${formatDuration(between(now, it))}", "Через ${formatDuration(between(now, it))}", "In ${formatDuration(between(now, it))}"), style = Type.bodyBold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = Color.White)
            }
        }
        upcoming?.let { UpcomingRepairCard(it, now) }
        state.nextWindow?.takeIf { !state.schedulesSuspended || state.lightOn != null }?.let { (a, b) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).border(3.dp, c.ink, RoundedCornerShape(28.dp)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val openEnd = state.nextChange == null && state.lightOn == false
                Text(when {
                    state.lightOn != true -> tr("Зараз без світла", "Сейчас без света", "No power now")
                    state.windowMaybe -> tr("Можливо не буде світла", "Возможно не будет света", "Possibly no power")
                    else -> tr("Світла не буде", "Света не будет", "No power")
                }, style = Type.bodyBold.copy(fontSize = 20.sp), color = c.ink)
                Text(if (openEnd) "${a.hm()} — …" else "${a.hm()} — ${b.hm()}", style = Type.bigNumber.copy(fontSize = 34.sp), color = c.ink)
                if (!openEnd) Text(tr("Увімкнуть о ${b.hm()}", "Включат в ${b.hm()}", "On at ${b.hm()}"), style = Type.bodyBold.copy(fontSize = 18.sp), color = c.ink2)
            }
        }
        PrimaryButton(tr("Графік по годинах", "График по часам", "Hourly schedule"), onDetail, Modifier.fillMaxWidth().heightIn(min = 72.dp), outlined = true)
        PrimaryButton(tr("Графік на завтра", "График на завтра", "Tomorrow's schedule"), onSchedule, Modifier.fillMaxWidth().heightIn(min = 72.dp), outlined = true)
        backup()
    }
}


/** Заголовок для области, где известен только режим (график по очередям оператор публикует картинкой). */
fun regionOnlyTitle(state: NowState): String = when (state.type) {
    OutageType.Stabilization -> tr("Діють графіки відключень", "Действуют графики отключений", "Outage schedules in effect")
    OutageType.None -> tr("Відключень не заплановано", "Отключений не запланировано", "No outages planned")
    else -> tr("Немає даних", "Нет данных", "No data")
}

fun regionOnlyNote(state: NowState): String {
    val op = state.operator ?: tr("обленерго", "облэнерго", "oblenergo")
    return when (state.type) {
        OutageType.Stabilization -> tr("У вашій області застосовуються графіки погодинних відключень. Години для вашої черги $op публікує лише картинкою — подивіться їх на сайті чи в каналі оператора.",
            "В вашей области применяются графики почасовых отключений. Часы для вашей очереди $op публикует только картинкой — посмотрите их на сайте или в канале оператора.", "Hourly outage schedules apply in your oblast. $op publishes the hours for your queue only as an image: check them on the operator's website or channel.")
        OutageType.None -> tr("$op не повідомляв про відключення на сьогодні.", "$op не сообщал об отключениях на сегодня.", "$op has not reported outages for today.")
        else -> tr("$op ще не повідомив, чи діють сьогодні графіки.", "$op ещё не сообщил, действуют ли сегодня графики.", "$op has not yet reported whether schedules apply today.")
    }
}
