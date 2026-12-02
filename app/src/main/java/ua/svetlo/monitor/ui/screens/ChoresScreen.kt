package ua.svetlo.monitor.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.DryCleaning
import androidx.compose.material.icons.rounded.Iron
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.LocalLaundryService
import androidx.compose.material.icons.rounded.Microwave
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Shower
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ua.svetlo.monitor.data.CHORE_SAFETY_MINUTES
import ua.svetlo.monitor.data.Chore
import ua.svetlo.monitor.data.ChoreFit
import ua.svetlo.monitor.data.ChorePlan
import ua.svetlo.monitor.data.LightRun
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.RegionMode
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.between
import ua.svetlo.monitor.data.choreMinutes
import ua.svetlo.monitor.data.dayWord
import ua.svetlo.monitor.data.formatDuration
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.data.lightRuns
import ua.svetlo.monitor.data.planChore
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.ui.components.BackHeader
import ua.svetlo.monitor.ui.components.IconTile
import ua.svetlo.monitor.ui.components.Pill
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.components.SectionHeader
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type
import java.time.LocalDate
import java.time.LocalDateTime

private val Chore.icon: ImageVector get() = when (this) {
    Chore.Wash -> Icons.Rounded.LocalLaundryService
    Chore.Dishes -> Icons.Rounded.Kitchen
    Chore.Boiler -> Icons.Rounded.Shower
    Chore.Cook -> Icons.Rounded.Restaurant
    Chore.Oven -> Icons.Rounded.Microwave
    Chore.Dryer -> Icons.Rounded.DryCleaning
    Chore.PowerBank -> Icons.Rounded.BatteryChargingFull
    Chore.Phone -> Icons.Rounded.Smartphone
    Chore.Iron -> Icons.Rounded.Iron
}

/** Окна света сегодня+завтра для текущей адреса (общая логика для экрана и карточки на «Графіку»). */
fun choreRuns(repo: OutageRepository, s: Settings, now: LocalDateTime): List<LightRun> {
    val today = now.toLocalDate()
    return lightRuns((0..1).map { repo.schedule(s.selected.region, s.selected.queue, today.plusDays(it.toLong())) }, now)
}

/** Время «до 24:00» вместо «до 00:00» следующего дня. */
private fun endHm(t: LocalDateTime) = if (t.hour == 0 && t.minute == 0) "24:00" else t.hm()

/** Когда: «о 14:00» сегодня или «завтра о 06:00». */
private fun whenText(t: LocalDateTime, today: LocalDate): String =
    if (t.toLocalDate() == today) tr("о ${t.hm()}", "в ${t.hm()}", "at ${t.hm()}") else tr("${dayWord(t, today)} о ${t.hm()}", "${dayWord(t, today)} в ${t.hm()}", "${dayWord(t, today)} at ${t.hm()}")

/** Короткий вердикт одной строкой и его цвет. */
@Composable
fun choreVerdict(p: ChorePlan, minutes: Int, now: LocalDateTime): Pair<String, Color> {
    val c = Svetlo.colors
    val today = now.toLocalDate()
    return when (p.fit) {
        ChoreFit.Now -> {
            val left = between(now, p.deadline!!)
            when {
                p.windowEnd == null -> tr("Можна зараз", "Можно сейчас", "You can start now")
                left < 15 -> tr("Тільки якщо зараз: до ${p.deadline.hm()}", "Только если сейчас: до ${p.deadline.hm()}", "Only if right now: until ${p.deadline.hm()}")
                else -> tr("Можна зараз · запустіть до ${p.deadline.hm()}", "Можно сейчас · запустите до ${p.deadline.hm()}", "You can start now · start before ${p.deadline.hm()}")
            } to c.greenInk
        }
        ChoreFit.Later -> {
            val day = if (p.start!!.toLocalDate() == today) "" else "${dayWord(p.start, today).replaceFirstChar { it.uppercase() }} "
            tr("${day}з ${p.start.hm()} · запустіть до ${p.deadline!!.hm()}", "${day}с ${p.start.hm()} · запустите до ${p.deadline!!.hm()}", "${day}from ${p.start.hm()} · start before ${p.deadline!!.hm()}").replaceFirstChar { it.uppercase() } to c.yellowInk
        }
        ChoreFit.Risky -> tr("Ризиковано: ${whenText(p.risk!!, today)} можливе відключення", "Рискованно: ${whenText(p.risk!!, today)} возможное отключение", "Risky: possible outage ${whenText(p.risk!!, today)}") to Status.Orange
        ChoreFit.Unknown -> tr("Поки невідомо: світло до ${endHm(p.windowEnd!!)}, далі графіка ще немає", "Пока неизвестно: свет до ${endHm(p.windowEnd!!)}, дальше графика ещё нет", "Unknown yet: power until ${endHm(p.windowEnd!!)}, no schedule after that") to c.ink2
        ChoreFit.NoWindow -> tr("Немає вікна на ${formatDuration(minutes.toLong())} у відомому графіку", "Нет окна на ${formatDuration(minutes.toLong())} в известном графике", "No ${formatDuration(minutes.toLong())} window in the known schedule") to c.redInk
    }
}

