package ua.svetlo.monitor.ui.screens

import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.data.OfficialLinks
import ua.svetlo.monitor.ui.components.BackupLinkChips
import ua.svetlo.monitor.data.Lang
import ua.svetlo.monitor.data.withoutOblast

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Widgets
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.svetlo.monitor.data.Address
import ua.svetlo.monitor.data.MapAssets
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.OutageType
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.between
import ua.svetlo.monitor.data.formatDuration
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.ui.LocalWindow
import ua.svetlo.monitor.ui.Routes
import ua.svetlo.monitor.ui.components.BackHeader
import ua.svetlo.monitor.ui.components.DayBar
import ua.svetlo.monitor.ui.components.Dot
import ua.svetlo.monitor.ui.components.IconTile
import ua.svetlo.monitor.ui.components.NavRow
import ua.svetlo.monitor.ui.components.Pill
import ua.svetlo.monitor.ui.components.PrimaryButton
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.components.SectionHeader
import ua.svetlo.monitor.ui.components.Segmented
import ua.svetlo.monitor.ui.components.ToggleRow
import ua.svetlo.monitor.ui.components.color
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.ThemeMode
import ua.svetlo.monitor.ui.theme.Type
import java.time.LocalDateTime

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.RegionMode
import ua.svetlo.monitor.data.DataSource
import ua.svetlo.monitor.BuildConfig
import java.time.Duration
import java.time.OffsetDateTime

/** Где узнать свою очередь по адресу: официальные страницы операторов. */
val LookupUrls = mapOf(
    "kyiv-city" to "https://www.dtek-kem.com.ua/ua/shutdowns",
    "kyiv" to "https://www.dtek-krem.com.ua/ua/shutdowns",
    "dnipropetrovsk" to "https://www.dtek-dnem.com.ua/ua/shutdowns",
    "odessa" to "https://www.dtek-oem.com.ua/ua/shutdowns",
    "lviv" to "https://poweron.loe.lviv.ua/",
    "zaporizhia" to "https://www.zoe.com.ua/",
    "zhytomyr" to "https://www.ztoe.com.ua/unhooking-search.php",
    "mykolaiv" to "https://off.energy.mk.ua/",
    "kirovohrad" to "https://kiroe.com.ua/energy/plan",
    "rivne" to "https://www.roe.vsei.ua/disconnections",
    "khmelnytskyi" to "https://hoe.com.ua/page/pogodinni-vidkljuchennja",
    "cherkasy" to "https://www.cherkasyoblenergo.com/",
    "kharkiv" to "https://oblenergo.kharkiv.ua/",
    "ivano-frankivsk" to "https://www.oe.if.ua/",
    "ternopil" to "https://www.toe.com.ua/",
    "sumy" to "https://www.soe.com.ua/consumers/shutdowns",
    "chernihiv" to "https://www.energy.cn.ua/",
    "chernivtsi" to "https://oblenergo.cv.ua/shutdowns/",
    "volyn" to "https://energy.volyn.ua/",
    "zakarpattia" to "https://zakarpat.energy/",
    "vinnytsia" to "https://www.voe.com.ua/",
    "poltava" to "https://www.poe.pl.ua/disconnection/power-outages/",
    "kherson" to "https://www.ksoe.com.ua/",
    "donetsk" to "https://www.dtek-dem.com.ua/ua/shutdowns",
)

/** «5 хв тому» для времени обновления. */
fun ago(t: OffsetDateTime?): String {
    if (t == null) return tr("ще не оновлювалось", "ещё не обновлялось", "not updated yet")
    val m = Duration.between(t, OffsetDateTime.now()).toMinutes().coerceAtLeast(0)
    return when {
        m < 1 -> tr("щойно", "только что", "just now")
        m < 60 -> tr("$m хв тому", "$m мин назад", "$m min ago")
        m < 24 * 60 -> tr("${m / 60} год тому", "${m / 60} ч назад", "${m / 60} h ago")
        else -> tr("${m / 1440} дн тому", "${m / 1440} дн назад", "${m / 1440} d ago")
    }
}

