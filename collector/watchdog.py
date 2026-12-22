"""Сторож данных: если у какой-то области нет графика на сегодня, или данные давно не обновлялись,
или источник сломан — открывает issue в репозитории (GitHub сам пришлёт уведомление владельцу).
Когда проблема ушла — закрывает issue с комментарием.

Запускается из collector/loop.sh после каждого сбора и отдельно по расписанию (watchdog.yml),
чтобы заметить и остановку самого сборщика.
Использование: python3 collector/watchdog.py <папка с v1/>
"""
import datetime as dt
import json
import os
import sys
import urllib.request
from zoneinfo import ZoneInfo

KYIV = ZoneInfo("Europe/Kyiv")
LABEL = "watchdog"
STALE_MIN = 45        # данные старше — сборщик, похоже, стоит
# Источник отдаёт ошибку дольше — тревога. Сайты облэнерго и volt-outage.com часто лежат 1–2 часа
# (503, таймауты), а приложение всё это время показывает последний собранный график, поэтому
# короткие сбои — не повод будить человека. Если из-за сбоя пропал график на сегодня, сработает
# отдельная проверка «нет графика».
BROKEN_MIN = 180
MAPS_HOURS = 50       # карту собирают раз в сутки: тревога после двух пропусков подряд
FAULTS_MIN = 360      # столько минут список аварий по домам может не обновляться
TODAY_HOUR = 7        # с этого часа график на сегодня обязан быть


def problems(root, now):
    """{ключ: (заголовок, текст)} — что сейчас не так."""
    out = {}
    idx_path = os.path.join(root, "v1", "regions.json")
    if not os.path.exists(idx_path):
        return {"index": ("Нет файла regions.json", "Сборщик не опубликовал список областей.")}
    idx = json.load(open(idx_path))
    gen = dt.datetime.fromisoformat(idx["generatedAt"])
    age = (now - gen).total_seconds() / 60
    if age > STALE_MIN:
        out["stale"] = ("Данные не обновлялись %d мин" % age,
                        f"Последний сбор: {idx['generatedAt']}. Похоже, сборщик (collect.yml) не работает — "
                        "проверьте Actions и при необходимости запустите Collect schedules вручную.")
    today = now.date().isoformat()
    for r in idx["regions"]:
        rid, name = r["id"], r.get("name", r["id"])
        path = os.path.join(root, "v1", f"{rid}.json")
        body = json.load(open(path)) if os.path.exists(path) else {}
        if not r.get("ok"):
            since = body.get("checkedAt")
            mins = (now - dt.datetime.fromisoformat(since)).total_seconds() / 60 if since else 10**6
            if mins > BROKEN_MIN:
                out[f"broken:{rid}"] = (f"{name}: источник не отвечает {int(mins // 60)} ч",
                                        f"Ошибка: {r.get('error')}\nПоследний удачный сбор: {since or 'никогда'}.")
        if r.get("faults"):
            mins = (now - dt.datetime.fromisoformat(r["faults"]["checkedAt"])).total_seconds() / 60
            if mins > FAULTS_MIN:
                out[f"faults:{rid}"] = (f"{name}: список аварий по домам не обновлялся {int(mins // 60)} ч",
                                        f"Последний удачный сбор: {r['faults']['checkedAt']}. Приложение аварии по домам "
                                        "сейчас не показывает. Источник и разбор: collector/faults.py.")
        # К 07:00 график на сегодня уже должен быть. Обычно его публикуют накануне вечером, но
        # Харьковское и Николаевское облэнерго иногда выкладывают его только ночью или под утро.
        # Области, где облэнерго публикует только режим (график картинкой), и дни без ГПВ — не ошибка.
        if now.hour >= TODAY_HOUR and today not in (body.get("days") or {}) and body.get("queueSchedules", True) \
                and body.get("mode") not in ("none", "emergency", "blackout"):
            out[f"today:{rid}"] = (f"{name}: нет графика на {today}",
                                   f"В приложении у этой области «нет графика». Источник: {body.get('source')}.\n"
                                   f"Есть дни: {', '.join(sorted(body.get('days') or {})) or 'нет'}.")
    return out


