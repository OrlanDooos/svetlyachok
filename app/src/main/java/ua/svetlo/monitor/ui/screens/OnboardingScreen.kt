package ua.svetlo.monitor.ui.screens

import ua.svetlo.monitor.data.tr

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.Address
import ua.svetlo.monitor.data.Lang
import ua.svetlo.monitor.data.withoutOblast
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.ui.LocalWindow
import ua.svetlo.monitor.ui.components.Pill
import ua.svetlo.monitor.ui.components.PrimaryButton
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.components.StatusOrb
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type

/**
 * Первый запуск: язык → область → дом (или очередь вручную) → уведомления.
 * Пропустить нельзя: без области и очереди главный экран показал бы чужой график.
 */
@Composable
fun OnboardingScreen(repo: OutageRepository, s: Settings, onLang: (Lang) -> Unit, onDone: (Address) -> Unit) {
    val pages = 4
    val pager = rememberPagerState { pages }
    val scope = rememberCoroutineScope()
    var region by rememberSaveable { mutableStateOf<String?>(null) }
    var house by rememberSaveable { mutableStateOf<String?>(null) }
    var queue by rememberSaveable { mutableStateOf<String?>(null) }
    val c = Svetlo.colors
    val w = LocalWindow.current
    val picked: Address? = region?.let { r -> queue?.let { q -> Address("home", "Дім", house ?: "", repo.addresses(r)?.placeOf(house) ?: LiveRepository.RegionCity[r] ?: "", r, q) } }
    val finish = { picked?.let(onDone) ?: Unit }
    val ctx = LocalContext.current
    // После уведомлений просим не ограничивать работу в фоне: иначе Samsung/Xiaomi и др. откладывают напоминания.
    val battery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { finish() }
    val askBattery = {
        if (ua.svetlo.monitor.notify.Reliability.batteryUnrestricted(ctx)) finish()
        else runCatching { battery.launch(ua.svetlo.monitor.notify.Reliability.batteryIntent(ctx)) }.onFailure { finish() }
        Unit
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askBattery() }
    val page = pager.currentPage
    val go = { p: Int -> scope.launch { pager.animateScrollToPage(p) }; Unit }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(horizontal = w.gutter + 4.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(pages) { i ->
                        val width by animateDpAsState(if (i == page) 24.dp else 8.dp, spring(dampingRatio = 0.6f), label = "dot")
                        Box(Modifier.width(width).height(8.dp).clip(CircleShape).background(if (i <= page) c.accent else c.line))
                    }
                }
                if (page > 0) Text(tr("Назад", "Назад", "Back"), style = Type.bodyBold, color = c.muted, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { go(page - 1) }.padding(10.dp))
            }
            // Листать пальцем нельзя: дальше — только после выбора на текущем шаге.
            HorizontalPager(pager, Modifier.weight(1f), userScrollEnabled = false) { p ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    when (p) {
                        0 -> PageWelcome(s.lang, onLang)
                        1 -> PageRegion(repo, region) { r -> if (r != region) { region = r; house = null; queue = null }; go(2) }
                        2 -> region?.let { r -> PageHouse(repo, r, house, queue) { h, q -> house = h; queue = q } }
                        else -> picked?.let { PageNotifications(it) }
                    }
                }
            }
        }
        val ready = when (page) { 1 -> region != null; 2 -> queue != null; else -> true }
        val label = when (page) {
            0 -> tr("Почати", "Начать", "Start")
            1 -> if (region != null) tr("Далі", "Дальше", "Next") else tr("Оберіть область", "Выберите область", "Choose an oblast")
            2 -> if (queue != null) tr("Далі", "Дальше", "Next") else tr("Оберіть будинок або чергу", "Выберите дом или очередь", "Choose a building or queue")
            else -> tr("Увімкнути сповіщення", "Включить уведомления", "Turn on notifications")
        }
        PrimaryButton(label, {
            if (!ready) return@PrimaryButton
            if (page < pages - 1) go(page + 1)
            else if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else askBattery()
        }, Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 56.dp), bg = if (ready) c.accent else c.track, fg = if (ready) c.onAccent else c.muted)
        if (page == pages - 1) Text(tr("Не зараз", "Не сейчас", "Not now"), style = Type.bodyBold, color = c.muted,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { finish() }.padding(12.dp))
    }
}

