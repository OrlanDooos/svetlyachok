"""Адреса → подочередь по официальным спискам облэнерго.

Запоріжжяобленерго публикует для города по Google-таблице на каждую подочередь
(ссылки в t.me/Zaporizhzhyaoblenergo_news и на zoe.com.ua). Строка: улица | дома через «|».
Пишем v1/addr/{region}.json: {"streets": {ключ: {"n": название, "q": {"1.1": "дом|дом", "1.1,2.2": "дом"}, "all": "1.1"}},
"aliases": {старое имя: ключ}}. "all" — улица в списке без номеров домов (в подочереди вся улица).
Прикарпаттяобленерго публикует PDF по подочередям на всю область: там название улицы — «Село, Вулиця»
и в файле "places": true. Дом в нескольких подочередях (разные подъезды) — «1.1,2.2».
Ключ улицы и дома нормализуются так же, как в приложении (AddressIndex.kt).
"""
import csv, io, json, os, re, datetime as dt
import urllib.request

ZOE_CITY = {  # таблица → заголовок проверяем при разборе
    "1JxeTi3tR7vRLPIhM6v32W3C_0-Ig28sjT--3wECuw9M": "1.1",
    "19q7Gj5qW6k6GMixakc7cuUAxqyCW5x8cr-tViD3xIQw": "1.2",
    "1BPbAd3VV4h8Hkle1Cczi4GCt2EggmbPhh396MxBz3hU": "2.2",  # 2.1: населення не задіяно
    "1tiInJeUJrAS0jy-v_Pad4YIa6LEF2vOfVH_m0hGsil8": "3.1",
    "1WeC9RtYQWb3y8Xy7oacB_WUl743ynT6IuqAj9WdOffI": "3.2",
    "1kIS8FDTLvfq1eZTcaiuSJwHippVKlsO-N_a10FAyksA": "4.1",
    "1MvwotnCvVA7BzYERRQ_CES80LWVbbEwE5DTfrm9D-jA": "4.2",
    "1ecxXysI0ls1ztebMuF1ZERWzt9lV84fUO-UxAhMG7SY": "5.1",
    "19kPmcvFtFDJSre-HiiV0Xs607CURnN4fHV_L-p6K4P0": "5.2",
    "1CSl6docaZLiCNDQNjoQuRWFpK_OdkNCJRF7H0oACycA": "6.1",
    "1Isd584TNNw5k0vhrate9kR9z-52LMnFjU24MIkaexkg": "6.2",
}

TYPE_WORDS = {
    "вул", "вулиця", "вулица", "ул", "улица", "бул", "бульв", "бульвар", "просп", "пр", "пр-т", "проспект",
    "пров", "провулок", "переулок", "пер", "пл", "площа", "площадь", "шосе", "ш", "узвіз", "узв", "тупик",
    "проїзд", "проїз", "набережна", "наб", "алея", "сел", "селище", "м-н", "мікрорайон", "мкр", "дорога", "в'їзд", "вʼїзд",
}
LAT = str.maketrans("aceiopxykmhtbABCEHIKMOPTXY", "асеіорхукмнтвАВСЕНІКМОРТХУ")


def street_keys(name):
    """Ключи улицы: основное имя и старое имя в скобках. «вул. Арсена Коваленка (Адмірала Макарова)»."""
    name = name.replace("’", "'").replace("ʼ", "'").replace("`", "'").replace("«", "").replace("»", "").replace('"', "")
    parts = [name.split("(")[0]] + re.findall(r"\(([^)]*)\)", name)
    keys = []
    for p in parts:
        words = [w for w in re.split(r"[\s.,]+", p.lower().translate(LAT)) if w]
        words = [w for w in words if w not in TYPE_WORDS]
        k = " ".join(words).replace("'", "")
        if k:
            keys.append(k)
    return keys


