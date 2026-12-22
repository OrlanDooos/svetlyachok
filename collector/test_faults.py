"""python3 collector/test_faults.py — разбор таблицы аварий без сети."""
import datetime as dt
import json
import tempfile
import os
import faults

row = lambda street, houses, kind, d0, t0, d1, t1: {"Вулиця": street, "Будинки": houses, "Вид робіт": kind, "Дата початку": d0,
                                                    "Час початку": t0, "Дата закінчення": d1, "Час закінчення": t1}
F, U, P = "Аварійне відключення", "Термінова", "Планова"
items = faults.build([
    row("вул. Каліброва", "10|13а|8|8а", F, "22.12.2026", "10:35", "22.12.2026", "19:00"),
    row("вул. Каліброва", "13", F, "22.12.2026", "10:35", "22.12.2026", "19:00"),
    row("вул. Автомобільна (Цимлянська)", "27", P, "25.12.2026", "10:00", "25.12.2026", "16:00"),
    row("вул. Штабна", "1", F, "22.12.2026", "", "22.10.2026", "16-00"),     # опечатки ZOE: нет начала, конец раньше начала
    row("вул. Штабна", "2", P, "25.12.2026", "", "25.12.2026", "16:00"),     # ремонт без времени не показываем
    row("вул. Штабна", "", F, "22.12.2026", "10:35", "22.12.2026", "19:00"),
])
assert items == [
    {"type": "fault", "from": None, "to": None, "streets": [{"k": ["штабна"], "h": "1"}]},
    {"type": "fault", "from": "2026-12-22T10:35", "to": "2026-12-22T19:00", "streets": [{"k": ["каліброва"], "h": "8|8а|10|13|13а"}]},
    {"type": "planned", "from": "2026-12-25T10:00", "to": "2026-12-25T16:00", "streets": [{"k": ["автомобільна", "цимлянська"], "h": "27"}]},
], items
assert faults.moment("22.12.2026", "24:00") == dt.datetime(2026, 12, 23)
assert faults.moment("31.02.2026", "10:00") is None

body = json.dumps([row("вул. Штабна", "1", U, "22.12.2026", "08:00", "22.12.2026", "15:00")], ensure_ascii=False)
assert len(faults.parse_response(")]}'\n" + json.dumps([["op.exec", [0, body]], ["di", 1]]))) == 1
for bad in (")]}'\n[[\"op.exec\",[1,\"err\"]]]", ")]}'\n[[\"op.exec\",[0,\"[{}]\"]]]"):
    try:
        faults.parse_response(bad)
    except ValueError:
        continue
    raise AssertionError(bad)

# Источник не ответил или таблица пуста — прошлый список и его время проверки остаются.
with tempfile.TemporaryDirectory() as d:
    os.makedirs(d + "/v1")
    t0 = dt.datetime(2026, 12, 22, 17, 0, tzinfo=dt.timezone(dt.timedelta(hours=2)))
    first = faults.update(d, t0, lambda *_: None, lambda: json.loads(body))
    assert faults.update(d, t0 + dt.timedelta(hours=1), lambda *_: None, lambda: []) == first
    def fail(): raise OSError("нет сети")
    assert faults.update(d, t0 + dt.timedelta(hours=1), lambda *_: None, fail) == first
print("ok")
