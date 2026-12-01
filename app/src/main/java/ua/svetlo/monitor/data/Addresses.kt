package ua.svetlo.monitor.data

import org.json.JSONObject

/**
 * Адрес → подочередь по официальным спискам облэнерго (файл v1/addr/{region}.json от сборщика).
 * Нормализация улиц и домов повторяет collector/addresses.py — менять их нужно вместе.
 * Ничего не угадываем: дом без точного совпадения в списках считается «очередь неизвестна».
 */
class AddressIndex(
    val title: String, val source: String,
    private val streets: Map<String, Map<String, String>>, private val aliases: Map<String, String>,
    /** Улицы для выбора: ключ → название из списков («вул. Абрагама Коопа»). */
    val streetNames: List<Pair<String, String>> = emptyList(),
    /** Улицы, которые в списке без номеров домов: вся улица в этих подочередях («1.1» или «1.1,2.2»). */
    private val wholeStreets: Map<String, String> = emptyMap(),
    /** Список на всю область: название улицы начинается с населённого пункта («Гута, Карпатська»). */
    val places: Boolean = false,
) {
    /** Названия улиц для поиска: нижний регистр, латиница → кириллица, без апострофов. */
    private val searchTitles: List<String> by lazy { streetNames.map { lat(it.second.lowercase()).replace("'", "").replace("’", "") } }

    /** Подочереди всей улицы, если в списке она без номеров домов. */
    fun wholeStreet(key: String): List<String>? = wholeStreets[key]?.split(',')

    /** Населённый пункт адреса из областного списка («Гута, Карпатська, 5» → «Гута»), иначе null. */
    fun placeOf(address: String?): String? = if (!places) null else address?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() && address.contains(',') }

    /** Дома улицы по возрастанию номера. */
    fun houses(key: String): List<String> = (streets[key]?.keys ?: emptySet()).sortedWith(compareBy({ it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }, { it }))


    /**
     * Поиск по всему списку облэнерго, даже если дома нет на карте: «дальня 14» → «вул. Дальня, 14».
     * Слова без цифр ищем в названии улицы, слово с цифрой — начало номера дома.
     */
    fun search(query: String, limit: Int = 6): List<String> {
        val words = lat(query.lowercase()).split(Regex("[\\s,.]+")).filter { it.isNotEmpty() }
        val num = words.firstOrNull { it[0].isDigit() }?.let { normHouse(it) }
        val name = words.filter { !it[0].isDigit() && it !in TypeWords }
        if (name.isEmpty() || name.joinToString("").length < 2) return emptyList()
        val out = ArrayList<String>()
        for ((i, st) in streetNames.withIndex()) {
            val (key, title) = st
            val t = searchTitles[i]
            if (!name.all { w -> t.contains(w.replace("'", "").replace("’", "")) || key.contains(w) }) continue
            val hs = houses(key)
            if (num == null) { hs.take(3).forEach { out += "$title, $it" } }
            else hs.filter { it == num }.plus(hs.filter { it != num && it.startsWith(num) }).forEach { out += "$title, $it" }
            if (out.size >= limit) break
        }
        return out.take(limit)
    }

    /**
     * Улицы по словам запроса: «гута карп» → «Гута, Карпатська». Каждое слово должно встречаться в названии.
     */
    fun findStreets(query: String, limit: Int = 8): List<Pair<String, String>> {
        val words = lat(query.lowercase()).replace("'", "").replace("’", "").split(Regex("[\\s,.]+"))
            .filter { it.isNotEmpty() && it !in TypeWords }
        if (words.joinToString("").length < 2) return emptyList()
        return streetNames.indices.asSequence().filter { i -> words.all { searchTitles[i].contains(it) } }.map { streetNames[it] }.take(limit).toList()
    }

    /** Один и тот же дом? Сравниваем по ключу улицы (с учётом старых названий) и номеру. */
    fun same(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val ka = streetOf(a)?.first ?: return false
        return ka == streetOf(b)?.first && normHouse(a.substringAfterLast(',')) == normHouse(b.substringAfterLast(','))
    }

    /** Улица адреса в списке («вул. Дальня, 14» → ключ и название), чтобы сразу предложить её номера. */
    fun streetOf(address: String?): Pair<String, String>? {
        val cut = address?.lastIndexOf(',') ?: return null
        if (cut <= 0) return null
        for (k in streetKeys(address.substring(0, cut))) {
            val key = aliases[k] ?: k
            if (streets.containsKey(key)) return key to (streetNames.firstOrNull { it.first == key }?.second ?: address.substring(0, cut))
        }
        return null
    }

    /** Подочереди дома («6.1» или «1.2,5.1», если подъезды в разных) или null, если дома нет в списках. */
    fun queuesFor(address: String?): List<String>? {
        if (address.isNullOrBlank()) return null
        // «Бистрець, Гаптівка» — улица без номеров, вся в одной подочереди.
        if (wholeStreets.isNotEmpty()) streetKeys(address).firstOrNull()?.let { k -> wholeStreets[k]?.let { return it.split(',') } }
        val cut = address.lastIndexOf(',')
        if (cut <= 0) return null
        val street = address.substring(0, cut); val house = normHouse(address.substring(cut + 1))
        if (house.isEmpty() || !house[0].isDigit()) return null
        for (k in streetKeys(street)) {
            val houses = streets[aliases[k] ?: k] ?: continue
            // Только точное совпадение: «17а» и «17» — разные дома, «142/1» и «142» — тоже.
            houses[house]?.let { return it.split(',') }
        }
        return null
    }

    companion object {
        private val TypeWords = setOf(
            "вул", "вулиця", "вулица", "ул", "улица", "бул", "бульв", "бульвар", "просп", "пр", "пр-т", "проспект",
            "пров", "провулок", "переулок", "пер", "пл", "площа", "площадь", "шосе", "ш", "узвіз", "узв", "тупик",
            "проїзд", "проїз", "набережна", "наб", "алея", "сел", "селище", "м-н", "мікрорайон", "мкр", "дорога", "в'їзд", "вʼїзд",
        )
        private const val LatFrom = "aceiopxykmhtbABCEHIKMOPTXY"
        private const val LatTo = "асеіорхукмнтвАВСЕНІКМОРТХУ"
        private fun lat(s: String) = buildString(s.length) { s.forEach { ch -> val i = LatFrom.indexOf(ch); append(if (i >= 0) LatTo[i] else ch) } }

        fun streetKeys(name: String): List<String> {
            val n = name.replace('’', '\'').replace('ʼ', '\'').replace('`', '\'').replace("«", "").replace("»", "").replace("\"", "")
            val parts = listOf(n.substringBefore('(')) + Regex("\\(([^)]*)\\)").findAll(n).map { it.groupValues[1] }
            return parts.mapNotNull { p ->
                lat(p.lowercase()).split(Regex("[\\s.,]+")).filter { it.isNotEmpty() && it !in TypeWords }
                    .joinToString(" ").replace("'", "").takeIf { it.isNotEmpty() }
            }
        }

        fun normHouse(h: String): String {
            var s = lat(h.lowercase())
            s = s.replace(Regex("\\(.*?\\)"), " ")
            s = s.replace(Regex("\\bп\\.?\\s*\\d.*$"), " ")
            s = s.replace(Regex("корп(ус)?\\.?\\s*"), "к")
            s = s.replace(Regex("\\s+"), "").replace('–', '-').replace('—', '-')
            s = s.replace(Regex("(\\d)-([а-яіїєґ])$"), "$1$2")  // «34-А» = «34а»
            return s.trim('.', ',', ';')
        }

        fun parse(json: String): AddressIndex {
            val o = JSONObject(json)
            val st = o.getJSONObject("streets")
            val places = o.optBoolean("places")
            val streets = HashMap<String, Map<String, String>>(st.length() * 2)
            val names = ArrayList<Pair<String, String>>()
            st.keys().forEach { k ->
                names += k to st.getJSONObject(k).optString("n", k)
                val q = st.getJSONObject(k).getJSONObject("q")
                val houses = HashMap<String, String>()
                // В областном списке (places) сборщик уже нормализовал номера — 330 тыс. домов без лишних регулярок.
                q.keys().forEach { qs -> q.getString(qs).split('|').forEach { h -> if (h.isNotEmpty()) houses[if (places) h else normHouse(h)] = qs } }
                streets[k] = houses
            }
            val al = o.optJSONObject("aliases")
            val aliases = HashMap<String, String>()
            al?.keys()?.forEach { aliases[it] = al.getString(it) }
            val whole = HashMap<String, String>()
            st.keys().forEach { k -> st.getJSONObject(k).optString("all").takeIf { it.isNotEmpty() }?.let { whole[k] = it } }
            // В областном списке сначала улицы больших населённых пунктов: «Незалежності» — сперва Івано-Франківськ, потом сёла.
            val size = if (places) names.groupingBy { it.second.substringBefore(',') }.eachCount() else emptyMap()
            val sorted = names.sortedWith(compareBy({ -(size[it.second.substringBefore(',')] ?: 0) }, { it.first }))
            return AddressIndex(o.optString("title"), o.optString("source"), streets, aliases, sorted, whole, places)
        }
    }
}
