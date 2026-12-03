package ua.svetlo.monitor.ui.components

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.notify.Notifications
import ua.svetlo.monitor.notify.Reliability
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type

/** Перечитывает состояние разрешений, когда пользователь возвращается из настроек телефона. */
@Composable
fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    return tick
}

/**
 * «Нагадування можуть запізнюватися»: что мешает напоминаниям прийти вовремя и кнопки, чтобы это исправить.
 * [always] — показать и когда всё в порядке (экран уведомлений), иначе карточка появляется только при проблеме.
 */
@Composable
fun ReliabilityCard(always: Boolean = false, modifier: Modifier = Modifier) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    val tick = rememberResumeTick()
    val notif = remember(tick) { Notifications.allowed(ctx) }
    val exact = remember(tick) { Reliability.exactAllowed(ctx) }
    val battery = remember(tick) { Reliability.batteryUnrestricted(ctx) }
    val autostart = remember { Reliability.autostartIntent() }
    val ok = notif && exact && battery
    if (ok && !always) return
    SCard(modifier.fillMaxWidth(), color = if (ok) c.surface else c.yellowSoft) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.NotificationsActive, if (ok) c.accent else c.yellowInk, if (ok) c.accentSoft else c.surface, 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (ok) tr("Нагадування приходитимуть вчасно", "Напоминания будут приходить вовремя", "Reminders will arrive on time")
                    else tr("Нагадування можуть запізнюватися", "Напоминания могут опаздывать", "Reminders may be late"),
                    style = Type.bodyBold, color = if (ok) c.ink else c.yellowInk)
                if (!ok) Text(tr("Телефон обмежує Світлячок у фоні. Виправте це, щоб не пропустити відключення.",
                    "Телефон ограничивает Светлячок в фоне. Исправьте это, чтобы не пропустить отключение.",
                    "Your phone restricts Svitlyachok in the background. Fix it so you don't miss an outage."), style = Type.small, color = c.ink2)
            }
        }
        if (!notif) PrimaryButton(tr("Увімкнути сповіщення", "Включить уведомления", "Turn on notifications"), {
            Reliability.open(ctx, Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
        }, Modifier.fillMaxWidth())
        if (!battery) PrimaryButton(tr("Не обмежувати роботу у фоні", "Не ограничивать работу в фоне", "Don't restrict in background"), { Reliability.openBattery(ctx) }, Modifier.fillMaxWidth())
        if (!exact) Reliability.exactIntent(ctx)?.let { i ->
            PrimaryButton(tr("Дозволити точні нагадування", "Разрешить точные напоминания", "Allow exact reminders"), { Reliability.open(ctx, i) }, Modifier.fillMaxWidth())
        }
        if (autostart != null && (always || !ok)) {
            PrimaryButton(tr("Дозволити автозапуск", "Разрешить автозапуск", "Allow autostart"), { Reliability.open(ctx, autostart) }, Modifier.fillMaxWidth(), outlined = true)
            Text(tr("На вашому телефоні ще потрібно ввімкнути автозапуск Світлячка, інакше система може його вимикати.",
                "На вашем телефоне ещё нужно включить автозапуск Светлячка, иначе система может его выключать.",
                "On your phone, also allow Svitlyachok to autostart, otherwise the system may stop it."), style = Type.caption, color = c.muted)
        }
    }
}
