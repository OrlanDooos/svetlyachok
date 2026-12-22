"""python3 collector/test_collect.py — разбор объявлений и очереди домов, без сети (настоящие посты, декабрь 2026)."""
import datetime as dt

import collect as c
from addresses import keep_missing
from watchdog import maps_problems

K = c.KYIV
on = lambda t: c.detect_mode(t) == "emergency"

# Объявления, которые раньше пропускали.
assert on("О 09:24 ГАВ на Сумщині введені в повному обсязі - для 10 черг.")
assert on("О 16:35 на Сумщині додатково введені Спеціальні графіки аварійних відключень (СГАВ) для 1 черги.")
assert on("О 13:32 графіки аварійних відключень застосовано в повному обсязі - для 10 черг, відповідно до команди з НЕК \"Укренерго\".")
assert on("О 09:51 заміна споживачів за ГАВ: знеструмлені 6-10 черги, ввімкнені 1-5 черги. Продовжують діяти  ГПВ.")
# Отмена части черг — не отмена аварийных и не новое объявление.
assert not on("О 16:28 відміна 5 черг ГАВ (ввімкнені 1-5 черги).")
# Отмена для районов (Ивано-Франковск, 18.12).
off = "З 11:30 для споживачів Верховинського та Косівського районів графіки аварійних вимкнень застосовуватися не будуть."
assert not on(off) and c.lifted(off)

# Объявление на будущее: режим меняется, только когда наступит время.
when = dt.datetime(2026, 12, 21, 18, 0, tzinfo=K)
p = c.planned_emergency("Сьогодні з 23:00 до 11:00 в області будуть застосовані графіки аварійних відключень.", when)
assert p and p["from"].startswith("2026-12-21T23:00") and p["to"].startswith("2026-12-22T11:00"), p
assert c.merge_planned([p], [], None, when) == [p]
assert c.merge_planned([p], [], when + dt.timedelta(hours=1), when + dt.timedelta(hours=2)) == []   # отменили
assert c.merge_planned([p], [], None, dt.datetime(2026, 12, 22, 12, 0, tzinfo=K)) == []             # закончилось

# Дом пропал из списков облэнерго: держим последнюю подочередь без срока, новая официальная важнее.
old = {"streets": {"а": {"n": "А", "q": {"3.2": "1|2"}}}, "missing": {"а": {"1": "2026-09-01"}}}
streets = {"а": {"n": "А", "q": {"4.1": "2"}}}
missing = keep_missing(streets, old, "2026-12-22", log=lambda *_: None)
assert streets["а"]["q"] == {"4.1": "2", "3.2": "1"} and missing == {"а": {"1": "2026-09-01"}}, (streets, missing)

# Сторож карт.
import json, os, tempfile
root = tempfile.mkdtemp()
now = dt.datetime(2026, 12, 22, 12, 0, tzinfo=K)
assert maps_problems(root, now) is None
os.makedirs(f"{root}/v1/maps")
json.dump({"zp": {"builtAt": "2026-12-22T03:00:00+00:00"}}, open(f"{root}/v1/maps/index.json", "w"))
assert maps_problems(root, now) == {}
json.dump({"zp": {"public": "2026-12-22T03:00:00+00:00", "server": "2026-12-19T03:00:00+00:00"}}, open(f"{root}/v1/maps/status.json", "w"))
assert list(maps_problems(root, now)) == ["maps:zp:server"]

# Сайт, который не отвечает: сначала 3 попытки, потом одна короткая, раз в 15 минут — одна полная; ответил — всё как обычно.
import io, time, urllib.error
c.CACHE = tempfile.mkdtemp()
calls, answer = [], [TimeoutError("timed out")]
def urlopen(req, timeout):
    calls.append(timeout)
    if isinstance(answer[0], Exception): raise answer[0]
    return io.BytesIO(answer[0])
def attempt():
    calls.clear()
    try: return c.fetch("https://down.example/x")
    except Exception: return None
real, clock, sleep = c.urllib.request.urlopen, c.time.time, c.time.sleep
t = [1000.0]
c.urllib.request.urlopen, c.time.time, c.time.sleep = urlopen, lambda: t[0], lambda s: None
attempt(); assert calls == [40, 40, 40], calls
attempt(); assert calls == [8], calls
t[0] += 901; attempt(); assert calls == [40], calls
attempt(); assert calls == [8], calls
answer[0] = b"ok"; assert attempt() == "ok"
answer[0] = urllib.error.HTTPError("u", 503, "x", {}, None); attempt(); attempt(); assert calls == [40, 40, 40], calls
c.urllib.request.urlopen, c.time.time, c.time.sleep = real, clock, sleep
print("ok")
