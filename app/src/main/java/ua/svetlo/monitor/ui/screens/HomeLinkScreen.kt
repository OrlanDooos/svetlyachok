package ua.svetlo.monitor.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.svetlo.monitor.data.HomeLink
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.notify.HomeWatch
import ua.svetlo.monitor.notify.Sensor
import ua.svetlo.monitor.ui.components.BackHeader
import ua.svetlo.monitor.ui.components.Dot
import ua.svetlo.monitor.ui.components.IconTile
import ua.svetlo.monitor.ui.components.PrimaryButton
import ua.svetlo.monitor.ui.components.ReliabilityCard
import ua.svetlo.monitor.ui.components.SCard
import ua.svetlo.monitor.ui.theme.Status
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type
import java.time.LocalDateTime

private fun dotColor(h: HomeLink.Home): Color = when {
    h.lost && h.power -> Status.Orange
    h.power -> Status.Green
    else -> Status.Red
}

private fun view(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun share(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** На главной: дома, за которыми следит телефон, — отдельно от статуса по графику. Ничего не подключено — ничего не показываем. */
@Composable
fun HomeLinkCards(now: LocalDateTime, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val c = Svetlo.colors
    val homes by HomeLink.watched(ctx).collectAsState()
    homes.orEmpty().forEach { h ->
        SCard(Modifier.fillMaxWidth(), radius = 22.dp, padding = PaddingValues(16.dp), onClick = onOpen) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Dot(dotColor(h), 12.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${h.name} · ${tr("за фактом", "по факту", "actual")}", style = Type.caption, color = c.muted)
                    Text(HomeLink.title(h), style = Type.bodyBold, color = c.ink)
                    Text(HomeLink.details(h, now), style = Type.small, color = c.ink2)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.muted, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
fun HomeLinkScreen(now: LocalDateTime, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = Svetlo.colors
    val sensor by Sensor.state(ctx).collectAsState()
    val homes by HomeLink.watched(ctx).collectAsState()
    LaunchedEffect(Unit) { runCatching { HomeWatch.run(ctx) } }
    ScreenColumn {
        BackHeader(tr("Світло за фактом", "Свет по факту", "Actual power"), tr("Чи є світло вдома насправді", "Есть ли свет дома на самом деле", "Whether the power is really on at home"), onBack)
        sensor?.let { SensorCard(it, now) }
        homes.orEmpty().forEach { WatchedCard(it, now) }
        WatchCard()
        if (sensor == null) NewSensorCard()
        Text(tr("Статус і графік на головному екрані, як і раніше, беремо з обленерго. На наш сервер потрапляють лише назва та «світло є / немає», без адреси.",
            "Статус и график на главном экране по-прежнему берём из облэнерго. На наш сервер попадают только название и «свет есть / нет», без адреса.",
            "The status and schedule on the home screen still come from the oblenergo. Our server only gets the name and \"power on / off\", never your address."),
            style = Type.caption.copy(fontWeight = FontWeight.Medium), color = c.muted)
    }
}

/** Этот телефон — датчик. */
@Composable
private fun SensorCard(s: Sensor.State, now: LocalDateTime) {
    val ctx = LocalContext.current
    val c = Svetlo.colors
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    // Нажали «Вимкнути» случайно: через несколько секунд кнопка возвращается к обычному виду.
    LaunchedEffect(confirm) { if (confirm) { delay(6000); confirm = false } }
    val epoch = now.atZone(ua.svetlo.monitor.data.DataSource.Kyiv).toInstant().toEpochMilli()
    val offline = epoch - s.lastOk > (if (s.power) 12 else 35) * 60_000L
    SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
        Text(tr("Цей телефон — датчик", "Этот телефон — датчик", "This phone is a sensor"), style = Type.section, color = c.ink)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Dot(if (s.power) Status.Green else Status.Red, 12.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${s.name}: " + if (s.power) tr("світло є", "свет есть", "power is on") else tr("світла немає", "света нет", "no power"), style = Type.bodyBold, color = c.ink)
                Text(HomeLink.time(s.since / 1000, now).let { tr("З $it", "С $it", "Since $it") }, style = Type.small, color = c.ink2)
            }
        }
        if (offline) Text(tr("Немає зв'язку із сервером з ${HomeLink.time(s.lastOk / 1000, now)}. Повідомимо близьких, щойно з'явиться інтернет.",
            "Нет связи с сервером с ${HomeLink.time(s.lastOk / 1000, now)}. Сообщим близким, как только появится интернет.",
            "No contact with the server since ${HomeLink.time(s.lastOk / 1000, now)}. We'll notify your family once the internet is back."), style = Type.small, color = c.redInk)
        Text(tr("Код для близьких: ${HomeLink.prettyCode(s.code)}", "Код для близких: ${HomeLink.prettyCode(s.code)}", "Code for your family: ${HomeLink.prettyCode(s.code)}"), style = Type.bodyBold, color = c.ink)
        Text(if (s.chats > 0) tr("Підписано чатів у Telegram: ${s.chats}", "Подписано чатов в Telegram: ${s.chats}", "Telegram chats subscribed: ${s.chats}")
            else tr("Надішліть посилання близьким: Telegram-бот напише їм одразу, коли світло зникне або з'явиться.", "Отправьте ссылку близким: Telegram-бот напишет им сразу, когда свет пропадёт или появится.", "Send the link to your family: the Telegram bot will message them as soon as the power goes off or comes back."),
            style = Type.small, color = c.ink2)
        PrimaryButton(tr("Надіслати близьким", "Отправить близким", "Send to family"), { share(ctx, HomeLink.shareText(s.name, s.code)) }, Modifier.fillMaxWidth())
        PrimaryButton(tr("Додати бота в сімейну групу", "Добавить бота в семейную группу", "Add the bot to a family group"), { view(ctx, HomeLink.groupLink(s.code)) }, Modifier.fillMaxWidth(), outlined = true)
        if (error) Text(tr("Не вдалося вимкнути: немає зв'язку із сервером.", "Не удалось выключить: нет связи с сервером.", "Could not turn it off: no contact with the server."), style = Type.small, color = c.redInk)
        PrimaryButton(if (confirm) tr("Точно вимкнути? Натисніть ще раз", "Точно выключить? Нажмите ещё раз", "Really turn off? Tap again") else tr("Вимкнути датчик", "Выключить датчик", "Turn the sensor off"), {
            if (!confirm) { confirm = true; error = false }
            else if (!busy) { busy = true; scope.launch { error = !Sensor.remove(ctx); busy = false; confirm = false } }
        }, Modifier.fillMaxWidth(), outlined = true)
    }
    ReliabilityCard()
}

/** Дом, за которым следит этот телефон. */
@Composable
private fun WatchedCard(h: HomeLink.Home, now: LocalDateTime) {
    val ctx = LocalContext.current
    val c = Svetlo.colors
    val scope = rememberCoroutineScope()
    SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Dot(dotColor(h), 12.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${h.name}: ${HomeLink.title(h).replaceFirstChar { it.lowercase() }}", style = Type.bodyBold, color = c.ink)
                Text(HomeLink.details(h, now), style = Type.small, color = c.ink2)
            }
        }
        if (h.log.isNotEmpty()) {
            Text(tr("Останні зміни", "Последние изменения", "Recent changes"), style = Type.caption, color = c.muted)
            h.log.takeLast(6).reversed().forEach { (on, at) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dot(if (on) Status.Green else Status.Red, 8.dp)
                    Text(if (on) tr("Світло з'явилося", "Свет появился", "Power came back") else tr("Світло зникло", "Свет пропал", "Power went off"), style = Type.small, color = c.ink, modifier = Modifier.weight(1f))
                    Text(HomeLink.time(at, now), style = Type.small, color = c.ink2)
                }
            }
        }
        PrimaryButton(tr("Отримувати в Telegram", "Получать в Telegram", "Get messages in Telegram"), { view(ctx, HomeLink.botLink(h.code)) }, Modifier.fillMaxWidth(), outlined = true)
        Text(tr("Більше не стежити", "Больше не следить", "Stop watching"), style = Type.smallBold, color = c.muted,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { scope.launch { HomeLink.remove(ctx, h.code) } }.padding(vertical = 6.dp))
    }
}