def norm_house(h):
    """«17 п.1–4» → «17», «5 А» → «5а», «34-А» → «34а», «16 (9 пов)» → «16», «142/1» → «142/1»."""
    h = h.lower().translate(LAT)
    h = re.sub(r"\(.*?\)", " ", h)
    h = re.sub(r"\bп\.?\s*\d.*$", " ", h)       # подъезды
    h = re.sub(r"корп(ус)?\.?\s*", "к", h)
    h = re.sub(r"\s+", "", h).replace("–", "-").replace("—", "-")
    h = re.sub(r"(\d)-([а-яіїєґ])$", r"\1\2", h)  # «34-А» = «34а»
    return h.strip(".,;")


def expand(token):
    """Номера из записи: «13-31», «32–66 парні», «12а», «1–9». Пустой список, если не разобрали."""
    t = token.strip()
    if not t:
        return []
    parity = None
    if "непарн" in t:
        parity = 1
    elif "парн" in t:
        parity = 0
    t = re.sub(r"\s*(не)?парн\S*", "", t)
    m = re.fullmatch(r"\s*(\d+)\s*[-–—]\s*(\d+)[а-яa-z]?\s*", t.lower())
    if m:
        a, b = int(m.group(1)), int(m.group(2))
        if b < a or b - a > 400:
            return [str(a)]
        if parity is None:
            # В украинских списках диапазон «13-31» — одна сторона улицы, если чётность концов совпадает.
            step_all = (a % 2) != (b % 2)
            return [str(x) for x in range(a, b + 1) if step_all or x % 2 == a % 2]
        return [str(x) for x in range(a, b + 1) if x % 2 == parity]
    h = norm_house(t)
    if not re.match(r"^\d", h):
        return []
    # Угловой дом «68/Дніпровська,24»: на карте он подписан просто «68».
    m = re.match(r"^(\d+[а-яі]?)/[а-яіїєґ]", h)
    return [h, m.group(1)] if m else [h]


