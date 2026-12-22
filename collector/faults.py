"""Аварии и ремонты по домам: Запоріжжяобленерго, м. Запоріжжя.

Источник — открытая страница облэнерго «Планові та аварійні відключення електроенергії» (ссылка «Дізнатися причину
відсутності електропостачання» на https://www.zoe.com.ua/outage/). Она берёт строки той же функцией getOutageData,
что вызываем и мы: улица, дома через «|», вид работ, начало и конец. Когда свет вернули, строка исчезает.

Пишем v1/faults-{region}.json: {"region", "source", "checkedAt", "hash", "items": [
  {"type": "fault"|"urgent"|"planned", "from": "2026-12-22T10:35"|null, "to": …|null,
   "streets": [{"k": [ключи улицы: новое и старое имя], "h": "1|2а|14"}]}]}.
Время — киевское. Ключи улиц и домов — как в addresses.py и AddressIndex в приложении.
"""
import datetime as dt
import hashlib
import json
import os
import re
import urllib.parse
import urllib.request

from addresses import expand, street_keys

PAGE = "https://www.zoe.com.ua/outage/"
SCRIPT = "https://script.google.com/macros/s/AKfycbwW2bpU0MQ_u6x0jc6DuqbYTZwjFL71ctwlm8PEXppraZFf4-viWn2_PZHcX_S-Ekgl"
SHEET = "Свод_план"
TYPES = {"Аварійне відключення": "fault", "Термінова": "urgent", "Планова": "planned"}
EVERY = 240            # секунд между запросами: облэнерго правит список вручную, чаще незачем
FIELDS = {"Вулиця", "Будинки", "Вид робіт", "Дата початку", "Час початку", "Дата закінчення", "Час закінчення"}


def fetch_rows():
    """Строки таблицы. Протокол google.script.run — тот же запрос, что шлёт сама страница."""
    call = ["getOutageData", json.dumps([SHEET], ensure_ascii=False), None, [0], None, None, None, 0]
    req = urllib.request.Request(f"{SCRIPT}/callback?nocache_id=1",
                                 data=urllib.parse.urlencode({"request": json.dumps(call, ensure_ascii=False)}).encode(),
                                 headers={"User-Agent": "svetlyachok-collector", "X-Same-Domain": "1"})
    with urllib.request.urlopen(req, timeout=40) as r:
        return parse_response(r.read().decode("utf-8"))


def parse_response(text):
    """«)]}'\\n[["op.exec",[0,"<json>"]],…]» → список строк. Ошибка страницы — исключение, а не «аварий нет»."""
    for part in json.loads(text.split("\n", 1)[1]):
        if part[0] == "op.exec" and part[1][0] == 0:
            rows = json.loads(part[1][1])
            if isinstance(rows, list) and all(isinstance(r, dict) and FIELDS <= set(r) for r in rows):
                return rows
            raise ValueError("неожиданный формат таблицы отключений")
    raise ValueError("страница отключений не вернула данные: " + text[:120].replace("\n", " "))


def moment(date, time):
    """«22.12.2026», «16:00» (бывает «16-00», «24:00») → datetime; None, если даты или времени нет."""
    d = re.fullmatch(r"\s*(\d{1,2})\.(\d{1,2})\.(\d{4})\s*", str(date or ""))
    t = re.fullmatch(r"\s*(\d{1,2})[:.\-](\d{2})(?::\d{2})?\s*", str(time or ""))
    if not d or not t or int(t.group(1)) > 24 or int(t.group(2)) > 59:
        return None
    try:
        return dt.datetime(int(d.group(3)), int(d.group(2)), int(d.group(1))) + dt.timedelta(hours=int(t.group(1)), minutes=int(t.group(2)))
    except ValueError:
        return None


def build(rows):
    """Строки → события: одинаковые вид и время — одно событие со списком улиц."""
    groups = {}
    for r in rows:
        kind = TYPES.get(str(r["Вид робіт"]).strip())
        keys = street_keys(str(r["Вулиця"] or ""))
        houses = {h for tok in str(r["Будинки"] or "").split("|") for h in expand(tok)}
        if not kind or not keys or not houses:
            continue
        start = moment(r["Дата початку"], r["Час початку"])
        end = moment(r["Дата закінчення"], r["Час закінчення"])
        day = moment(r["Дата початку"], "00:00")
        # Опечатка в дате («22.10.2026» вместо «22.12»): конец раньше начала — срок неизвестен.
        if end and day and end <= (start or day):
            end = None
        # Ремонт без времени не показать: непонятно, когда предупреждать. Аварию без времени начала — можно, она уже идёт.
        if kind != "fault" and not (start and end):
            continue
        streets = groups.setdefault((kind, start, end), {})
        streets.setdefault(tuple(keys), set()).update(houses)
    iso = lambda t: t.isoformat(timespec="minutes") if t else None
    order = lambda g: (g[0][0], iso(g[0][1]) or "", iso(g[0][2]) or "")
    num = lambda h: (int(re.match(r"\d+", h).group()), h)
    return [{"type": k, "from": iso(a), "to": iso(b),
             "streets": [{"k": list(ks), "h": "|".join(sorted(hs, key=num))} for ks, hs in sorted(st.items())]}
            for (k, a, b), st in sorted(groups.items(), key=order)]


def update(out_dir, now, log=print, fetch=fetch_rows):
    """Обновляет файлы аварий. Возвращает {region: {"hash", "checkedAt"}} для regions.json.

    Если источник не ответил, остаётся прошлый файл со старым checkedAt: приложение само перестаёт ему верить.
    """
    path = os.path.join(out_dir, "v1", "faults-zaporizhia.json")
    old = None
    try:
        old = json.load(open(path))
    except (OSError, ValueError):
        pass
    if not old or (now - dt.datetime.fromisoformat(old["checkedAt"])).total_seconds() >= EVERY:
        try:
            rows = fetch()
            # В таблице всегда есть ремонты на неделю вперёд. Пустая — она пересчитывается, а не «всё починили».
            if not rows:
                raise ValueError("таблица отключений пуста")
            items = build(rows)
            old = {"region": "zaporizhia", "source": PAGE, "checkedAt": now.isoformat(timespec="seconds"),
                   "hash": hashlib.sha1(json.dumps(items, ensure_ascii=False, sort_keys=True).encode()).hexdigest()[:12], "items": items}
            tmp = path + ".tmp"
            with open(tmp, "w") as f:
                json.dump(old, f, ensure_ascii=False, separators=(",", ":"))
            os.replace(tmp, path)
            log(f"  аварии zaporizhia: событий {len(items)}, домов {sum(len(s['h'].split('|')) for i in items for s in i['streets'])}")
        except Exception as e:
            log(f"  ошибка аварий zaporizhia: {e}")
    return {"zaporizhia": {"hash": old["hash"], "checkedAt": old["checkedAt"]}} if old else {}