/** Шаг 2: область (для Києва — місто). Сначала области с графиками, остальные — по кнопке. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageRegion(repo: OutageRepository, region: String?, onPick: (String) -> Unit) {
    val c = Svetlo.colors
    var showAll by remember { mutableStateOf(false) }
    val regions = repo.regions().filter { it.id != "crimea" && it.id != "luhansk" }
    val withData = regions.filter { it.hasData }
    val shown = if (showAll || withData.isEmpty() || region != null && withData.none { it.id == region }) regions else withData
    Text(tr("Ваше місто або область", "Ваш город или область", "Your city or oblast"), style = Type.display, color = c.ink)
    Text(tr("Покажемо графік саме вашого обленерго.", "Покажем график именно вашего облэнерго.", "We will show the schedule of your oblenergo."), style = Type.body, color = c.ink2)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { r ->
            val on = r.id == region
            Pill(r.name.withoutOblast(), bg = if (on) c.inverse else c.surface, fg = if (on) c.onInverse else if (r.hasData) c.ink else c.muted,
                border = if (on) null else c.line, dot = if (r.hasData) null else Status.NoData, onClick = { onPick(r.id) })
        }
        if (!showAll && shown.size < regions.size) Pill(tr("Інші області…", "Другие области…", "Other oblasts…"), fg = c.accent, border = c.line, onClick = { showAll = true })
    }
}

/**
 * Шаг 3: дом. Где есть списки облэнерго «адрес → очередь» (Запорожье, Ивано-Франковская область), ищем дом и берём очередь из списка.
 * Нет списков или дома в них нет — человек выбирает очередь сам.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageHouse(repo: OutageRepository, region: String, house: String?, queue: String?, onPick: (String?, String?) -> Unit) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    val ver by repo.version.collectAsState()
    var loading by remember(region) { mutableStateOf(true) }
    LaunchedEffect(region) { repo.refreshAddresses(region); loading = false }
    val idx = remember(ver, region, loading) { repo.addresses(region) }
    var manual by remember(region) { mutableStateOf(false) }
    val houseQueues = remember(idx, house) { house?.let { idx?.queuesFor(it) } }

    Text(tr("Ваш будинок", "Ваш дом", "Your building"), style = Type.display, color = c.ink)
    when {
        house != null -> {
            SCard(Modifier.fillMaxWidth(), color = if (queue != null) c.greenSoft else c.surface) {
                Text(house, style = Type.h2, color = c.ink)
                if (houseQueues == null || houseQueues.size == 1) {
                    Text(tr("Черга ${queue ?: "—"} · з переліку обленерго", "Очередь ${queue ?: "—"} · из списка облэнерго", "Queue ${queue ?: "—"} · from the oblenergo list"), style = Type.bodyBold, color = c.greenInk)
                } else {
                    Text(tr("Будинок є в переліках кількох черг (різні під'їзди або лінії). Оберіть свою:", "Дом есть в списках нескольких очередей (разные подъезды или линии). Выберите свою:", "The building is listed under several queues (different entrances or lines). Choose yours:"), style = Type.small, color = c.ink2)
                    QueueGrid(houseQueues, queue) { q -> onPick(house, q) }
                }
                Text(tr("Інший будинок", "Другой дом", "Another building"), style = Type.bodyBold, color = c.accent,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onPick(null, null) }.padding(vertical = 6.dp))
            }
        }
        idx != null && !manual -> {
            Text(if (idx.places) tr("Знайдіть свій будинок: введіть населений пункт і вулицю. Черга підтягнеться сама з переліку обленерго.", "Найдите свой дом: введите населённый пункт и улицу. Очередь подтянется сама из списка облэнерго.", "Find your building: enter the town and street. The queue will be filled in from the oblenergo list.")
                else tr("Знайдіть свій будинок — черга підтягнеться сама з переліку обленерго.", "Найдите свой дом — очередь подтянется сама из списка облэнерго.", "Find your building: the queue will be filled in from the oblenergo list."), style = Type.body, color = c.ink2)
            SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
                HouseAddressPicker(idx, cancelLabel = tr("Вручну", "Вручную", "Manually"), onCancel = { manual = true }) { a ->
                    val qs = idx.queuesFor(a)
                    onPick(a, qs?.singleOrNull())
                    if (qs == null) manual = true
                }
            }
            Text(tr("Не знайшли свій будинок? Оберіть чергу вручну →", "Не нашли свой дом? Выберите очередь вручную →", "Can't find your building? Choose the queue manually →"), style = Type.smallBold, color = c.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { manual = true }.padding(vertical = 6.dp))
        }
        loading && idx == null -> Text(tr("Завантажуємо перелік адрес…", "Загружаем список адресов…", "Loading the address list…"), style = Type.body, color = c.muted)
        else -> {
            Text(if (idx != null) tr("Оберіть свою чергу.", "Выберите свою очередь.", "Choose your queue.")
                else tr("Для цієї області переліку будинків у нас поки немає. Оберіть свою чергу — її можна дізнатися на сайті обленерго.",
                    "Для этой области списка домов у нас пока нет. Выберите свою очередь — её можно узнать на сайте облэнерго.", "We do not have a building list for this oblast yet. Choose your queue: you can find it on the oblenergo website."), style = Type.body, color = c.ink2)
            if (repo.summary(region) == null) {
                Text(tr("Графіки для цієї області ми ще не збираємо. Щойно джерело запрацює, графік з'явиться сам.",
                    "Графики для этой области мы ещё не собираем. Как только источник заработает, график появится сам.", "We do not collect schedules for this oblast yet. As soon as the source works, the schedule will appear by itself."), style = Type.small, color = c.ink2)
            }
            SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
                Text(tr("Ваша черга", "Ваша очередь", "Your queue"), style = Type.section, color = c.ink)
                QueueGrid(repo.queues(region), queue) { q -> onPick(null, q) }
            }
            LookupUrls[region]?.let { url ->
                Text(tr("Не знаєте чергу? Дізнайтеся за адресою на сайті оператора →", "Не знаете очередь? Узнайте по адресу на сайте оператора →", "Don't know your queue? Look it up by address on the operator's website →"), style = Type.smallBold, color = c.accent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }.padding(vertical = 6.dp))
            }
            if (idx != null) Text(tr("← Пошук будинку", "← Поиск дома", "← Building search"), style = Type.smallBold, color = c.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { manual = false }.padding(vertical = 6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueueGrid(queues: List<String>, selected: String?, onPick: (String) -> Unit) {
    val c = Svetlo.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        queues.forEach { q ->
            val on = q == selected
            Box(Modifier.widthIn(min = 56.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(if (on) c.accent else c.surface2).clickable { onPick(q) }, contentAlignment = Alignment.Center) {
                Text(q, style = Type.bodyBold, color = if (on) c.onAccent else c.ink, modifier = Modifier.padding(horizontal = 10.dp))
            }
        }
    }
}

@Composable
private fun PageWelcome(lang: Lang, onLang: (Lang) -> Unit) {
    val c = Svetlo.colors
    val float = rememberInfiniteTransition(label = "f").animateFloat(0f, -6f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "y")
    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { translationY = float.value * density }) { StatusOrb(Status.Yellow, c.yellowSoft, Bolt, size = 190.dp) }
    }
    Text(tr("Знайте заздалегідь, коли буде світло", "Знайте заранее, когда будет свет", "Know in advance when you'll have power"), style = Type.display, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Text(tr("Графіки, аварії та блекаути для вашого будинку. Нагадаємо до відключення і повідомимо, коли світло повернеться.", "Графики, аварии и блэкауты по вашему дому. Напомним до отключения и сообщим, когда свет вернётся.", "Schedules, emergencies and blackouts for your building. We will remind you before an outage and tell you when power is back."), style = Type.body, color = c.ink2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Lang.entries.forEachIndexed { i, l ->
            if (i > 0) Box(Modifier.width(8.dp))
            val sel = l == lang
            Box(Modifier.clip(RoundedCornerShape(50)).clickable { onLang(l) }) {
                Pill(l.title, bg = if (sel) c.inverse else c.surface, fg = if (sel) c.onInverse else c.ink2, border = if (sel) null else c.line)
            }
        }
    }
}

@Composable
private fun PageNotifications(addr: Address) {
    val c = Svetlo.colors
    val items = listOf(
        Triple(tr("Через 15 хвилин відключення", "Через 15 минут отключение", "Outage in 15 minutes"), "16:00–20:00 · ${addr.labelName}", Status.Yellow),
        Triple(tr("Світло мають увімкнути", "Свет должны включить", "Power should be back"), tr("За графіком о 20:00 · ${addr.labelName}", "По графику в 20:00 · ${addr.labelName}", "By schedule at 20:00 · ${addr.labelName}"), Status.Green),
        Triple(tr("Графік змінився", "График изменился", "Schedule changed"), tr("Завтра на 2 години більше", "Завтра на 2 часа больше", "Tomorrow 2 hours more"), c.accent),
    )
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEachIndexed { i, (t, sub, col) ->
            val a = remember { Animatable(0f) }
            LaunchedEffect(Unit) { a.animateTo(1f, tween(500, delayMillis = 100 + i * 200)) }
            Row(
                Modifier.fillMaxWidth().graphicsLayer { alpha = a.value; translationY = (1f - a.value) * -20.dp.toPx() }
                    .clip(RoundedCornerShape(20.dp)).background(c.surface).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF16181D)), contentAlignment = Alignment.Center) { Icon(Bolt, null, tint = col, modifier = Modifier.size(20.dp)) }
                Column { Text(t, style = Type.bodyBold, color = c.ink); Text(sub, style = Type.small, color = c.muted) }
            }
        }
    }
    Text(tr("Не пропустіть відключення", "Не пропустите отключение", "Don't miss an outage"), style = Type.display, color = c.ink)
    Text(tr("Попередимо заздалегідь, повідомимо, коли світло повернеться і коли обленерго змінить графік.", "Предупредим заранее, сообщим, когда свет вернётся, и когда облэнерго изменит график.", "We will warn you in advance, tell you when power is back, and when the oblenergo changes the schedule."), style = Type.body, color = c.ink2)
}
