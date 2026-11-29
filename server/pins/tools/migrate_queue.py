"""Одноразово: переносит очередь адресов из addr_queue (строка на дом) в addr_qchunk (строка на 250 домов).

Запуск (переменные из signing/cloudflare.env): python3 server/pins/tools/migrate_queue.py
Таблицу addr_queue не удаляем: удаление 32 тыс. строк тоже считается записями D1.
"""
import json
import os
import urllib.request

DB = "cd6ca06d-5fac-477e-8155-71ae29500cbd"
QCHUNK = 250
URL = f"https://api.cloudflare.com/client/v4/accounts/{os.environ['CLOUDFLARE_ACCOUNT_ID']}/d1/database/{DB}/query"


def q(sql, params=()):
    req = urllib.request.Request(URL, data=json.dumps({"sql": sql, "params": list(params)}).encode(), method="POST",
                                 headers={"Authorization": f"Bearer {os.environ['CLOUDFLARE_API_TOKEN']}",
                                          "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=120) as r:
        out = json.load(r)
    if not out.get("success"):
        raise RuntimeError(out)
    return out["result"][0]["results"]


schema = open(os.path.join(os.path.dirname(__file__), "..", "schema.sql")).read()
for stmt in schema.split(";"):
    if "addr_qchunk" in stmt or "addr_found" in stmt:
        q(stmt.strip())
if q("SELECT COUNT(*) AS n FROM addr_qchunk")[0]["n"]:
    raise SystemExit("addr_qchunk уже заполнена — перенос не нужен")
for (region,) in [(r["region"],) for r in q("SELECT DISTINCT region FROM addr_queue")]:
    rows = q("SELECT way, ring, prio FROM addr_queue WHERE region=?1 ORDER BY prio, way", [region])
    items = [[r["way"], json.loads(r["ring"]), r["prio"]] for r in rows]
    for i in range(0, len(items), QCHUNK):
        q("INSERT INTO addr_qchunk (region, n, items) VALUES (?1, ?2, ?3)", [region, i // QCHUNK, json.dumps(items[i:i + QCHUNK])])
    print(region, len(items), "домов,", (len(items) + QCHUNK - 1) // QCHUNK, "частей")
