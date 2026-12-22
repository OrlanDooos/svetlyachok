package ua.svetlo.monitor.data

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

/** Вид события по дому: авария, срочный ремонт, плановый ремонт. */
enum class FaultKind(val wire: String) { Fault("fault"), Urgent("urgent"), Planned("planned") }

/** Дом в списке отключённых облэнерго. Время — киевское; null — облэнерго его не указало. */
data class HouseFault(val kind: FaultKind, val from: LocalDateTime?, val to: LocalDateTime?) {
    /**
     * Идёт сейчас. Аварию облэнерго убирает из списка, когда дало свет, поэтому она идёт, пока есть в списке,
     * даже если обещанный срок прошёл. Ремонты в списке висят и после окончания — их ограничиваем временем.
     */
    fun activeAt(t: LocalDateTime): Boolean = (from == null || !from.isAfter(t)) && (kind == FaultKind.Fault || (to != null && t.isBefore(to)))
    fun upcomingAt(t: LocalDateTime): Boolean = from != null && from.isAfter(t)
    fun overdueAt(t: LocalDateTime): Boolean = to != null && !t.isBefore(to)

    /** Для памяти уведомлений: «fault|2026-12-22T10:35|2026-12-22T19:00». */
    val key: String get() = "${kind.wire}|${from ?: ""}|${to ?: ""}"

    val type: OutageType get() = if (kind == FaultKind.Fault) OutageType.LocalFault else OutageType.Planned

    val title: String get() = when (kind) {
        FaultKind.Fault -> tr("Аварія за вашою адресою", "Авария по вашему адресу", "Fault at your address")
        FaultKind.Urgent -> tr("Терміновий ремонт", "Срочный ремонт", "Urgent repair")
        FaultKind.Planned -> tr("Плановий ремонт", "Плановый ремонт", "Planned repair")
    }

    /** Когда обещают свет. */
    fun untilText(now: LocalDateTime): String = when {
        to == null -> tr("Коли увімкнуть, обленерго ще не повідомило.", "Когда включат, облэнерго ещё не сообщило.", "The oblenergo has not said yet when power returns.")
        overdueAt(now) -> tr("Світло обіцяли до ${at(to, now)}, нового строку обленерго ще не назвало.", "Свет обещали до ${at(to, now)}, нового срока облэнерго ещё не назвало.", "Power was promised by ${at(to, now)}; the oblenergo has not given a new time yet.")
        else -> tr("Світло обіцяють до ${at(to, now)}.", "Свет обещают до ${at(to, now)}.", "Power is promised by ${at(to, now)}.")
    }

    /** «25 грудня 10:00–16:00». */
    fun spanText(now: LocalDateTime): String {
        val a = from ?: return ""
        val b = to ?: return at(a, now)
        return "${day(a.toLocalDate(), now.toLocalDate())} ${a.hm()}–" + if (a.toLocalDate() == b.toLocalDate()) b.hm() else at(b, now)
    }

    companion object {
        private fun day(d: LocalDate, today: LocalDate) = when (d) {
            today -> tr("сьогодні", "сегодня", "today")
            today.plusDays(1) -> tr("завтра", "завтра", "tomorrow")
            else -> d.ruDayMonth()
        }
        private fun at(t: LocalDateTime, now: LocalDateTime) = if (t.toLocalDate() == now.toLocalDate()) t.hm() else "${t.hm()} ${day(t.toLocalDate(), now.toLocalDate())}"

        fun parseKey(s: String): HouseFault? = s.split('|').takeIf { it.size == 3 }?.let { p ->
            val kind = FaultKind.entries.firstOrNull { it.wire == p[0] } ?: return null
            runCatching { HouseFault(kind, p[1].ifEmpty { null }?.let(LocalDateTime::parse), p[2].ifEmpty { null }?.let(LocalDateTime::parse)) }.getOrNull()
        }
    }
}

