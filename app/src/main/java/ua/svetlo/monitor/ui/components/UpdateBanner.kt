package ua.svetlo.monitor.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ua.svetlo.monitor.BuildConfig
import ua.svetlo.monitor.data.AppUpdate
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.ui.theme.Svetlo
import ua.svetlo.monitor.ui.theme.Type

/** «Пізніше» прячет карточку до следующего запуска (кроме устаревшей версии — её не прячем). */
private val dismissed = mutableStateOf(0)

/** Карточка «Вийшла нова версія» с кнопкой «Оновити»: скачивает APK и открывает системный установщик. */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    val st by AppUpdate.state.collectAsStateWithLifecycle()
    val info = when (val s = st) {
        is AppUpdate.State.Available -> s.info
        is AppUpdate.State.Downloading -> s.info
        is AppUpdate.State.Ready -> s.info
        is AppUpdate.State.Failed -> s.info
        AppUpdate.State.None -> null
    }
    val outdated = info != null && BuildConfig.VERSION_CODE < info.min
    val show = info != null && (outdated || dismissed.value < info.code || st !is AppUpdate.State.Available)
    AnimatedVisibility(show, modifier, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        if (info != null) UpdateCard(st, info, outdated)
    }
}

@Composable
private fun UpdateCard(st: AppUpdate.State, info: AppUpdate.Info, outdated: Boolean) {
    val c = Svetlo.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val start = { scope.launch { AppUpdate.downloadAndInstall(ctx, info) }; Unit }
    SCard(Modifier.fillMaxWidth(), color = if (outdated) c.redSoft else c.accentSoft) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.SystemUpdate, if (outdated) c.redInk else c.accent, c.surface, 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (outdated) tr("Ваша версія застаріла", "Ваша версия устарела", "Your version is outdated") else tr("Вийшла нова версія ${info.name}", "Вышла новая версия ${info.name}", "New version ${info.name} is available"),
                    style = Type.bodyBold, color = if (outdated) c.redInk else c.ink,
                )
                Text(
                    if (outdated) tr("Оновіть до ${info.name}, щоб графіки показувались правильно.", "Обновите до ${info.name}, чтобы графики показывались правильно.", "Update to ${info.name} so that schedules are shown correctly.")
                    else tr("У вас ${BuildConfig.VERSION_NAME}", "У вас ${BuildConfig.VERSION_NAME}", "You have ${BuildConfig.VERSION_NAME}"),
                    style = Type.small, color = c.ink2,
                )
            }
        }
        info.notes?.let { Text(it, style = Type.small, color = c.ink2) }
        when (st) {
            is AppUpdate.State.Downloading -> {
                val p by animateFloatAsState(st.progress, label = "update")
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.surface)) {
                        Box(Modifier.fillMaxWidth(p.coerceIn(0.02f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.accent))
                    }
                    Text(tr("Завантаження… ${(st.progress * 100).toInt()}%", "Загрузка… ${(st.progress * 100).toInt()}%", "Downloading… ${(st.progress * 100).toInt()}%"), style = Type.caption, color = c.muted)
                }
            }
            is AppUpdate.State.Ready -> {
                PrimaryButton(tr("Встановити", "Установить", "Install"), { AppUpdate.install(ctx, st.file) }, Modifier.fillMaxWidth())
                if (!AppUpdate.canInstall(ctx)) Text(
                    tr("Дозвольте Світлячку встановлювати застосунки в налаштуваннях, що відкриються, і поверніться назад.",
                        "Разрешите Светлячку устанавливать приложения в открывшихся настройках и вернитесь назад.", "Allow Svitlyachok to install apps in the settings that opened, then come back."),
                    style = Type.caption, color = c.muted,
                )
            }
            is AppUpdate.State.Failed -> {
                Text(tr("Не вдалося завантажити: ${st.message}", "Не удалось загрузить: ${st.message}", "Could not download: ${st.message}"), style = Type.small, color = c.redInk)
                PrimaryButton(tr("Спробувати ще", "Попробовать ещё", "Try again"), start, Modifier.fillMaxWidth())
            }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!outdated) PrimaryButton(tr("Пізніше", "Позже", "Later"), { dismissed.value = info.code }, Modifier.weight(1f), outlined = true)
                PrimaryButton(tr("Оновити", "Обновить", "Update"), start, Modifier.weight(1f))
            }
        }
    }
}

