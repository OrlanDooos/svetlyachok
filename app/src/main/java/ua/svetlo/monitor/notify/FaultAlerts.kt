package ua.svetlo.monitor.notify

import android.content.Context
import ua.svetlo.monitor.data.Address
import ua.svetlo.monitor.data.FaultKind
import ua.svetlo.monitor.data.HouseFault
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.current
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.data.scheduledOnAfter
import ua.svetlo.monitor.data.tr
import ua.svetlo.monitor.data.upcoming
import java.time.LocalDateTime

/**
 * Уведомления об авариях и ремонтах в доме пользователя: началась, сменился срок, снята, назначен ремонт.
 * Что уже показали, помним по адресу: одно событие — одно уведомление.
 */
object FaultAlerts {
    private const val PREFS = "faults"
    private const val ID_NOW = 400
    private const val ID_PLAN = 450

    /** Что показать: [plan] — будущий ремонт (без срочности). */
    data class Alert(val plan: Boolean, val title: String, val text: String)

    /** Что было показано: идущее событие и будущий ремонт (HouseFault.key). */
    data class Seen(val now: String?, val plan: String?)

    /** Сравнивает прошлое состояние с новым. Чистая функция — для тестов. */
    fun diff(repo: OutageRepository, a: Address, list: List<HouseFault>, seen: Seen, now: LocalDateTime): Pair<List<Alert>, Seen> {
        val out = mutableListOf<Alert>()
        val cur = list.current(now)
        val prev = seen.now?.let(HouseFault::parseKey)
        val who = listOf(a.labelName, a.street).filter { it.isNotBlank() }.joinToString(" · ")
        // К обещанному сроку света может не быть уже по графику — говорим об этом сразу.
        fun afterSchedule(t: LocalDateTime?) = t?.let { repo.scheduledOnAfter(a, it) }?.let {
            " " + tr("Але тоді ще діятиме відключення за графіком до ${it.hm()}.", "Но тогда ещё будет отключение по графику до ${it.hm()}.", "But a scheduled outage will still be on then, until ${it.hm()}.")
        } ?: ""
        when {
            cur != null && prev?.kind != cur.kind ->
                out += Alert(false, cur.title, "$who. ${cur.untilText(now)}${afterSchedule(cur.to?.takeIf { it.isAfter(now) })}")
            cur != null && prev != null && prev.to != cur.to ->
                out += Alert(false, tr("Новий строк увімкнення світла", "Новый срок включения света", "New time for power to return"), "$who. ${cur.title}. ${cur.untilText(now)}${afterSchedule(cur.to?.takeIf { it.isAfter(now) })}")
            // Ремонт закончился по времени — это ожидаемо; пишем, только если сняли раньше срока или это была авария.
            cur == null && prev != null && (prev.kind == FaultKind.Fault || prev.to?.isAfter(now) == true) -> {
                val sched = repo.scheduledOnAfter(a, now)
                out += Alert(false, if (prev.kind == FaultKind.Fault) tr("Аварію усунули", "Аварию устранили", "Fault cleared") else tr("Ремонт завершили", "Ремонт завершили", "Repair finished"),
                    "$who. " + tr("Обленерго прибрало будинок зі списку відключених.", "Облэнерго убрало дом из списка отключённых.", "The oblenergo removed the building from its outage list.") + " " +
                        if (sched != null) tr("Зараз відключення за графіком до ${sched.hm()}.", "Сейчас отключение по графику до ${sched.hm()}.", "There is a scheduled outage now until ${sched.hm()}.")
                        else tr("Світло мають увімкнути.", "Свет должны включить.", "Power should be back."))
            }
        }
        val plan = list.upcoming(now)
        val planSeen = seen.plan?.let(HouseFault::parseKey)
        if (plan != null && plan.key != seen.plan) {
            out += Alert(true, plan.title, "$who. " + tr("Світла не буде", "Света не будет", "No power") + " ${plan.spanText(now)}.")
        }
        // Показанный ремонт помним до его начала, даже если список временно моргнул.
        val keepPlan = plan?.key ?: seen.plan?.takeIf { planSeen?.upcomingAt(now) == true }
        return out to Seen(cur?.key, keepPlan)
    }

    fun check(ctx: Context, repo: OutageRepository, s: Settings, now: LocalDateTime, silent: Boolean) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        val keys = mutableSetOf<String>()
        s.addresses.forEachIndexed { i, a ->
            // Адрес входит в ключ: сменили дом — начинаем с чистого листа.
            val k = "${a.id}|${a.region}|${a.street}"
            keys += "$k|now"; keys += "$k|plan"
            // Список устарел или его нет — ничего не знаем и ничего не забываем.
            val list = repo.houseFaults(a.region, a.street, now) ?: return@forEachIndexed
            val (alerts, seen) = diff(repo, a, list, Seen(prefs.getString("$k|now", null), prefs.getString("$k|plan", null)), now)
            edit.putString("$k|now", seen.now).putString("$k|plan", seen.plan)
            if (s.notifyFaults) alerts.forEach { Notifications.show(ctx, (if (it.plan) ID_PLAN else ID_NOW) + i, Notifications.FAULTS, it.title, it.text, silent) }
        }
        prefs.all.keys.filter { it !in keys }.forEach { edit.remove(it) }
        edit.apply()
    }
}