@Composable
fun MoreScreen(s: Settings, nav: (String) -> Unit, update: ((Settings) -> Settings) -> Unit) {
    val c = Svetlo.colors
    val w = LocalWindow.current
    val ctx = LocalContext.current
    val feedbackBadge = remember { ua.svetlo.monitor.data.Feedback.unseen(ctx) }.let { n -> if (n > 0) tr("нова відповідь", "новый ответ", "new reply") else "" }
    val tools: @Composable () -> Unit = {
        SCard(Modifier.fillMaxWidth(), radius = 22.dp, padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
            val rows = listOf(
                Triple(tr("Мої адреси", "Мои адреса", "My addresses"), "${s.addresses.size}", Routes.Addresses) to (Icons.Rounded.Home to (Status.Green to c.greenSoft)),
                Triple(tr("Встигну?", "Успею?", "Will I make it?"), tr("прання, бойлер…", "стирка, бойлер…", "laundry, water heater…"), Routes.Windows) to (Bolt to (Status.Yellow to c.yellowSoft)),
                Triple(tr("Області і джерела даних", "Области и источники данных", "Oblasts and data sources"), "", Routes.Sources) to (Icons.Rounded.Public to (c.accent to c.accentSoft)),
                Triple(tr("Віджет", "Виджет", "Widget"), "", Routes.Widgets) to (Icons.Rounded.Widgets to (Status.Blue to Color(0x223B82F6))),
                Triple(tr("Написати відгук", "Написать отзыв", "Send feedback"), feedbackBadge, Routes.feedback()) to (Icons.Rounded.Feedback to (Status.Orange to Color(0x22F97316))),
            )
            rows.forEachIndexed { i, (r, ic) ->
                NavRow(r.first, r.second.ifEmpty { null }, divider = i < rows.lastIndex, leading = { IconTile(ic.first, ic.second.first, ic.second.second, 32.dp) }) { nav(r.third) }
            }
        }
    }
    val settings: @Composable () -> Unit = {
        SCard(Modifier.fillMaxWidth(), radius = 22.dp, padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
            NavRow(tr("Сповіщення", "Уведомления", "Notifications"), if (s.remindMinutes > 0) tr("за ${s.remindMinutes} хв", "за ${s.remindMinutes} мин", "${s.remindMinutes} min before") else tr("вимк.", "выкл.", "off")) { nav(Routes.Notif) }
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Мова", "Язык", "Language"), style = Type.bodyBold, color = c.ink)
                Segmented(Lang.entries.map { it.title }, s.lang.ordinal, { i -> update { it.copy(lang = Lang.entries[i]) } }, Modifier.fillMaxWidth())
            }
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Тема", "Тема", "Theme"), style = Type.bodyBold, color = c.ink)
                Segmented(listOf(tr("Системна", "Системная", "System"), tr("Світла", "Светлая", "Light"), tr("Темна", "Тёмная", "Dark")), s.theme.ordinal, { i -> update { it.copy(theme = ThemeMode.entries[i]) } }, Modifier.fillMaxWidth())
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
            ToggleRow(tr("Великий шрифт", "Крупный шрифт", "Large text"), tr("Спрощена головна, великі кнопки", "Упрощённая главная, крупные кнопки", "Simplified home screen, large buttons"), s.largeText, { on -> update { it.copy(largeText = on) } })
        }
    }
    val about: @Composable () -> Unit = {
        val visicomUa = if (BuildConfig.OWN_DATA) "" else " Адреси будинків, яких немає в OpenStreetMap: © АТ «Візіком» (Visicom), з дозволу компанії."
        val visicomRu = if (BuildConfig.OWN_DATA) "" else " Адреса домов, которых нет в OpenStreetMap: © АО «Визиком» (Visicom), с разрешения компании."
        val visicomEn = if (BuildConfig.OWN_DATA) "" else " Addresses of buildings missing from OpenStreetMap: © Visicom JSC, with the company's permission."
        Text(
            tr("Світлячок ${BuildConfig.VERSION_NAME}. Графіки — з сайтів і каналів обленерго; для ДТЕК резервне джерело — outage-data-ua (MIT). Мапа областей: @svg-maps/ukraine (CC BY 4.0). Контури будинків: © учасники OpenStreetMap (ODbL).${visicomUa} Шрифти Onest і Manrope (OFL).",
                "Светлячок ${BuildConfig.VERSION_NAME}. Графики — с сайтов и каналов облэнерго; для ДТЭК запасной источник — outage-data-ua (MIT). Карта областей: @svg-maps/ukraine (CC BY 4.0). Контуры домов: © участники OpenStreetMap (ODbL).${visicomRu} Шрифты Onest и Manrope (OFL).",
                "Svitlyachok ${BuildConfig.VERSION_NAME}. Schedules come from oblenergo websites and channels; for DTEK the backup source is outage-data-ua (MIT). Oblast map: @svg-maps/ukraine (CC BY 4.0). Building outlines: © OpenStreetMap contributors (ODbL).${visicomEn} Onest and Manrope fonts (OFL)."),
            style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted,
        )
    }
    if (w.twoPane) {
        Row(Modifier.fillMaxSize().padding(horizontal = w.gutter), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(tr("Ще", "Ещё", "More"), style = Type.h1, color = c.ink); ua.svetlo.monitor.ui.components.UpdateBanner(); tools(); about()
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.height(30.dp)); settings()
            }
        }
    } else ScreenColumn { Text(tr("Ще", "Ещё", "More"), style = Type.h1, color = c.ink); ua.svetlo.monitor.ui.components.UpdateBanner(); tools(); settings(); about() }
}