def maps_problems(root, now):
    """Карты домов, которые давно не пересобирались. None — сведений о картах в этой папке нет."""
    folder = os.path.join(root, "v1", "maps")
    if not os.path.exists(os.path.join(folder, "index.json")):
        return None
    built = {cid: {"public": m["builtAt"]} for cid, m in json.load(open(os.path.join(folder, "index.json"))).items()}
    if os.path.exists(os.path.join(folder, "status.json")):
        for cid, st in json.load(open(os.path.join(folder, "status.json"))).items():
            built.setdefault(cid, {}).update(st)
    out = {}
    for cid, st in built.items():
        for kind, when in st.items():
            hours = (now - dt.datetime.fromisoformat(when)).total_seconds() / 3600
            if hours > MAPS_HOURS:
                what = "карта на сервере" if kind == "server" else "карта"
                out[f"maps:{cid}:{kind}"] = (f"{cid}: {what} не обновлялась {int(hours // 24)} дн.",
                                             f"Последняя удачная сборка: {when}. Приложение показывает прошлую карту. "
                                             "Смотрите задачу Build maps (maps.yml) в Actions.")
    return out


def unclassified(root):
    """Посты облэнерго/Укренерго про аварийные отключения, которые сборщик не смог разобрать
    (опечатка, новая формулировка). Файл пишет collect.py; None — файла нет (запуск по данным из ветки)."""
    path = os.path.join(root, "unclassified.json")
    if not os.path.exists(path):
        return None
    out = {}
    for key, p in json.load(open(path)).items():
        out[f"post:{key}"] = ("Непонятный пост про аварийные отключения",
                              f"Источник: {p['where']}, {p['when']}.\n\n{p['text']}\n\n"
                              "Сборщик не понял, введены аварийные отключения или отменены: режим в приложении "
                              "мог не обновиться. Нужно поправить разбор в collector/collect.py (detect_mode/lifted), "
                              "потом закрыть этот issue вручную.")
    return out


def gh(method, path, data=None):
    req = urllib.request.Request(f"https://api.github.com/repos/{os.environ['GITHUB_REPOSITORY']}{path}",
                                 method=method, data=json.dumps(data).encode() if data is not None else None,
                                 headers={"Authorization": f"Bearer {os.environ['GITHUB_TOKEN']}",
                                          "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"null")


def sync(found, managed=lambda key: True):
    """Открывает issue на новые проблемы, закрывает решённые (только с ключами, которые проверяли сейчас).
    Ключ проблемы хранится в теле issue."""
    open_issues = gh("GET", f"/issues?state=open&labels={LABEL}&per_page=100") or []
    by_key = {}
    for i in open_issues:
        for line in (i.get("body") or "").splitlines():
            if line.startswith("<!-- key: "):
                by_key[line[10:].split(" -->")[0]] = i
    for key, (title, text) in found.items():
        if key not in by_key:
            gh("POST", "/issues", {"title": f"⚠️ {title}", "labels": [LABEL],
                                   "body": f"{text}\n\n" + ("" if key.startswith("post:") else "Issue закроется сам, когда проблема исчезнет.\n") + f"<!-- key: {key} -->"})
            print("открыт issue:", title)
    for key, i in by_key.items():
        if key not in found and managed(key):
            gh("POST", f"/issues/{i['number']}/comments", {"body": "Проблема исчезла, данные снова в порядке."})
            gh("PATCH", f"/issues/{i['number']}", {"state": "closed", "state_reason": "completed"})
            print("закрыт issue:", i["title"])


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "out")
    found = problems(root, dt.datetime.now(KYIV))
    maps = maps_problems(root, dt.datetime.now(KYIV))
    found.update(maps or {})
    posts = unclassified(root)
    found.update(posts or {})
    for k, (t, _) in found.items():
        print("ПРОБЛЕМА:", t)
    if os.environ.get("GITHUB_TOKEN") and os.environ.get("GITHUB_REPOSITORY"):
        # Issue про непонятный пост сам не закрывается (пост просто уходит из ленты, а разбор
        # так и не исправлен): его закрывают вручную после правки сборщика.
        sync(found, managed=lambda key: not key.startswith("post:") and (maps is not None or not key.startswith("maps:")))


if __name__ == "__main__":
    main()
