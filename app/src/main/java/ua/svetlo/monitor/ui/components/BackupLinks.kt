package ua.svetlo.monitor.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ua.svetlo.monitor.data.LinkKind
import ua.svetlo.monitor.data.OfficialLink
import ua.svetlo.monitor.data.OfficialLinks
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type

private fun OfficialLink.label(): String = when {
    !official -> tr("$title · неофіційний", "$title · неофициальный", "$title · unofficial")
    kind == LinkKind.Bot -> tr("Бот $title", "Бот $title", "$title bot")
    kind == LinkKind.Channel -> tr("Канал $title", "Канал $title", "$title channel")
    else -> tr("Сайт $title", "Сайт $title", "$title website")
}

/** Кнопки-ссылки на официальные каналы, боты и сайт облэнерго области. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupLinkChips(region: String, modifier: Modifier = Modifier) {
    val links = OfficialLinks.of(region)
    if (links.isEmpty()) return
    val ctx = LocalContext.current
    val c = Svetlo.colors
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        links.forEach { l ->
            Pill(
                l.label(), fg = if (l.official) c.accent else c.muted,
                onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
            )
        }
    }
}

/**
 * «Де ще подивитися графік»: запасной вариант на случай, если наш сборщик отстал
 * или сайт облэнерго недоступен. При проблеме (problem = true) карточка раскрыта и подсвечена,
 * иначе — свёрнута в одну строку.
 */
@Composable
fun BackupSourcesCard(region: String, problem: Boolean) {
    if (OfficialLinks.of(region).isEmpty()) return
    val c = Svetlo.colors
    var open by remember(region, problem) { mutableStateOf(problem) }
    SCard(Modifier.fillMaxWidth(), color = if (problem) c.yellowSoft else c.surface, onClick = if (open) null else ({ open = true })) {
        SectionHeader(tr("Де ще подивитися графік", "Где ещё посмотреть график", "Where else to check the schedule"),
            if (open) null else tr("Показати", "Показать", "Show"), if (open) null else ({ open = true }))
        if (open) {
            Text(
                if (problem) tr("Наші дані могли відстати від оператора. Звірте графік в офіційних каналах обленерго:",
                    "Наши данные могли отстать от оператора. Сверьте график в официальных каналах облэнерго:", "Our data may lag behind the operator. Check the schedule in the official oblenergo channels:")
                else tr("Якщо сайт обленерго або наш застосунок не оновлюється, графік публікують і тут:",
                    "Если сайт облэнерго или наше приложение не обновляется, график публикуют и здесь:", "If the oblenergo website or our app is not updating, the schedule is also published here:"),
                style = Type.small, color = c.ink2,
            )
            BackupLinkChips(region)
        }
    }
}