/** Цвет и подпись статуса адреса для карточек. */
@Composable
fun stateLook(st: ua.svetlo.monitor.data.NowState): Pair<Color, String> = when {
    st.type == OutageType.Blackout -> Status.Black to tr("Блекаут", "Блэкаут", "Blackout")
    st.type == OutageType.Emergency -> Status.Red to tr("Аварійні", "Аварийные", "Emergency")
    st.lightOn == null -> Status.NoData to tr("Немає графіка", "Нет графика", "No schedule")
    st.lightOn -> Status.Green to tr("Світло є", "Свет есть", "Power on")
    else -> Status.Yellow to tr("Світла немає", "Света нет", "No power")
}

@Composable
fun AddressesScreen(repo: OutageRepository, s: Settings, now: LocalDateTime, onBack: () -> Unit, update: ((Settings) -> Settings) -> Unit, draft: Address? = null) {
    val c = Svetlo.colors
    var editing by remember { mutableStateOf<Address?>(null) }
    // draft — дом с карты без известной очереди: сразу открываем новый адрес с ним.
    val newDraft = remember { draft }
    var adding by remember { mutableStateOf(newDraft != null) }
    ScreenColumn {
        BackHeader(tr("Мої адреси", "Мои адреса", "My addresses"), tr("Світло у вас і в близьких", "Свет у вас и у близких", "Power for you and your loved ones"), onBack)
        s.addresses.forEach { a ->
            val st = repo.now(a.region, a.queue, now)
            val on = a.id == s.selectedId
            if (editing?.id == a.id) {
                AddressEditor(repo, a, onCancel = { editing = null }) { na -> update { it.copy(addresses = it.addresses.map { x -> if (x.id == a.id) na else x }) }; editing = null }
                return@forEach
            }
            SCard(Modifier.fillMaxWidth().then(if (on) Modifier.border(2.dp, c.accent, RoundedCornerShape(22.dp)) else Modifier), radius = 22.dp, padding = PaddingValues(16.dp),
                onClick = { update { it.copy(selectedId = a.id) }; onBack() }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val (col, label) = stateLook(st)
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(col), contentAlignment = Alignment.Center) {
                        Icon(if (st.lightOn == true) Bolt else BoltOff, null, tint = if (col == Status.Yellow || col == Status.NoData) Color(0xFF16181D) else Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(a.labelName, style = Type.bodyBold, color = c.ink)
                        Text(listOf(a.cityName, a.street.shortStreet(), tr("черга ${a.queue}", "очередь ${a.queue}", "queue ${a.queue}")).filter { it.isNotBlank() }.joinToString(" · "), style = Type.small, color = c.muted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(label, style = Type.smallBold, color = c.ink)
                        st.nextChange?.let { Text((if (st.lightOn == true) tr("до ", "до ", "until ") else tr("увімкнуть ", "включат ", "back on ")) + it.hm(), style = Type.caption, color = c.muted) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { editing = a }.padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Edit, null, tint = c.muted, modifier = Modifier.size(16.dp)); Text(tr("Змінити", "Изменить", "Change"), style = Type.caption, color = c.muted)
                    }
                    if (s.addresses.size > 1) {
                        Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { update { st2 -> st2.copy(addresses = st2.addresses.filter { it.id != a.id }, selectedId = if (st2.selectedId == a.id) st2.addresses.first { it.id != a.id }.id else st2.selectedId) } }.padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Rounded.Delete, null, tint = c.muted, modifier = Modifier.size(16.dp)); Text(tr("Видалити", "Удалить", "Delete"), style = Type.caption, color = c.muted)
                        }
                    }
                }
            }
        }
        if (adding) {
            AddressEditor(repo, newDraft, onCancel = { adding = false }) { addr ->
                val na = addr.copy(id = "a" + System.currentTimeMillis())
                update { it.copy(addresses = it.addresses + na, selectedId = if (newDraft != null) na.id else it.selectedId) }
                adding = false
            }
        } else {
            PrimaryButton(tr("+ Додати адресу", "+ Добавить адрес", "+ Add address"), { adding = true }, Modifier.fillMaxWidth(), outlined = true)
        }
    }
}