/** Вторая строка: почему так и запасной вариант. [lightNow] — текущее окно света, если свет есть. */
private fun choreDetail(p: ChorePlan, now: LocalDateTime, lightNow: LightRun?): String? {
    val today = now.toLocalDate()
    return when (p.fit) {
        // Конец текущего окна уже написан сверху, в карточке «Світло є до …».
        ChoreFit.Now -> null
        ChoreFit.Later -> lightNow?.let { tr("Зараз не встигнете: світло лише до ${endHm(it.maybeFrom ?: it.end)}", "Сейчас не успеете: свет только до ${endHm(it.maybeFrom ?: it.end)}", "Not enough time now: power only until ${endHm(it.maybeFrom ?: it.end)}") }
        ChoreFit.Risky, ChoreFit.Unknown -> p.alt?.let { a ->
            if (a.fit == ChoreFit.Now) tr("Надійно — зараз, до ${a.deadline!!.hm()}", "Надёжно — сейчас, до ${a.deadline!!.hm()}", "Safe: now, start before ${a.deadline!!.hm()}")
            else tr("Надійно — ${whenText(a.start!!, today)}, запустіть до ${a.deadline!!.hm()}", "Надёжно — ${whenText(a.start!!, today)}, запустите до ${a.deadline!!.hm()}", "Safe: ${whenText(a.start!!, today)}, start before ${a.deadline!!.hm()}")
        } ?: if (p.fit == ChoreFit.Unknown) tr("Графік на завтра з'являється ближче до 23:00", "График на завтра появляется ближе к 23:00", "Tomorrow's schedule comes out around 23:00") else null
        ChoreFit.NoWindow -> null
    }
}

