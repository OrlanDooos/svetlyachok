"""Заполнять адреса сначала в заданном районе: сохраняет район на сервере и сразу переставляет текущую очередь.

Запуск (переменные из signing/cloudflare.env, нужен SVETLO_ADMIN_KEY):
  python3 server/pins/tools/prioritize.py <область> <район.json>
район.json: {"polys": [[[lon, lat], …], …], "center": [lon, lat]} — в git не кладём (это может быть чей-то дом).
Дальше ночная сборка карт (build_maps.py) сама ставит дома района в начало очереди.
Стоит записей D1 ≈ числу частей очереди (≈130), один раз.
"""
import json
import os
import sys
import urllib.request

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "..", "collector", "maps"))
from build_maps import _in_ring, priority_first  # noqa: E402

DB = "cd6ca06d-5fac-477e-8155-71ae29500cbd"
QCHUNK = 250
PRIO_BASE = -100000   # части района получают отрицательные номера: cron берёт часть с наименьшим n
URL = f"https://api.cloudflare.com/client/v4/accounts/{os.environ['CLOUDFLARE_ACCOUNT_ID']}/d1/database/{DB}/query"
PINS = os.environ.get("PINS_URL", "https://svetlyachok-pins.svetlyachok.workers.dev")


def q(sql, params=()):
    req = urllib.request.Request(URL, data=json.dumps({"sql": sql, "params": list(params)}).encode(), method="POST",
                                 headers={"Authorization": f"Bearer {os.environ['CLOUDFLARE_API_TOKEN']}",
                                          "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=120) as r:
        out = json.load(r)
    if not out.get("success"):
        raise RuntimeError(out)
    return out["result"][0]["results"]


region, area_file = sys.argv[1], sys.argv[2]
area = json.load(open(area_file))
req = urllib.request.Request(f"{PINS}/addr/v1/{region}/priority", data=json.dumps(area).encode(), method="PUT",
                             headers={"Authorization": f"Bearer {os.environ['SVETLO_ADMIN_KEY']}",
                                      "Content-Type": "application/json", "User-Agent": "svetlyachok-tools"})
print(urllib.request.urlopen(req, timeout=60).read().decode())

chunks = q("SELECT n, items FROM addr_qchunk WHERE region=?1 ORDER BY n", [region])
old_n = [c["n"] for c in chunks]
items = [i for c in chunks for i in json.loads(c["items"])]
inside = {i[0] for i in items if any(_in_ring(r, sum(p[0] for p in i[1]) / len(i[1]), sum(p[1] for p in i[1]) / len(i[1]))
                                     for r in area["polys"])}
queue = priority_first([{"way": i[0], "ring": i[1], "prio": i[2] if len(i) > 2 else 0, "_i": i} for i in items],
                       area["polys"], area.get("center"))
first = [x["_i"] for x in queue if x["way"] in inside]
rest = [x["_i"] for x in queue if x["way"] not in inside]
print(f"{region}: в очереди {len(items)} домов, из них в районе {len(first)}")
# Сначала пишем новые части под свободными номерами, потом удаляем старые: если cron сработает посередине,
# дом в худшем случае спросят у Visicom дважды, но ни один не потеряется.
top = max([n for n in old_n if n >= 0], default=-1) + 1
new_n = set()
for base, lst in ((PRIO_BASE, first), (top, rest)):
    for k in range(0, len(lst), QCHUNK):
        new_n.add(base + k // QCHUNK)
        q("INSERT OR REPLACE INTO addr_qchunk (region, n, items) VALUES (?1, ?2, ?3)",
          [region, base + k // QCHUNK, json.dumps(lst[k:k + QCHUNK], separators=(",", ":"))])
old_n = [n for n in old_n if n not in new_n]
for k in range(0, len(old_n), 50):
    part = old_n[k:k + 50]
    q(f"DELETE FROM addr_qchunk WHERE region=?1 AND n IN ({','.join(str(int(n)) for n in part)})", [region])
left = q("SELECT COUNT(*) AS c, SUM(json_array_length(items)) AS h FROM addr_qchunk WHERE region=?1", [region])[0]
print(f"готово: {left['c']} частей, {left['h']} домов")
