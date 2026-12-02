package ua.svetlo.monitor.data

/** Язык интерфейса. Украинский по умолчанию, русский и английский — по выбору в настройках. */
enum class Lang(val title: String) { Uk("Українська"), Ru("Русский"), En("English") }

object I18n {
    @Volatile var lang: Lang = Lang.Uk
}

/** Возвращает строку на текущем языке интерфейса. */
fun tr(uk: String, ru: String, en: String): String = when (I18n.lang) { Lang.Uk -> uk; Lang.Ru -> ru; Lang.En -> en }

/** «Запорізька область» → «Запорізька» (так же для «Zaporizhzhia Oblast»). */
fun String.withoutOblast(): String = removeSuffix(" область").removeSuffix(" Oblast")