@Composable
fun WindowsScreen(repo: OutageRepository, s: Settings, now: LocalDateTime, onBack: () -> Unit, update: ((Settings) -> Settings) -> Unit = {}) {
    val c = Svetlo.colors
    val ver by repo.version.collectAsState()
    val minute = now.withSecond(0).withNano(0)
    val runs = remember(ver, s.selected, minute) { choreRuns(repo, s, minute) }
    val todayKnown = remember(ver, s.selected, minute.toLocalDate()) { repo.schedule(s.selected.region, s.selected.queue, minute.toLocalDate()).known }
    val tomorrowKnown = remember(ver, s.selected, minute.toLocalDate()) { repo.schedule(s.selected.region, s.selected.queue, minute.toLocalDate().plusDays(1)).known }
    val mode = remember(ver, s.selected.region) { repo.summary(s.selected.region)?.mode }
    var open by remember { mutableStateOf<Chore?>(null) }
    val lightNow = runs.firstOrNull()?.takeIf { !it.start.isAfter(minute) }

    ScreenColumn {
        BackHeader(tr("Встигну?", "Успею?", "Will I make it?"), tr("${s.selected.labelName} · черга ${s.selected.queue}", "${s.selected.labelName} · очередь ${s.selected.queue}", "${s.selected.labelName} · queue ${s.selected.queue}"), onBack)
        if (mode == RegionMode.Emergency || mode == RegionMode.Blackout) {
            Pill(if (mode == RegionMode.Blackout) tr("Блекаут: графіки не діють, прогноз ненадійний", "Блэкаут: графики не действуют, прогноз ненадёжен", "Blackout: schedules do not apply, the forecast is unreliable")
                else tr("Аварійні відключення: графік може не діяти", "Аварийные отключения: график может не действовать", "Emergency outages: the schedule may not apply"),
                bg = c.redSoft, fg = c.redInk, border = null, dot = Status.Red, blink = true)
        }
        if (todayKnown) NowCard(runs, lightNow, minute)
        SCard(Modifier.fillMaxWidth()) {
            SectionHeader(tr("Чи встигну, поки є світло", "Успею ли, пока есть свет", "Will I make it while there is power"))
            Text(
                if (!todayKnown) tr("Графіка на сьогодні ще немає, тож порахувати не вийде.", "Графика на сегодня ещё нет, поэтому посчитать не получится.", "There is no schedule for today yet, so we cannot calculate.")
                else tr("Рахуємо за графіком${if (tomorrowKnown) " на сьогодні і завтра" else " на сьогодні"}, із запасом $CHORE_SAFETY_MINUTES хв. Натисніть на справу, щоб змінити її тривалість.",
                    "Считаем по графику${if (tomorrowKnown) " на сегодня и завтра" else " на сегодня"}, с запасом $CHORE_SAFETY_MINUTES мин. Нажмите на дело, чтобы изменить его длительность.", "Calculated from the schedule${if (tomorrowKnown) " for today and tomorrow" else " for today"}, with a $CHORE_SAFETY_MINUTES min margin. Tap a task to change its duration."),
                style = Type.small, color = c.ink2,
            )
            if (todayKnown) Chore.entries.forEach { ch ->
                val mins = s.choreMinutes(ch)
                val plan = remember(runs, mins, minute) { planChore(runs, mins, minute) }
                ChoreRow(ch, mins, plan, minute, lightNow, expanded = open == ch, onToggle = { open = if (open == ch) null else ch }) { m ->
                    update { st -> st.copy(choreMinutes = if (m == ch.defaultMinutes) st.choreMinutes - ch.id else st.choreMinutes + (ch.id to m)) }
                }
            }
        }
        if (todayKnown) SCard(Modifier.fillMaxWidth()) {
            SectionHeader(tr("Вікна світла", "Окна света", "Power windows"))
            if (runs.isEmpty()) Text(tr("У відомому графіку світла більше не буде.", "В известном графике света больше не будет.", "There will be no more power in the known schedule."), style = Type.body, color = c.ink2)
            runs.forEach { r -> RunRow(r, s, minute) }
            if (!tomorrowKnown) Text(tr("Графік на завтра з'явиться ввечері, ближче до 23:00, і прогноз оновиться сам.", "График на завтра появится вечером, ближе к 23:00, и прогноз обновится сам.", "Tomorrow's schedule will appear in the evening, around 23:00, and the forecast will update by itself."), style = Type.caption, color = c.muted)
        }
    }
}

@Composable
private fun ChoreRow(ch: Chore, minutes: Int, plan: ChorePlan, now: LocalDateTime, lightNow: LightRun?, expanded: Boolean, onToggle: () -> Unit, onMinutes: (Int) -> Unit) {
    val c = Svetlo.colors
    val (verdict, color) = choreVerdict(plan, minutes, now)
    val good = plan.fit == ChoreFit.Now
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (good) c.greenSoft else c.surface2).clickable(onClick = onToggle).padding(12.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(ch.icon, tint = if (good) Status.Green else c.ink2, bg = c.surface, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.title, style = Type.bodyBold, color = c.ink, modifier = Modifier.weight(1f))
                    Text(formatDuration(minutes.toLong()), style = Type.smallBold, color = c.ink2)
                }
                Text(verdict, style = Type.smallBold, color = color)
                choreDetail(plan, now, lightNow)?.let { Text(it, style = Type.caption, color = c.muted) }
            }
        }
        if (expanded) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Тривалість", "Длительность", "Duration"), style = Type.small, color = c.ink2, modifier = Modifier.weight(1f))
            StepButton(Icons.Rounded.Remove, tr("Менше", "Меньше", "Less"), enabled = minutes > 15) { onMinutes((minutes - 15).coerceAtLeast(15)) }
            Text(formatDuration(minutes.toLong()), style = Type.bodyBold, color = c.ink, modifier = Modifier.padding(horizontal = 4.dp))
            StepButton(Icons.Rounded.Add, tr("Більше", "Больше", "More"), enabled = minutes < 12 * 60) { onMinutes((minutes + 15).coerceAtMost(12 * 60)) }
            if (minutes != ch.defaultMinutes) Text(tr("Скинути", "Сбросить", "Reset"), style = Type.smallBold, color = c.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onMinutes(ch.defaultMinutes) }.padding(6.dp))
        }
    }
}