def fetch_sheet(sheet_id):
    url = f"https://docs.google.com/spreadsheets/d/{sheet_id}/gviz/tq?tqx=out:csv"
    req = urllib.request.Request(url, headers={"User-Agent": "svetlyachok-collector"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode("utf-8")


def zaporizhia_city(log=print):
    streets, aliases = {}, {}
    for sid, queue in ZOE_CITY.items():
        rows = list(csv.reader(io.StringIO(fetch_sheet(sid))))
        # Таблицы заполняются формулой из другой таблицы облэнерго; пока она считается, в A3 стоит
        # «Оновлення даних...» и домов нет (4.2 и 5.2 так висели со 2 декабря). Это не «дома убрали»:
        # пропускаем таблицу, дома из неё сохраняет keep_missing, а через час читаем снова.
        if any("Оновлення даних" in c for r in rows[2:5] for c in r):
            log(f"  {queue}: таблица ещё обновляется («Оновлення даних...») — берём прошлые дома")
            continue
        title = " ".join(rows[0]) if rows else ""
        m = re.search(r"(\d)\s*черга\s*(\d)\s*підчерга", title)
        if not m or f"{m.group(1)}.{m.group(2)}" != queue or "Запоріжжя" not in title:
            raise ValueError(f"таблица {sid}: неожиданный заголовок «{title[:60]}»")
        for r in rows[2:]:
            if len(r) < 2 or not r[0].strip():
                continue
            keys = street_keys(r[0])
            if not keys:
                continue
            main = keys[0]
            s = streets.setdefault(main, {"n": r[0].split("(")[0].strip(), "h": {}})
            for k in keys[1:]:
                if k != main and k not in streets:
                    aliases.setdefault(k, main)
            for tok in r[1].split("|"):
                for h in expand(tok):
                    qs = set(s["h"].get(h, "").split(",")) - {""}
                    qs.add(queue)
                    s["h"][h] = ",".join(sorted(qs))
        log(f"  {queue}: {len(rows) - 2} улиц")
    # Дома улицы: {подочередь: "дом|дом|..."} — так файл в 3 раза меньше.
    out = {}
    for k, s in streets.items():
        q = {}
        for h, qs in s["h"].items():
            q.setdefault(qs, []).append(h)
        out[k] = {"n": s["n"], "q": {qs: "|".join(hs) for qs, hs in q.items()}}
    return out, {k: v for k, v in aliases.items() if k not in out}


# Прикарпаттяобленерго: PDF на каждую подочередь ГПВ (вся область), таблица
# «Черга | Підчерга | Район | Населений пункт | Вулиця | Будинки». Страница «Графіки погодинних вимкнень».
IF_PAGE = "https://oe.if.ua/uk/sections/5e9f1c5fdb9c42704449b999"
IF_SKIP = re.compile(r"гараж|підвал|прим|діл\.|дача|ділянк|кв\.|оп\s|опора|тп\b|^\d+/№")


def _get(url, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": "svetlyachok-collector", "Accept-Encoding": "identity"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        body = r.read()
    if body[:2] == b"\x1f\x8b":  # сайт иногда отдаёт gzip, хотя мы его не просили
        import gzip
        body = gzip.decompress(body)
    return body


def if_links():
    """Ссылки на 12 PDF подочередей со страницы облэнерго: {"1.1": url}."""
    html = _get(IF_PAGE).decode("utf-8", "replace")
    links = {}
    for path, q in re.findall(r'href="(/uploads/question_document/document/[0-9a-f]+/(\d\.\d)\.pdf)"', html):
        links.setdefault(q, "https://oe.if.ua" + path)
    if len(links) < 12:
        raise ValueError(f"на странице только {len(links)} PDF подочередей")
    return links


def if_houses(cell):
    """«1, 1а, 15 а, 11-Е, 1 А,Б, 23"а"» → номера. Буквы после запятой («1 А,Б») относятся к предыдущему номеру.
    Гаражи, подвалы, «б/н», участки и «поруч буд.» пропускаем — это не жилые дома с номером."""
    out, base = [], None
    for tok in cell.replace("\n", " ").replace("\\", "/").split(","):
        t = tok.strip().replace('"', "").replace("“", "").replace("”", "")
        if not t:
            continue
        if re.fullmatch(r"[а-яіїєґА-ЯІЇЄҐ]", t) and base:
            out.append(base + t.lower())
            continue
        if not re.match(r"^\d", t) or IF_SKIP.search(t.lower()):
            base = None
            continue
        if re.fullmatch(r"\d+\s*[-–]\s*\d+", t):  # «14-16» — один дом на два номера, не диапазон
            h = re.sub(r"\s", "", t).replace("–", "-")
        else:
            h = norm_house(t)
        if not re.fullmatch(r"\d+[а-яіїєґ]?(/\d+[а-яіїєґ]?)?(-\d+)?", h):
            base = None
            continue
        out.append(h)
        m = re.fullmatch(r"(\d+)[а-яіїєґ]", h)
        base = m.group(1) if m else None
    return out


def if_page_rows(page):
    """Строки таблицы по порядку символов в PDF: длинное название села, вылезшее в соседнюю колонку, остаётся своим."""
    out = []
    for tb in page.find_tables():
        for row in tb.rows:
            cells = [c for c in row.cells]
            if any(c is None for c in cells): continue
            top, bottom = row.bbox[1], row.bbox[3]
            chars = [ch for ch in page.chars if top - 1 <= (ch["top"] + ch["bottom"]) / 2 <= bottom + 1
                     and cells[0][0] - 1 <= ch["x0"] <= cells[-1][2] + 1]
            # Обычно символ относится к ячейке, в которую попадает его середина. Если в ячейке символы налезают
            # друг на друга, туда вылез текст соседней ячейки — тогда делим по порядку символов в PDF.
            def colof(x):
                return next((i for i, c in enumerate(cells) if c[0] <= x < c[2]), len(cells) - 1)
            bycol = [[] for _ in cells]
            for ch in chars:
                bycol[colof((ch["x0"] + ch["x1"]) / 2)].append(ch)
            overlap = False
            for cs in bycol:
                cs2 = sorted(cs, key=lambda ch: (round(ch["top"]), ch["x0"]))
                for a, b in zip(cs2, cs2[1:]):
                    if abs(a["top"] - b["top"]) <= 2 and b["x0"] < a["x1"] - 1 and b["text"].strip() and a["text"].strip():
                        overlap = True
            runs, cur, prev = [], None, None
            if not overlap:
                for i, cs in enumerate(bycol):
                    if cs:
                        runs.append({"col": i, "chars": sorted(cs, key=lambda ch: (round(ch["top"]), ch["x0"]))})
                chars = []
            for ch in chars:
                new = prev is None or abs(ch["top"] - prev["top"]) > 2 or ch["x0"] < prev["x1"] - 1 or ch["x0"] - prev["x1"] > 12
                if new:
                    col = colof(ch["x0"] + 0.5)
                    cur = {"col": col, "chars": []}; runs.append(cur)
                cur["chars"].append(ch); prev = ch
            texts = []
            for i in range(len(cells)):
                rs = sorted((r for r in runs if r["col"] == i), key=lambda r: (round(r["chars"][0]["top"]), r["chars"][0]["x0"]))
                s, last = "", None
                for r in rs:
                    for ch in r["chars"]:
                        if last is not None:
                            if abs(ch["top"] - last["top"]) > 2: s += "\n"
                            elif ch["x0"] - last["x1"] > 1.2 and not s.endswith(" ") and ch["text"] != " ": s += " "
                        s += ch["text"]; last = ch
                texts.append(" ".join(s.split(" ")).strip())
            out.append(texts)
    return out


def ivano_frankivsk(log=print, old=None):
    try:
        import pdfplumber
    except ImportError:  # в запущенном цикле сборщика пакета может ещё не быть
        import subprocess, sys
        subprocess.run([sys.executable, "-m", "pip", "install", "-q", "pdfplumber"], check=True)
        import pdfplumber
    links = if_links()
    sig = "|".join(f"{q}={links[q]}" for q in sorted(links))
    extra = {"sig": sig, "places": True}  # places: название улицы начинается с населённого пункта
    if old and old.get("sig") == sig:
        log("  PDF не изменились")
        return old["streets"], old.get("aliases", {}), extra
    rows = []
    for q in sorted(links):
        with pdfplumber.open(io.BytesIO(_get(links[q], 120))) as pdf:
            n = 0
            for page in pdf.pages:
                for r in if_page_rows(page):
                    if len(r) != 6 or r[0] == "Черга":
                        continue
                    if f"{r[0]}.{r[1]}" != q:
                        raise ValueError(f"{q}.pdf: строка другой подочереди {r[:2]}")
                    rows.append((q, *r[2:]))
                    n += 1
        log(f"  {q}: {n} строк")
    # Скобки в адресе приложение считает старым названием улицы, поэтому «Березівка (… ОТГ)» → «Березівка, … ОТГ».
    def unbracket(x):
        return re.sub(r"\s*\(\s*", ", ", x).replace(")", "").strip(" ,")
    rows = [(q, raion, unbracket(town), unbracket(street), cell) for q, raion, town, street, cell in rows]
    # Одноимённые сёла в разных районах различаем районом.
    raions = {}
    for _, raion, town, _, _ in rows:
        raions.setdefault(town, set()).add(raion)
    streets = {}
    for q, raion, town, street, cell in rows:
        if not town or not street:
            continue
        place = f"{town}, {raion} р-н" if len(raions[town]) > 1 else town
        title = f"{place}, {street}"
        key = street_keys(title)[0]
        s = streets.setdefault(key, {"n": title, "h": {}, "all": set()})
        hs = if_houses(cell)
        if not cell.strip():
            s["all"].add(q)  # улица без номеров — в подочереди вся улица
        for h in hs:
            qs = set(s["h"].get(h, "").split(",")) - {""}
            qs.add(q)
            s["h"][h] = ",".join(sorted(qs))
    out = {}
    for k, s in streets.items():
        qd = {}
        for h, qs in s["h"].items():
            qd.setdefault(qs, []).append(h)
        if not qd and not s["all"]:
            continue
        o = {"n": s["n"], "q": {qs: "|".join(hs) for qs, hs in qd.items()}}
        if s["all"]:
            o["all"] = ",".join(sorted(s["all"]))
        out[k] = o
    return out, {}, extra


ADDR_SOURCES = {
    "zaporizhia": ("Запоріжжяобленерго: переліки адрес за підчергами ГПВ, м. Запоріжжя",
                   "https://t.me/s/Zaporizhzhyaoblenergo_news", zaporizhia_city),
    "ivano-frankivsk": ("Прикарпаттяобленерго: графіки погодинних вимкнень за підчергами (01.10.2026–01.04.2027)",
                        IF_PAGE, ivano_frankivsk),
}


KEEP_VER = 2  # версия логики keep_missing: файл другой версии пересобирается сразу
KEEP_DAYS = 30  # столько держим дом, пропавший из официальных списков, с его последней официальной подочередью


def keep_missing(streets, old, today, log=print):
    """Дома, которые были в прошлом файле, но пропали из свежих списков, оставляем с последней официальной подочередью.

    Таблицы Запоріжжяобленерго правят вручную: 02.12 таблицы 4.2 и 5.2 стали пустыми (остался заголовок),
    03.12 из 3.2 пропала половина домов — при этом графики для этих подочередей публикуются как раньше.
    Дом физически никуда не делся, а на карте он становился серым. Поэтому дом пропадает из нашего файла,
    только если он KEEP_DAYS дней подряд отсутствует в списках. Если дом появился в другой подочереди —
    берём новую (официальную) сразу. Возвращает {улица: {дом: дата, с которой дома нет в списках}}.
    """
    if not old or not old.get("streets"):
        return {}
    prev_missing = old.get("missing") or {}
    cutoff = (dt.date.fromisoformat(today) - dt.timedelta(days=KEEP_DAYS)).isoformat()
    fresh = {k: {h for hs in v["q"].values() for h in hs.split("|")} for k, v in streets.items()}
    missing, kept, dropped = {}, 0, 0
    for key, s in old["streets"].items():
        for qs, hs in s.get("q", {}).items():
            for h in hs.split("|"):
                if not h or h in fresh.get(key, ()):
                    continue
                since = (prev_missing.get(key) or {}).get(h, today)
                if since < cutoff:
                    dropped += 1
                    continue
                st = streets.setdefault(key, {"n": s.get("n", key), "q": {}})
                q = st["q"]
                q[qs] = f"{q[qs]}|{h}" if q.get(qs) else h
                fresh.setdefault(key, set()).add(h)
                missing.setdefault(key, {})[h] = since
                kept += 1
            if s.get("all") and key not in streets:
                streets[key] = s
    if kept or dropped:
        log(f"  пропали из списков: {kept} домов оставлены с последней подочередью, {dropped} убраны (>{KEEP_DAYS} дн.)")
    return missing


BASELINE_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "addr_baseline")
# Старые снимки официальных списков, кроме {rid}.json. 27.11 таблицы ZOE были самые полные (39,7 тыс. домов):
# к 02.12 из них пропало около 15 тыс. домов (4.2 и 5.2 стали пустыми, 6.1 и 6.2 «похудели»), а графики для
# всех подочередей публикуются как раньше. Копия — фикстура тестов app/…/fixtures/addr/zaporizhia.json из коммита 63417dd.
BASELINES = {"zaporizhia": ["zaporizhia-2026-11-27.json"]}


def with_baseline(old, rid):
    """Прошлый файл + снимок списков из репозитория (addr_baseline/{rid}.json, официальные таблицы на дату снимка).

    Снимок нужен, если прошлый файл уже успел «похудеть» до того, как заработал keep_missing:
    дома из снимка, которых нет в прошлом файле, считаются пропавшими с даты снимка.
    Снимков может быть несколько (BASELINES), более новый главнее: дом из старого берём, только если его нет нигде.
    """
    out = {"streets": {k: {"n": v.get("n", k), "q": dict(v.get("q", {})), **({"all": v["all"]} if v.get("all") else {})}
                       for k, v in ((old or {}).get("streets") or {}).items()},
           "missing": {k: dict(v) for k, v in ((old or {}).get("missing") or {}).items()}}
    have = {k: {h for hs in v["q"].values() for h in hs.split("|")} for k, v in out["streets"].items()}
    for name in [f"{rid}.json"] + BASELINES.get(rid, []):
        base = _baseline(name)
        if base:
            _add_baseline(out, have, base)
    return out


def _baseline(name):
    path = os.path.join(BASELINE_DIR, name)
    try:
        if os.path.exists(path):
            return json.load(open(path))
        # loop.sh берёт из main только .py — снимок читаем из репозитория по сети
        return json.loads(_get(f"https://raw.githubusercontent.com/OrlanDooos/svetlyachok/main/collector/addr_baseline/{name}"))
    except Exception:
        return None


def _add_baseline(out, have, base):
    since = base["generatedAt"][:10]
    for key, s in base["streets"].items():
        for qs, hs in s.get("q", {}).items():
            for h in hs.split("|"):
                if not h or h in have.get(key, ()):
                    continue
                st = out["streets"].setdefault(key, {"n": s.get("n", key), "q": {}})
                st["q"][qs] = f"{st['q'][qs]}|{h}" if st["q"].get(qs) else h
                have.setdefault(key, set()).add(h)
                out["missing"].setdefault(key, {}).setdefault(h, since)


def update(out_dir, now, log=print, max_age_hours=24):
    """Обновляет файлы адресов не чаще раза в сутки: списки меняются редко."""
    d = os.path.join(out_dir, "v1", "addr")
    os.makedirs(d, exist_ok=True)
    for rid, (title, src, fn) in ADDR_SOURCES.items():
        path = os.path.join(d, f"{rid}.json")
        old = None
        if os.path.exists(path):
            try:
                old = json.load(open(path))
                age = now - dt.datetime.fromisoformat(old["generatedAt"])
                # Файл, собранный до keep_missing (без отметки keep), пересобираем сразу — вернуть дома из снимка.
                # Запоріжжя читаем раз в час: таблицы облэнерго бывают недосчитаны, ловим момент, когда они полные.
                hours = 1 if rid == "zaporizhia" else max_age_hours
                if age < dt.timedelta(hours=hours) and (rid != "zaporizhia" or old.get("keep") == KEEP_VER):
                    continue
            except Exception:
                pass
        log(f"→ адреса {rid}")
        try:
            # Источник с PDF сравнивает ссылки со старым файлом и не разбирает их заново, если ничего не поменялось.
            res = fn(log, old) if fn.__code__.co_argcount > 1 else fn(log)
            streets, aliases = res[0], res[1]
            body = {"region": rid, "title": title, "source": src, "generatedAt": now.isoformat(timespec="seconds"),
                    "streets": streets, "aliases": aliases}
            if len(res) > 2:
                body.update(res[2])
            # Город Запоріжжя: таблицы правят вручную и иногда опустошают — не теряем дома (см. keep_missing).
            if rid == "zaporizhia":
                body["keep"] = KEEP_VER
                missing = keep_missing(streets, with_baseline(old, rid), now.date().isoformat(), log)
                if missing:
                    body["missing"] = missing
            json.dump(body, open(path, "w"), ensure_ascii=False, separators=(",", ":"))
            log(f"  ok: улиц {len(streets)}, домов {sum(len(v.split('|')) for s in streets.values() for v in s['q'].values())}")
        except Exception as e:
            log(f"  ошибка адресов {rid}: {e}")
