package ua.svetlo.monitor.data

/**
 * Запасные места, где можно посмотреть график, если наш сборщик отстал или сайт облэнерго лёг.
 * Каждая ссылка проверена вручную (2026-11-29): канал/бот существует, ведётся оператором
 * (ссылка с сайта облэнерго, Держенергонагляду или пометка «офіційний» в самом канале).
 * Неофициальные источники — только с official = false, приложение подписывает их.
 */
enum class LinkKind { Channel, Bot, Site }

data class OfficialLink(val title: String, val url: String, val kind: LinkKind, val official: Boolean = true)

object OfficialLinks {
    private fun ch(name: String, title: String = "@$name", official: Boolean = true) = OfficialLink(title, "https://t.me/$name", LinkKind.Channel, official)
    private fun bot(name: String) = OfficialLink("@$name", "https://t.me/$name", LinkKind.Bot)
    private fun site(url: String) = OfficialLink(url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/'), url, LinkKind.Site)

    private val dtek = ch("dtek_ua", "@dtek_ua")

    private val byRegion: Map<String, List<OfficialLink>> = mapOf(
        "kyiv-city" to listOf(bot("DTEKKyivskielectromerezhibot"), dtek, site("https://www.dtek-kem.com.ua/ua/shutdowns")),
        "kyiv" to listOf(bot("DTEKKyivRegionElektromerezhiBot"), dtek, site("https://www.dtek-krem.com.ua/ua/shutdowns")),
        "dnipropetrovsk" to listOf(bot("DTEKDniprovskiElektromerezhiBot"), dtek, site("https://www.dtek-dnem.com.ua/ua/shutdowns"),
            ch("cek_info", "@cek_info · ЦЕК"), site("https://cek.dp.ua/index.php/cpojivaham/vidkliuchennia.html")),
        "odessa" to listOf(bot("DTEKOdeskiElektromerezhiBot"), dtek, site("https://www.dtek-oem.com.ua/ua/shutdowns")),
        "donetsk" to listOf(dtek, site("https://www.dtek-dem.com.ua/ua/shutdowns")),
        "lviv" to listOf(ch("lvivoblenergo"), bot("loebot"), site("https://poweroff.loe.lviv.ua/")),
        "zaporizhia" to listOf(ch("zoe_alarm"), ch("Zaporizhzhyaoblenergo_news"), site("https://www.zoe.com.ua/"),
            ch("zp_energy", official = false)),
        "zhytomyr" to listOf(ch("ztoe_ua"), bot("ZhtoeBot"), site("https://www.ztoe.com.ua/unhooking-search.php")),
        "mykolaiv" to listOf(ch("mk_energy_ua"), bot("mykolaivoblenergo_bot"), site("https://off.energy.mk.ua/")),
        // У Кировоградобленерго свой канал на каждый район: полный список — на сайте.
        "kirovohrad" to listOf(ch("SvitloKropyvnytskyiMisto"), ch("SvitloKropyvnytskohoRaionu"), bot("kirovogradoblenergobot"),
            site("https://kiroe.com.ua/electricity-blackout")),
        "rivne" to listOf(ch("rivneoblenergo"), bot("Rivneoblenergo_bot"), site("https://www.roe.vsei.ua/disconnections")),
        "khmelnytskyi" to listOf(ch("khmelnytskoblenergo"), bot("KhmEnergobot"), site("https://hoe.com.ua/page/informatsija-vidkljuchennja")),
        "cherkasy" to listOf(ch("pat_cherkasyoblenergo"), bot("Cherkasyoblenergo_bot"), site("https://cherkasyoblenergo.com/off")),
        "kharkiv" to listOf(ch("kharkivenergy"), site("https://www.oblenergo.kharkov.ua/getinfoingao")),
        "ivano-frankivsk" to listOf(ch("prykarpattyaoblenergo_official"), bot("oeifuabot"), site("https://oe.if.ua/uk/emergency_shutdowns")),
        "ternopil" to listOf(ch("ternopiloblenerho"), bot("TOE_counter_bot"), site("https://www.toe.com.ua/")),
        "sumy" to listOf(ch("SumyEnergo"), site("https://www.soe.com.ua/spozhivacham/vidklyuchennya")),
        "chernihiv" to listOf(ch("chernigivoblenergo"), site("https://chernihivoblenergo.com.ua/blackouts")),
        "chernivtsi" to listOf(ch("oe_cv_ua"), site("http://oblenergo.cv.ua/shutdowns/")),
        // Волиньобленерго закрыло свой Telegram (решение НКЦК об ограничении Telegram в госорганах): только сайт.
        "volyn" to listOf(site("https://energy.volyn.ua/spozhyvacham/perervy-u-elektropostachanni/hrafik-vidkliuchen/")),
        "zakarpattia" to listOf(ch("zakarpatenergyofficial"), site("https://zakarpat.energy/customers/break-in-electricity-supply/schedule/")),
        "vinnytsia" to listOf(bot("pat_voe_bot"), site("https://www.voe.com.ua/disconnection/detailed")),
        "poltava" to listOf(ch("poltavaOE"), bot("PltOblEnergo_bot"), site("https://www.poe.pl.ua/disconnection/hrafik-pohodynnoho-vidkliuchennia-elektroenerhii/"),
            ch("svitlo_poltava_ua", official = false)),
        "kherson" to listOf(bot("KhersonoblenergoBot"), site("https://ksoe.com.ua/")),
    )

    fun of(region: String): List<OfficialLink> = byRegion[region].orEmpty()
}