/**
 * Выбор адреса: область → очередь (+ необязательные подпись и улица).
 * Очередь пока выбирает человек: базу «адрес → очередь» по всем областям собираем отдельно.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddressEditor(repo: OutageRepository, initial: Address?, compact: Boolean = false, onCancel: (() -> Unit)? = null, onDone: (Address) -> Unit) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    var region by remember { mutableStateOf(initial?.region) }
    var queue by remember { mutableStateOf(initial?.queue?.ifEmpty { null }) }
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var street by remember { mutableStateOf(initial?.street ?: "") }
    var city by remember { mutableStateOf(initial?.city?.takeIf { it.isNotBlank() }) }
    var showAll by remember { mutableStateOf(false) }
    // Поиск дома в списках облэнерго (как при первом запуске): очередь подставляется сама.
    var picking by remember { mutableStateOf(false) }
    var houseQueues by remember { mutableStateOf<List<String>?>(null) }
    val ver by repo.version.collectAsState()
    region?.let { r -> LaunchedEffect(r) { repo.refreshAddresses(r) } }
    val idx = remember(ver, region) { region?.let { repo.addresses(it) } }
    val regions = repo.regions().filter { it.id != "crimea" && it.id != "luhansk" }
    SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
        Text(tr("1. Область", "1. Область", "1. Oblast"), style = Type.section, color = c.ink)
        val withData = regions.filter { it.hasData }
        val shown = if (showAll || region != null && withData.none { it.id == region }) regions else withData
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { r ->
                val on = r.id == region
                Pill(r.name.withoutOblast(), bg = if (on) c.inverse else c.surface, fg = if (on) c.onInverse else if (r.hasData) c.ink else c.muted,
                    border = if (on) null else c.line, dot = if (r.hasData) null else Status.NoData,
                    onClick = { if (region != r.id) { region = r.id; queue = null; city = null; houseQueues = null; picking = false } })
            }
            if (!showAll && shown.size < regions.size) Pill(tr("Інші області…", "Другие области…", "Other oblasts…"), fg = c.accent, border = c.line, onClick = { showAll = true })
        }
        region?.let { rid ->
            if (repo.summary(rid) == null) {
                Text(tr("Для цієї області ми ще не збираємо графіки. Ви можете зберегти адресу — щойно джерело запрацює, графік з'явиться сам.",
                    "Для этой области мы ещё не собираем графики. Можно сохранить адрес — как только источник заработает, график появится сам.", "We do not collect schedules for this oblast yet. You can save the address: as soon as the source works, the schedule will appear by itself."), style = Type.small, color = c.ink2)
            }
            Box(Modifier.height(6.dp))
            if (idx != null) {
                if (picking) {
                    HouseAddressPicker(idx, street.ifBlank { null }, onCancel = { picking = false }) { a ->
                        picking = false
                        street = a
                        city = idx.placeOf(a) ?: LiveRepository.RegionCity[rid]
                        val qs = idx.queuesFor(a)
                        houseQueues = qs
                        queue = qs?.singleOrNull() ?: queue?.takeIf { qs == null || it in qs }
                    }
                } else {
                    Text(if (houseQueues != null) tr("Будинок: $street", "Дом: $street", "Building: $street") else tr("Знайти свій будинок у переліку обленерго →", "Найти свой дом в списке облэнерго →", "Find your building in the oblenergo list →"),
                        style = Type.smallBold, color = c.accent,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { picking = true }.padding(vertical = 6.dp))
                }
            }
            Text(tr("2. Ваша черга", "2. Ваша очередь", "2. Your queue"), style = Type.section, color = c.ink)
            if ((houseQueues?.size ?: 0) > 1) Text(tr("Будинок є в переліках кількох черг (різні під'їзди або лінії). Оберіть свою.", "Дом есть в списках нескольких очередей (разные подъезды или линии). Выберите свою.", "The building is listed under several queues (different entrances or lines). Choose yours."), style = Type.small, color = c.ink2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (houseQueues ?: repo.queues(rid)).forEach { q ->
                    val on = q == queue
                    Box(Modifier.widthIn(min = 56.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(if (on) c.accent else c.surface2).clickable { queue = q }, contentAlignment = Alignment.Center) {
                        Text(q, style = Type.bodyBold, color = if (on) c.onAccent else c.ink, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                }
            }
            LookupUrls[rid]?.let { url ->
                Text(tr("Не знаєте чергу? Дізнайтеся за адресою на сайті оператора →", "Не знаете очередь? Узнайте по адресу на сайте оператора →", "Don't know your queue? Look it up by address on the operator's website →"), style = Type.smallBold, color = c.accent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }.padding(vertical = 6.dp))
            }
            if (!compact) {
                Box(Modifier.height(6.dp))
                Text(tr("3. Підпис і адреса (необов'язково)", "3. Подпись и адрес (необязательно)", "3. Label and address (optional)"), style = Type.section, color = c.ink)
                InputField(label, { label = it }, tr("Наприклад: Дім, Мама, Офіс", "Например: Дом, Мама, Офис", "For example: Home, Mom, Office"))
                InputField(street, { street = it; houseQueues = null }, tr("Вулиця і будинок", "Улица и дом", "Street and house"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            onCancel?.let { PrimaryButton(tr("Скасувати", "Отмена", "Cancel"), it, Modifier.weight(1f), outlined = true) }
            val ready = region != null && queue != null
            PrimaryButton(tr("Зберегти", "Сохранить", "Save"), {
                val r = region ?: return@PrimaryButton; val q = queue ?: return@PrimaryButton
                // Населённый пункт: из списка облэнерго или прежний (село в Прикарпатті не превращается в «Івано-Франківськ»).
                onDone(Address(initial?.id?.takeIf { it.isNotEmpty() } ?: "home", label.trim().ifEmpty { initial?.label?.takeIf { it.isNotEmpty() } ?: tr("Дім", "Дом", "Home") }, street.trim(),
                    city ?: LiveRepository.RegionCity[r] ?: "", r, q))
            }, Modifier.weight(1f), bg = if (ready) c.accent else c.track, fg = if (ready) c.onAccent else c.muted)
        }
    }
}

@Composable
fun InputField(value: String, onChange: (String) -> Unit, placeholder: String, onScreen: Boolean = false) {
    val c = Svetlo.colors
    // onScreen — поле прямо на фоне экрана, а не в карточке: белое с рамкой, иначе его не видно.
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(if (onScreen) c.surface else c.surface2)
        .then(if (onScreen) Modifier.border(1.dp, c.line, RoundedCornerShape(14.dp)) else Modifier).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, style = Type.body, color = c.muted)
        BasicTextField(value, onChange, singleLine = true, textStyle = Type.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun NotifScreen(s: Settings, onBack: () -> Unit, update: ((Settings) -> Settings) -> Unit) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    ScreenColumn {
        BackHeader(tr("Сповіщення", "Уведомления", "Notifications"), tr("Для всіх адрес", "Для всех адресов", "For all addresses"), onBack)
        if (!ua.svetlo.monitor.notify.Notifications.allowed(ctx)) {
            SCard(Modifier.fillMaxWidth(), color = c.yellowSoft) {
                Text(tr("Сповіщення вимкнені в налаштуваннях телефона", "Уведомления выключены в настройках телефона", "Notifications are turned off in phone settings"), style = Type.bodyBold, color = c.yellowInk)
                PrimaryButton(tr("Відкрити налаштування", "Открыть настройки", "Open settings"), {
                    runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, Modifier.fillMaxWidth())
            }
        }
        SCard(Modifier.fillMaxWidth()) {
            Text(tr("Нагадати до відключення", "Напомнить до отключения", "Remind before an outage"), style = Type.section, color = c.ink)
            val opts = listOf(0, 5, 15, 30, 60)
            Segmented(opts.map { if (it == 0) tr("Ні", "Нет", "None") else if (it == 60) tr("1 год", "1 ч", "1 h") else tr("$it хв", "$it мин", "$it min") }, opts.indexOf(s.remindMinutes).coerceAtLeast(0), { i -> update { it.copy(remindMinutes = opts[i]) } }, Modifier.fillMaxWidth())
            Text(tr("Нагадування приходять для всіх ваших адрес.", "Напоминания приходят для всех ваших адресов.", "Reminders come for all your addresses."), style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted)
        }
        SCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
            ToggleRow(tr("Графік змінився", "График изменился", "Schedule changed"), tr("Обленерго опублікувало новий графік", "Облэнерго опубликовало новый график", "The oblenergo published a new schedule"), s.notifyChanges, { v -> update { it.copy(notifyChanges = v) } })
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
            ToggleRow(tr("Світло увімкнуть за графіком", "Свет включат по графику", "Power back on by schedule"), tr("Коли закінчується відключення", "Когда заканчивается отключение", "When an outage ends"), s.notifyPowerBack, { v -> update { it.copy(notifyPowerBack = v) } })
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
            ToggleRow(tr("Аварійні відключення", "Аварийные отключения", "Emergency outages"), tr("Навіть у тихі години", "Даже в тихие часы", "Even during quiet hours"), s.notifyEmergency, { v -> update { it.copy(notifyEmergency = v) } })
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
            ToggleRow(tr("Тихі години 23:00–07:00", "Тихие часы 23:00–07:00", "Quiet hours 23:00–07:00"), tr("Без звуку, крім аварійних", "Без звука, кроме аварийных", "Silent, except emergency"), s.quietNight, { v -> update { it.copy(quietNight = v) } })
        }
        Text(tr("Графіки перевіряємо приблизно кожні 15 хвилин. Android може відкладати перевірку, якщо телефон в режимі економії енергії.",
            "Графики проверяем примерно каждые 15 минут. Android может откладывать проверку, если телефон в режиме экономии энергии.", "We check schedules about every 15 minutes. Android may delay the check if the phone is in battery saver mode."), style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted)
    }
}

/** Какие области покрыты, откуда данные и когда обновлялись. */
@Composable
fun SourcesScreen(repo: OutageRepository, onBack: () -> Unit) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    val regions = repo.regions().filter { it.id != "crimea" && it.id != "luhansk" }
    ScreenColumn {
        BackHeader(tr("Області і джерела", "Области и источники", "Oblasts and sources"), tr("Звідки беремо графіки", "Откуда берём графики", "Where schedules come from"), onBack)
        Text(tr("Графіки збираємо кожні 10 хвилин з офіційних сайтів і каналів обленерго. Статус задає графік; інший статус — лише коли оператор оголошує аварійні відключення.",
            "Графики собираем каждые 10 минут с официальных сайтов и каналов облэнерго. Статус задаёт график; другой статус — только когда оператор объявляет аварийные отключения.", "We collect schedules every 10 minutes from official oblenergo websites and channels. The schedule sets the status; a different status only when the operator announces emergency outages."), style = Type.small, color = c.ink2)
        val (with, without) = regions.partition { it.hasData }
        SectionHeader(tr("Є графіки · ${with.size}", "Есть графики · ${with.size}", "With schedules · ${with.size}"))
        with.forEach { r ->
            val sm = repo.summary(r.id)
            val rd = repo.region(r.id)
            SCard(Modifier.fillMaxWidth(), radius = 18.dp, padding = PaddingValues(14.dp), onClick = rd?.source?.let { src -> { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(r.type.color))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = Type.bodyBold, color = c.ink)
                        Text(listOfNotNull(sm?.operator, r.type.title).joinToString(" · "), style = Type.small, color = c.muted)
                        rd?.sourceNote?.let { Text(it, style = Type.caption, color = c.muted) }
                    }
                    Text(if (sm?.ok == false) tr("помилка", "ошибка", "error") else ago(sm?.checkedAt), style = Type.caption, color = if (sm?.ok == false) c.redInk else c.muted)
                }
                BackupLinkChips(r.id)
            }
        }
        SectionHeader(tr("Поки без даних · ${without.size}", "Пока без данных · ${without.size}", "No data yet · ${without.size}"))
        Text(tr("Сайти цих обленерго недоступні для нашого збирача або публікують графіки картинками. Додаємо їх по черзі.",
            "Сайты этих облэнерго недоступны для нашего сборщика или публикуют графики картинками. Добавляем их по очереди.", "The websites of these oblenergos are unavailable to our collector or publish schedules as images. We are adding them one by one."), style = Type.small, color = c.ink2)
        Text(without.joinToString(", ") { it.name.withoutOblast() }, style = Type.small, color = c.muted)
        without.filter { OfficialLinks.of(it.id).isNotEmpty() }.forEach { r ->
            SCard(Modifier.fillMaxWidth(), radius = 18.dp, padding = PaddingValues(14.dp)) {
                Text(r.name, style = Type.bodyBold, color = c.ink)
                BackupLinkChips(r.id)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetsScreen(repo: OutageRepository, s: Settings, now: LocalDateTime, onBack: () -> Unit) {
    val c = Svetlo.colors
    val st = repo.now(s.selected.region, s.selected.queue, now)
    val today = repo.schedule(s.selected.region, s.selected.queue, now.toLocalDate())
    val (col, label) = stateLook(st)
    ScreenColumn {
        BackHeader(tr("Віджет", "Виджет", "Widget"), tr("Світло на головному екрані", "Свет на главном экране", "Power on your home screen"), onBack)
        Text(tr("Затисніть порожнє місце на головному екрані → Віджети → Світлячок. Віджет показує обрану адресу і оновлюється разом із графіками.",
            "Зажмите пустое место на главном экране → Виджеты → Светлячок. Виджет показывает выбранный адрес и обновляется вместе с графиками.", "Long-press an empty spot on the home screen → Widgets → Svitlyachok. The widget shows the selected address and updates together with the schedules."), style = Type.small, color = c.ink2)
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot(col, 10.dp)
                Text("${s.selected.labelName} · ${s.selected.queue}", style = Type.bodyBold, color = c.ink, modifier = Modifier.weight(1f))
                Text(label, style = Type.smallBold, color = c.ink2)
            }
            Text(st.nextChange?.let { (if (st.lightOn == true) tr("Вимкнуть о ", "Выключат в ", "Off at ") else tr("Увімкнуть о ", "Включат в ", "On at ")) + it.hm() + " · " + formatDuration(between(now, it)) } ?: "", style = Type.small, color = c.muted)
            DayBar(today.slots, height = 22.dp, nowFraction = (now.hour * 60 + now.minute) / 1440f)
        }
    }
}