/** Сверху: есть ли свет сейчас и до скольки. */
@Composable
private fun NowCard(runs: List<LightRun>, lightNow: LightRun?, now: LocalDateTime) {
    val c = Svetlo.colors
    val today = now.toLocalDate()
    SCard(Modifier.fillMaxWidth(), color = if (lightNow != null) c.greenSoft else c.surface) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconTile(if (lightNow != null) Bolt else BoltOff, tint = if (lightNow != null) Status.Green else c.ink2, bg = if (lightNow != null) c.surface else c.surface2, size = 48.dp)
            Column(Modifier.weight(1f)) {
                if (lightNow != null) {
                    val end = lightNow.maybeFrom ?: lightNow.end
                    Text(if (lightNow.openEnd && lightNow.maybeFrom == null) tr("Світло є до кінця графіка", "Свет есть до конца графика", "Power until the end of the schedule")
                        else tr("Світло є до ${endHm(end)}", "Свет есть до ${endHm(end)}", "Power until ${endHm(end)}"), style = Type.section, color = c.ink)
                    Text(if (lightNow.openEnd && lightNow.maybeFrom == null) tr("Щонайменше ${formatDuration(between(now, end))}, далі графіка ще немає", "Минимум ${formatDuration(between(now, end))}, дальше графика ещё нет", "At least ${formatDuration(between(now, end))}, no schedule after that")
                        else tr("Ще ${formatDuration(between(now, end))}", "Ещё ${formatDuration(between(now, end))}", "${formatDuration(between(now, end))} left") + (lightNow.maybeFrom?.let { tr(", далі можливе відключення", ", дальше возможно отключение", ", then a possible outage") } ?: ""),
                        style = Type.small, color = c.greenInk)
                } else {
                    val next = runs.firstOrNull()
                    Text(tr("Зараз світла немає", "Сейчас света нет", "No power now"), style = Type.section, color = c.ink)
                    Text(next?.let { tr("Увімкнуть ${whenText(it.start, today)}, через ${formatDuration(between(now, it.start))}", "Включат ${whenText(it.start, today)}, через ${formatDuration(between(now, it.start))}", "Back on ${whenText(it.start, today)}, in ${formatDuration(between(now, it.start))}") }
                        ?: tr("У відомому графіку світла більше немає", "В известном графике света больше нет", "No more power in the known schedule"), style = Type.small, color = c.ink2)
                }
            }
        }
    }
}