/** Аварии и ремонты по домам (файл v1/faults-{region}.json от сборщика, collector/faults.py). */
class FaultIndex(val hash: String?, val checkedAt: OffsetDateTime?, private val items: List<Pair<HouseFault, List<Pair<List<String>, Set<String>>>>>) {

    /**
     * События дома. Улицу сравниваем через список адресов [idx] (он знает старые названия), номер — только точно.
     */
    fun of(address: String, idx: AddressIndex?): List<HouseFault> {
        val cut = address.lastIndexOf(',')
        if (cut <= 0) return emptyList()
        val house = AddressIndex.normHouse(address.substring(cut + 1))
        if (house.isEmpty()) return emptyList()
        val own = AddressIndex.streetKeys(address.substring(0, cut))
        val ownListed = idx?.streetOf(address)?.first
        fun sameStreet(keys: List<String>): Boolean {
            val listed = keys.firstNotNullOfOrNull { idx?.streetOf("$it, 1")?.first }
            // Обе улицы есть в списке — решает список. Иначе сравниваем сами названия, новое и старое.
            return if (ownListed != null && listed != null) ownListed == listed else keys.any { it in own }
        }
        return items.filter { (_, streets) -> streets.any { (keys, houses) -> house in houses && sameStreet(keys) } }
            .map { it.first }.distinct()
    }

    companion object {
        fun parse(json: String): FaultIndex {
            val o = JSONObject(json)
            val arr = o.getJSONArray("items")
            fun time(x: JSONObject, k: String) = if (x.isNull(k)) null else LocalDateTime.parse(x.getString(k))
            val items = (0 until arr.length()).mapNotNull { i ->
                val x = arr.getJSONObject(i)
                val kind = FaultKind.entries.firstOrNull { it.wire == x.getString("type") } ?: return@mapNotNull null
                val st = x.getJSONArray("streets")
                HouseFault(kind, time(x, "from"), time(x, "to")) to (0 until st.length()).map { j ->
                    val s = st.getJSONObject(j); val k = s.getJSONArray("k")
                    (0 until k.length()).map { k.getString(it) } to s.getString("h").split('|').toSet()
                }
            }
            return FaultIndex(o.optString("hash").ifEmpty { null }, runCatching { OffsetDateTime.parse(o.getString("checkedAt")) }.getOrNull(), items)
        }
    }
}

/** Идущее сейчас событие: авария важнее ремонта, потом — с более поздним сроком. */
fun List<HouseFault>.current(at: LocalDateTime): HouseFault? =
    filter { it.activeAt(at) }.minWithOrNull(compareBy<HouseFault> { it.kind }.thenByDescending { it.to ?: LocalDateTime.MAX })

/** Ближайший будущий ремонт дома. */
fun List<HouseFault>.upcoming(at: LocalDateTime): HouseFault? = filter { it.upcomingAt(at) }.minByOrNull { it.from!! }

/**
 * Состояние адреса: график очереди и поверх него — авария или ремонт в этом доме.
 * При блэкауте оставляем блэкаут: он важнее.
 */
fun OutageRepository.now(a: Address, at: LocalDateTime): NowState {
    val st = now(a.region, a.queue, at)
    if (st.type == OutageType.Blackout) return st
    val f = houseFaults(a.region, a.street, at)?.current(at) ?: return st
    return st.copy(type = f.type, lightOn = false, nextChange = f.to?.takeIf { it.isAfter(at) }, since = f.from, nextWindow = null,
        schedulesSuspended = false, regionOnly = false, nextMaybe = false, maybeNow = false, windowMaybe = false, fault = f)
}

/** Если к обещанному сроку света нет и по графику — когда он появится по графику; иначе null. */
fun OutageRepository.scheduledOnAfter(a: Address, t: LocalDateTime): LocalDateTime? {
    val st = now(a.region, a.queue, t)
    return if (st.lightOn == false) st.nextChange else null
}
