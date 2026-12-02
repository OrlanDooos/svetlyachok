package ua.svetlo.monitor.data

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * «Успею ли?»: домашние дела, которым нужно непрерывное время со светом.
 * Длительность по умолчанию — типичный цикл; житель может поменять её под свою технику.
 */
enum class Chore(val id: String, private val uk: String, private val ru: String, private val en: String, val defaultMinutes: Int) {
    Wash("wash", "Прання", "Стирка", "Laundry", 120),
    Dishes("dishes", "Посудомийка", "Посудомойка", "Dishwasher", 150),
    Boiler("boiler", "Нагріти бойлер", "Нагреть бойлер", "Heat the water heater", 90),
    Cook("cook", "Приготувати їжу", "Приготовить еду", "Cook a meal", 60),
    Oven("oven", "Духовка, випічка", "Духовка, выпечка", "Oven, baking", 75),
    Dryer("dryer", "Сушильна машина", "Сушильная машина", "Tumble dryer", 120),
    PowerBank("powerbank", "Зарядити павербанк", "Зарядить павербанк", "Charge a power bank", 180),
    Phone("phone", "Зарядити телефон", "Зарядить телефон", "Charge the phone", 90),
    Iron("iron", "Прасування", "Глажка", "Ironing", 45);

    val title: String get() = tr(uk, ru, en)

    companion object {
        fun byId(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** Запас до отключения: свет иногда выключают на несколько минут раньше графика. */
const val CHORE_SAFETY_MINUTES = 10

enum class ChoreFit {
    /** Можно запускать сейчас и закончить до отключения. */
    Now,
    /** Сейчас не успеть (или света нет), но есть окно позже. */
    Later,
    /** Влезает только если «возможное отключение» не случится. */
    Risky,
    /** Света хватает до конца известного графика, а дальше графика ещё нет. */
    Unknown,
    /** В известном графике подходящего окна нет. */
    NoWindow,
}

data class ChorePlan(
    val fit: ChoreFit,
    /** Когда можно начать: сейчас или начало окна. */
    val start: LocalDateTime? = null,
    /** Начать не позже (с запасом [CHORE_SAFETY_MINUTES]). */
    val deadline: LocalDateTime? = null,
    /** Когда по графику выключат свет (конец окна). null — окно идёт дальше известного графика. */
    val windowEnd: LocalDateTime? = null,
    /** Для [ChoreFit.Risky]: когда может начаться возможное отключение. */
    val risk: LocalDateTime? = null,
    /** Для [ChoreFit.Risky] и [ChoreFit.Unknown]: ближайшее надёжное окно, если есть. */
    val alt: ChorePlan? = null,
)

/** Окно света на шкале сегодня+завтра. [maybeFrom] — с какого момента в окне начинается «возможное отключение». */
data class LightRun(val start: LocalDateTime, val end: LocalDateTime, val maybeFrom: LocalDateTime?, val openEnd: Boolean)

/**
 * Окна света от [now] по известным дням (сегодня и, если опубликован, завтра).
 * Окно через полночь — одно окно. «Возможно» входит в окно, но отмечается как риск.
 */
fun lightRuns(days: List<DaySchedule>, now: LocalDateTime): List<LightRun> {
    val known = days.sortedBy { it.date }.takeWhile { it.known }
    if (known.isEmpty()) return emptyList()
    val base = known.first().date.atStartOfDay()
    val slots = known.flatMap { it.slots.take(48) + List((48 - it.slots.size).coerceAtLeast(0)) { Slot.On } }
    fun at(i: Int) = base.plusMinutes(i * 30L)
    val out = mutableListOf<LightRun>()
    var i = 0
    while (i < slots.size) {
        if (slots[i] == Slot.Off) { i++; continue }
        var j = i
        var maybe = -1
        while (j < slots.size && slots[j] != Slot.Off) { if (slots[j] == Slot.Maybe && maybe < 0) maybe = j; j++ }
        val end = at(j)
        if (end.isAfter(now)) {
            val start = if (at(i).isBefore(now)) now else at(i)
            val mf = if (maybe >= 0) at(maybe).let { if (it.isBefore(start)) start else it } else null
            out += LightRun(start, end, mf, openEnd = j == slots.size)
        }
        i = j
    }
    return out
}

/** Когда и успеется ли дело длительностью [minutes]. */
fun planChore(runs: List<LightRun>, minutes: Int, now: LocalDateTime): ChorePlan {
    val need = (minutes + CHORE_SAFETY_MINUTES).toLong()
    fun dur(a: LocalDateTime, b: LocalDateTime) = java.time.Duration.between(a, b).toMinutes()
    var risky: ChorePlan? = null
    var unknown: ChorePlan? = null
    for (r in runs) {
        val sureEnd = r.maybeFrom ?: r.end
        val startsNow = !r.start.isAfter(now)
        if (dur(r.start, sureEnd) >= need) {
            val plan = ChorePlan(if (startsNow) ChoreFit.Now else ChoreFit.Later, r.start, sureEnd.minusMinutes(need),
                windowEnd = if (r.openEnd && r.maybeFrom == null) null else sureEnd)
            return when {
                risky != null && risky.alt == null -> risky.copy(alt = plan)
                unknown != null && unknown.alt == null -> unknown.copy(alt = plan)
                else -> plan
            }
        }
        if (r.openEnd && r.maybeFrom == null) {
            // Свет до конца известного графика, но дальше — неизвестно.
            if (unknown == null && risky == null) unknown = ChorePlan(ChoreFit.Unknown, r.start, windowEnd = r.end)
            continue
        }
        if (risky == null && unknown == null && dur(r.start, r.end) >= need) {
            risky = ChorePlan(ChoreFit.Risky, r.start, r.end.minusMinutes(need), windowEnd = r.end, risk = r.maybeFrom)
        }
    }
    return risky ?: unknown ?: ChorePlan(ChoreFit.NoWindow)
}

/** Сохранённые длительности: «wash:120,dishes:150». */
fun decodeChoreMinutes(s: String?): Map<String, Int> =
    s?.split(',')?.mapNotNull { p -> p.split(':').takeIf { it.size == 2 }?.let { (k, v) -> v.toIntOrNull()?.let { k to it } } }?.toMap() ?: emptyMap()

fun encodeChoreMinutes(m: Map<String, Int>) = m.entries.joinToString(",") { "${it.key}:${it.value}" }

fun Settings.choreMinutes(c: Chore) = choreMinutes[c.id] ?: c.defaultMinutes

/** Сегодня/завтра/дата для подписи окна. */
fun dayWord(t: LocalDateTime, today: LocalDate): String = when (t.toLocalDate()) {
    today -> tr("сьогодні", "сегодня", "today")
    today.plusDays(1) -> tr("завтра", "завтра", "tomorrow")
    else -> t.toLocalDate().ruDayMonth()
}