@Composable
private fun StepButton(icon: ImageVector, desc: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Svetlo.colors
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.surface).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = if (enabled) c.ink else c.muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun RunRow(r: LightRun, s: Settings, now: LocalDateTime) {
    val c = Svetlo.colors
    val today = now.toLocalDate()
    val active = !r.start.isAfter(now)
    val sureEnd = r.maybeFrom ?: r.end
    val sure = between(r.start, sureEnd)
    val fits = Chore.entries.filter { s.choreMinutes(it) + CHORE_SAFETY_MINUTES <= sure }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (active) c.greenSoft else c.surface2).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Bolt, null, tint = Status.Green, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val day = if (r.start.toLocalDate() == today) "" else "${dayWord(r.start, today).replaceFirstChar { it.uppercase() }}, "
            val endTxt = if (r.openEnd) tr("${endHm(r.end)} і далі", "${endHm(r.end)} и дальше", "${endHm(r.end)} and later")
                else if (r.end.toLocalDate() != r.start.toLocalDate() && !(r.end.hour == 0 && r.end.minute == 0)) "${dayWord(r.end, today)} ${r.end.hm()}" else endHm(r.end)
            Text("$day${r.start.hm()} – $endTxt", style = Type.bodyBold.copy(fontFamily = ua.svetlo.monitor.ui.theme.Onest), color = c.ink)
            Text(if (active) tr("Зараз · залишилося ${formatDuration(between(now, r.end))}", "Сейчас · осталось ${formatDuration(between(now, r.end))}", "Now · ${formatDuration(between(now, r.end))} left")
                else tr("Через ${formatDuration(between(now, r.start))}", "Через ${formatDuration(between(now, r.start))}", "In ${formatDuration(between(now, r.start))}"), style = Type.small, color = if (active) c.greenInk else c.muted)
            r.maybeFrom?.let { Text(tr("З ${it.hm()} можливе відключення", "С ${it.hm()} возможно отключение", "Possible outage from ${it.hm()}"), style = Type.caption, color = Status.Orange) }
            val miss = Chore.entries - fits.toSet()
            Text(when {
                fits.isEmpty() -> tr("Замало для довгих справ", "Мало для долгих дел", "Too short for long tasks")
                miss.isEmpty() -> tr("Вистачить на будь-яку справу", "Хватит на любое дело", "Enough for any task")
                miss.size < fits.size -> tr("Не вистачить на: ", "Не хватит на: ", "Not enough for: ") + miss.joinToString(", ") { it.title.lowercase() }
                else -> tr("Вистачить на: ", "Хватит на: ", "Enough for: ") + fits.joinToString(", ") { it.title.lowercase() }
            }, style = Type.caption, color = c.ink2)
        }
        Text(formatDuration(between(r.start, r.end)), style = Type.smallBold, color = c.ink2)
    }
}

/** Карточка на «Графіку»: одна строка про стирку и вход на экран «Встигну?». */
@Composable
fun ChoresEntryCard(repo: OutageRepository, s: Settings, now: LocalDateTime, onOpen: () -> Unit) {
    val c = Svetlo.colors
    val ver by repo.version.collectAsState()
    val minute = now.withSecond(0).withNano(0)
    val known = remember(ver, s.selected, minute.toLocalDate()) { repo.schedule(s.selected.region, s.selected.queue, minute.toLocalDate()).known }
    val plan = remember(ver, s.selected, minute, s.choreMinutes) { planChore(choreRuns(repo, s, minute), s.choreMinutes(Chore.Wash), minute) }
    SCard(Modifier.fillMaxWidth(), onClick = onOpen, padding = PaddingValues(18.dp)) {
        SectionHeader(tr("Встигну?", "Успею?", "Will I make it?"), tr("Відкрити", "Открыть", "Open"), onOpen)
        if (known) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.heightIn(min = 40.dp)) {
            IconTile(Chore.Wash.icon, tint = if (plan.fit == ChoreFit.Now) Status.Green else c.ink2, bg = if (plan.fit == ChoreFit.Now) c.greenSoft else c.surface2)
            Column(Modifier.weight(1f)) {
                Text(tr("Прання · ${formatDuration(s.choreMinutes(Chore.Wash).toLong())}", "Стирка · ${formatDuration(s.choreMinutes(Chore.Wash).toLong())}", "Laundry · ${formatDuration(s.choreMinutes(Chore.Wash).toLong())}"), style = Type.bodyBold, color = c.ink)
                val (v, col) = choreVerdict(plan, s.choreMinutes(Chore.Wash), minute)
                Text(v, style = Type.smallBold, color = col)
            }
        }
        Text(tr("Посудомийка, бойлер, духовка, зарядка — скільки часу є на кожну справу.", "Посудомойка, бойлер, духовка, зарядка — сколько времени есть на каждое дело.", "Dishwasher, water heater, oven, charging: how much time you have for each task."), style = Type.small, color = c.ink2)
    }
}