/**
 * «Написати відгук»: тема, текст і (за згодою) що застосунок показував для адреси. Автор відповідає в Telegram,
 * відповідь з'являється тут у «Мої відгуки» і приходить сповіщенням. На відповідь можна відповісти.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedbackScreen(repo: OutageRepository, s: Settings, now: LocalDateTime, kind: String? = null, onBack: () -> Unit) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val fb = ua.svetlo.monitor.data.Feedback
    val draft = remember { fb.draft(ctx) }
    var topic by remember { mutableStateOf(if (kind != null) ua.svetlo.monitor.data.Feedback.Kind.of(kind) else draft.second) }
    var text by remember { mutableStateOf(draft.first) }
    var contact by remember { mutableStateOf("") }
    var attach by remember { mutableStateOf(topic.attachByDefault) }
    var replyTo by remember { mutableStateOf<ua.svetlo.monitor.data.Feedback.Item?>(null) }
    var sending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ua.svetlo.monitor.data.Feedback.Result?>(null) }
    var items by remember { mutableStateOf(fb.cached(ctx)) }
    var loading by remember { mutableStateOf(true) }
    val seenBefore = remember { items.sumOf { it.replies.size } - fb.unseen(ctx) }
    val context = remember(s.selected, now.hour) { runCatching { fb.context(repo, s.selected, now) }.getOrDefault(emptyMap()) }
    suspend fun reload() {
        fb.mine(ctx)?.let { items = it; fb.markSeen(ctx, it) }
        loading = false
    }
    LaunchedEffect(Unit) { fb.markSeen(ctx, items); reload() }

    // Есть непрочитанные ответы (пришли по уведомлению) — показываем разговоры над формой.
    val freshFirst = remember { fb.unseen(ctx) > 0 }
    val myList: @Composable () -> Unit = {
        if (items.isNotEmpty() || loading) {
                Text(tr("Мої відгуки", "Мои отзывы", "My feedback"), style = Type.h2, color = c.ink, modifier = Modifier.padding(top = 10.dp))
                if (items.isEmpty()) Text(tr("Завантажуємо…", "Загружаем…", "Loading…"), style = Type.small, color = c.muted)
                // Сначала разговоры: свой отзыв, ответы автора, свои ответы на них.
                val roots = items.filter { it.parent == null || items.none { p -> p.id == it.parent } }
                var counted = 0
                roots.forEach { root ->
                    val thread = listOf(root) + items.filter { it.parent == root.id }.sortedBy { it.id }
                    SCard(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(root.kind.title, style = Type.smallBold, color = c.ink2, modifier = Modifier.weight(1f))
                            Text(fb.date(root.created), style = Type.caption, color = c.muted)
                        }
                        thread.forEach { m ->
                            if (m !== root) Text(tr("Ви · ", "Вы · ", "You · ") + fb.date(m.created), style = Type.caption, color = c.muted)
                            Text(m.text, style = Type.body, color = c.ink, maxLines = 6)
                            m.replies.forEach { r ->
                                val fresh = counted++ >= seenBefore
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.accentSoft).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(tr("Відповідь автора", "Ответ автора", "Author's reply"), style = Type.smallBold, color = c.accent)
                                        if (fresh) { Dot(c.accent, 7.dp); Text(tr("нова", "новый", "new"), style = Type.smallBold, color = c.accent) }
                                    }
                                    Text(r.text, style = Type.body, color = c.ink)
                                    Text(fb.date(r.at), style = Type.caption, color = c.muted)
                                }
                            }
                        }
                        if (thread.any { it.replies.isNotEmpty() }) {
                            Text(tr("Відповісти", "Ответить", "Reply"), style = Type.smallBold, color = c.accent,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { replyTo = root; result = null }.padding(vertical = 6.dp, horizontal = 2.dp))
                        } else Text(tr("Чекає на відповідь", "Ждёт ответа", "Awaiting reply"), style = Type.caption, color = c.muted)
                    }
                }
            }
    }
    ScreenColumn {
        BackHeader(tr("Написати відгук", "Написать отзыв", "Send feedback"), tr("Автор читає кожен і відповідає тут", "Автор читает каждый и отвечает здесь", "The author reads every message and replies here"), onBack)
        if (freshFirst) myList()
        if (result == ua.svetlo.monitor.data.Feedback.Result.Ok) {
            SCard(Modifier.fillMaxWidth(), color = c.greenSoft) {
                Text(tr("Дякуємо! Відгук надіслано.", "Спасибо! Отзыв отправлен.", "Thank you! Feedback sent."), style = Type.bodyBold, color = c.greenInk)
                Text(tr("Відповідь з'явиться нижче, у «Мої відгуки», і прийде сповіщенням.", "Ответ появится ниже, в «Мои отзывы», и придёт уведомлением.", "The reply will appear below, in «My feedback», and will come as a notification."), style = Type.small, color = c.greenInk)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(tr("Написати ще", "Написать ещё", "Write another"), { result = null; replyTo = null }, Modifier.weight(1f), outlined = true)
                PrimaryButton(tr("Готово", "Готово", "Done"), onBack, Modifier.weight(1f))
            }
        } else {
            val reTo = replyTo
            if (reTo != null) {
                SCard(Modifier.fillMaxWidth(), color = c.accentSoft, padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Відповідь на ваш відгук", "Ответ на ваш отзыв", "Reply to your feedback"), style = Type.smallBold, color = c.accent, modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.Close, tr("Скасувати", "Отменить", "Cancel"), tint = c.accent, modifier = Modifier.size(32.dp).clip(CircleShape).clickable { replyTo = null }.padding(6.dp))
                    }
                    Text("«${reTo.text.take(120)}»", style = Type.small, color = c.ink2, maxLines = 2)
                }
            } else {
                Text(tr("Про що відгук?", "О чём отзыв?", "What is it about?"), style = Type.bodyBold, color = c.ink)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ua.svetlo.monitor.data.Feedback.Kind.entries.forEach { k ->
                        val on = k == topic
                        Pill(k.title, bg = if (on) c.inverse else c.surface, fg = if (on) c.onInverse else c.ink, border = if (on) null else c.line,
                            onClick = { if (topic != k) { topic = k; attach = k.attachByDefault; fb.saveDraft(ctx, text, k) } })
                    }
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 150.dp).clip(RoundedCornerShape(14.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(14.dp)) {
                if (text.isEmpty()) Text(if (reTo != null) tr("Ваша відповідь", "Ваш ответ", "Your reply") else topic.hint, style = Type.body, color = c.muted)
                BasicTextField(text, { text = it.take(fb.MAX); fb.saveDraft(ctx, text, topic) }, textStyle = Type.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth().heightIn(min = 122.dp))
            }
            if (reTo == null && context.isNotEmpty()) {
                SCard(Modifier.fillMaxWidth(), color = c.surface, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    ToggleRow(tr("Додати адресу і що показує застосунок", "Добавить адрес и что показывает приложение", "Add my address and what the app shows"),
                        tr("Так автор швидше знайде помилку", "Так автор быстрее найдёт ошибку", "This helps the author find the error faster"), attach, { attach = it })
                    if (attach) Text(fb.contextLines(context).joinToString("\n"), style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.ink2, modifier = Modifier.padding(bottom = 10.dp))
                }
            }
            if (reTo == null) InputField(contact, { contact = it.take(100) }, tr("Telegram або email (необов'язково)", "Telegram или email (необязательно)", "Telegram or email (optional)"), onScreen = true)
            when (result) {
                ua.svetlo.monitor.data.Feedback.Result.TooMany -> Text(tr("Забагато відгуків за добу. Спробуйте завтра.", "Слишком много отзывов за сутки. Попробуйте завтра.", "Too many messages today. Please try tomorrow."), style = Type.small, color = c.redInk)
                ua.svetlo.monitor.data.Feedback.Result.Failed -> Text(tr("Не вдалося надіслати. Текст збережено — перевірте інтернет і спробуйте ще раз.", "Не удалось отправить. Текст сохранён — проверьте интернет и попробуйте ещё раз.", "Could not send. The text is saved: check your internet connection and try again."), style = Type.small, color = c.redInk)
                else -> {}
            }
            val ready = text.trim().length >= 3 && !sending
            PrimaryButton(if (sending) tr("Надсилаємо…", "Отправляем…", "Sending…") else tr("Надіслати", "Отправить", "Send"), {
                if (!ready) return@PrimaryButton
                sending = true
                scope.launch {
                    val r = fb.send(ctx, text, if (reTo != null) "" else contact, s.selected.region, topic,
                        context.takeIf { attach && reTo == null }, reTo?.id)
                    if (r == ua.svetlo.monitor.data.Feedback.Result.Ok) { text = ""; contact = ""; fb.saveDraft(ctx, "", ua.svetlo.monitor.data.Feedback.Kind.Other); reload() }
                    result = r
                    sending = false
                }
            }, Modifier.fillMaxWidth(), bg = if (ready) c.accent else c.divider, fg = if (ready) c.onAccent else c.muted)
            Text(tr("Разом з текстом надсилаємо тему, версію застосунку, область і модель телефона, а з галочкою — ще адресу, чергу і графік, який ви бачите. Більше нічого.",
                "Вместе с текстом отправляем тему, версию приложения, область и модель телефона, а с галочкой — ещё адрес, очередь и график, который вы видите. Больше ничего.", "Along with the text we send the topic, app version, oblast and phone model, and with the checkbox also the address, queue and the schedule you see. Nothing else."), style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted)
        }

        if (!freshFirst) myList()
    }
}