/** Ввести код чужого датчика. */
@Composable
private fun WatchCard() {
    val ctx = LocalContext.current
    val c = Svetlo.colors
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.Groups, c.accent, c.accentSoft, 40.dp)
            Text(tr("Стежити за домом", "Следить за домом", "Watch a home"), style = Type.section, color = c.ink, modifier = Modifier.weight(1f))
        }
        Text(tr("Введіть код із телефона-датчика або вставте отримане посилання. Застосунок перевіряє дім раз на 15 хвилин; Telegram-бот повідомляє одразу.",
            "Введите код с телефона-датчика или вставьте полученную ссылку. Приложение проверяет дом раз в 15 минут; Telegram-бот сообщает сразу.",
            "Enter the code from the sensor phone or paste the link you received. The app checks the home every 15 minutes; the Telegram bot messages you right away."), style = Type.small, color = c.ink2)
        InputField(text, { text = it; error = null }, "ABCDE-FGHJK")
        error?.let { Text(it, style = Type.small, color = c.redInk) }
        val code = HomeLink.parseCode(text)
        PrimaryButton(tr("Стежити", "Следить", "Watch"), {
            if (busy) return@PrimaryButton
            if (code == null) { error = tr("Код — це 10 літер і цифр, наприклад ABCDE-FGHJK.", "Код — это 10 букв и цифр, например ABCDE-FGHJK.", "The code is 10 letters and digits, for example ABCDE-FGHJK."); return@PrimaryButton }
            busy = true
            scope.launch {
                error = when (HomeLink.add(ctx, code)) {
                    HomeLink.Result.Ok -> { text = ""; null }
                    HomeLink.Result.NotFound -> tr("Датчика з таким кодом немає.", "Датчика с таким кодом нет.", "There is no sensor with this code.")
                    HomeLink.Result.Full -> tr("Можна стежити щонайбільше за ${HomeLink.MAX_WATCHED} домами.", "Можно следить не больше чем за ${HomeLink.MAX_WATCHED} домами.", "You can watch at most ${HomeLink.MAX_WATCHED} homes.")
                    else -> tr("Немає зв'язку із сервером. Спробуйте ще раз.", "Нет связи с сервером. Попробуйте ещё раз.", "No contact with the server. Try again.")
                }
                busy = false
            }
        }, Modifier.fillMaxWidth(), bg = if (code != null) c.accent else c.track, fg = if (code != null) c.onAccent else c.muted)
    }
}

/** Сделать этот телефон датчиком. */
@Composable
private fun NewSensorCard() {
    val ctx = LocalContext.current
    val c = Svetlo.colors
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(tr("Дім", "Дом", "Home")) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    SCard(Modifier.fillMaxWidth(), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.BatteryChargingFull, c.greenInk, c.greenSoft, 40.dp)
            Text(tr("Зробити цей телефон датчиком", "Сделать этот телефон датчиком", "Make this phone a sensor"), style = Type.section, color = c.ink, modifier = Modifier.weight(1f))
        }
        Text(tr("Залиште старий телефон удома на зарядці. Коли зарядка зникне, значить, зникло світло, і близькі про це дізнаються.",
            "Оставьте старый телефон дома на зарядке. Когда зарядка пропадёт, значит, пропал свет, и близкие об этом узнают.",
            "Leave an old phone at home on its charger. When charging stops, the power is off, and your family will know."), style = Type.small, color = c.ink2)
        listOf(
            tr("Зарядка — прямо в розетку, не через павербанк чи ДБЖ.", "Зарядка — прямо в розетку, не через павербанк или ИБП.", "Plug the charger straight into the wall, not a power bank or UPS."),
            tr("Мобільний інтернет на цьому телефоні: повідомимо приблизно за пів хвилини, навіть якщо роутер згасне.", "Мобильный интернет на этом телефоне: сообщим примерно за полминуты, даже если роутер погаснет.", "Mobile data on this phone: we'll notify in about half a minute, even if the router goes down."),
            tr("Лише Wi-Fi: якщо роутер згасне разом зі світлом, повідомимо приблизно за 15 хвилин.", "Только Wi-Fi: если роутер погаснет вместе со светом, сообщим примерно через 15 минут.", "Wi-Fi only: if the router goes down with the power, we'll notify in about 15 minutes."),
        ).forEach { t ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 7.dp)) { Dot(c.accent, 6.dp) }
                Text(t, style = Type.small, color = c.ink2, modifier = Modifier.weight(1f))
            }
        }
        InputField(name, { name = it.take(HomeLink.MAX_NAME); error = null }, tr("Назва: Дім, Батьки, Дача", "Название: Дом, Родители, Дача", "Name: Home, Parents, Cottage"))
        error?.let { Text(it, style = Type.small, color = c.redInk) }
        PrimaryButton(if (busy) tr("Вмикаємо…", "Включаем…", "Turning on…") else tr("Увімкнути датчик", "Включить датчик", "Turn the sensor on"), {
            if (busy) return@PrimaryButton
            if (name.isBlank()) { error = tr("Вкажіть назву.", "Укажите название.", "Enter a name."); return@PrimaryButton }
            if (!Sensor.plugged(ctx)) { error = tr("Спочатку поставте телефон на зарядку.", "Сначала поставьте телефон на зарядку.", "Put the phone on its charger first."); return@PrimaryButton }
            busy = true
            scope.launch {
                error = when (Sensor.create(ctx, name)) {
                    HomeLink.Result.Ok -> null
                    HomeLink.Result.TooMany -> tr("Забагато датчиків за добу. Спробуйте завтра.", "Слишком много датчиков за сутки. Попробуйте завтра.", "Too many sensors in one day. Try tomorrow.")
                    HomeLink.Result.Full -> tr("Вільних місць для датчиків поки немає. Напишіть нам у «Написати відгук».", "Свободных мест для датчиков пока нет. Напишите нам в «Написать отзыв».", "There are no free sensor slots yet. Let us know via \"Send feedback\".")
                    else -> tr("Немає зв'язку із сервером. Спробуйте ще раз.", "Нет связи с сервером. Попробуйте ещё раз.", "No contact with the server. Try again.")
                }
                busy = false
            }
        }, Modifier.fillMaxWidth())
    }
}
