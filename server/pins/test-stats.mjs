// node test-stats.mjs — анонимный счётчик пользователей на настоящем SQLite (вместо D1).
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { ping, collect, snapshot, statsText, validatePing, pingUpdate, kyivDay, kyivMinutes, minusDays, scheduled } from "./src/stats.js";

const db = new DatabaseSync(":memory:");
db.exec(readFileSync(new URL("./migrations/2026-12-installs.sql", import.meta.url), "utf8"));
let writes = 0;
const DB = { prepare: sql => { const st = db.prepare(sql); let args = []; const o = {
  bind: (...a) => { args = a.map(v => v === undefined ? null : v); return o; },
  first: async () => st.get(...args) ?? null,
  all: async () => ({ results: st.all(...args) }),
  run: async () => { const r = st.run(...args); writes += Number(r.changes); return r; },
}; return o; } };
const env = { DB };
const json = (o, status = 200) => ({ status, o });
const req = b => ({ json: async () => b });
const A = "0f8fad5b-d9cb-469f-a165-70867728950e", B = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
const base = { app: "1.17", code: 41, build: "main", region: "zaporizhia" };

assert.strictEqual(validatePing({ install: A, ...base }), null);
assert.ok(validatePing({ install: "x", ...base }));
assert.ok(validatePing({ install: A, ...base, build: "evil" }));
assert.ok(validatePing({ install: A, ...base, region: "<b>" }));

assert.strictEqual((await ping(req({ install: A, ...base, fg: false }), env, json)).status, 200);
assert.strictEqual(writes, 1);
await ping(req({ install: A, ...base, fg: false }), env, json);            // повтор в тот же день — без записи
assert.strictEqual(writes, 1);
await ping(req({ install: A, ...base, fg: true }), env, json);             // открыли — одна запись
assert.strictEqual(writes, 2);
await ping(req({ install: A, ...base, fg: false }), env, json);            // фон после открытия ничего не стирает
assert.strictEqual(writes, 2);
await ping(req({ install: B, ...base, build: "own", region: "kyiv-city", fg: false }), env, json);
assert.strictEqual((await ping(req({ install: B, ...base, build: "bad" }), env, json)).status, 400);

const today = kyivDay();
db.prepare("INSERT INTO installs VALUES (?, ?, ?, NULL, '1.16', 'main', 'dnipro')").run("11111111-1111-1111-1111-111111111111", minusDays(today, 20), minusDays(today, 10));
const s = await collect(env);
assert.deepStrictEqual([s.total, s.d1, s.f1, s.new1, s.d7, s.d30], [3, 2, 1, 2, 2, 3]);
assert.deepStrictEqual(s.build.map(r => [r.k, r.n]).sort(), [["main", 1], ["own", 1]]);
await snapshot(env, s);
const s2 = await collect(env);
assert.strictEqual(s2.days.length, 1);
const t = statsText(s2, { zaporizhia: "Запорізька" });
assert.ok(t.includes("Сегодня: <b>2</b> активных, открывали 1, новых 2"), t);
assert.ok(t.includes("Запорізька — 1") && t.includes("без Visicom — 1"), t);
console.log(t);

// Дни и время по Киеву; итог дня — только в последние 10 минут суток.
assert.strictEqual(minusDays("2026-03-01", 1), "2026-02-28");
assert.strictEqual(kyivDay(Date.parse("2026-12-02T22:30:00Z")), "2026-12-03");
assert.strictEqual(kyivMinutes(Date.parse("2026-12-02T21:55:00Z")), 23 * 60 + 55);
const w0 = writes; await scheduled(env, Date.parse("2026-12-02T20:00:00Z")); assert.strictEqual(writes, w0);
await scheduled(env, Date.parse("2026-12-02T21:55:00Z")); assert.ok(db.prepare("SELECT 1 FROM stats_day WHERE day='2026-12-02'").get());
assert.strictEqual(pingUpdate({ day: "d", fg_day: "d", app: "1", build: "main", region: "r" }, { app: "1", build: "main", region: "r", fg: true }, "d"), null);
console.log("stats ok");

// Скачивания с сайта: без базы сайта — пусто, потом — сумма по меткам.
assert.deepStrictEqual((await collect(env)).downloads, []);
db.exec(readFileSync(new URL("../site/schema.sql", import.meta.url), "utf8"));
const site = await import("../site/src/index.js");
env.SITE_DB = DB;
assert.strictEqual(site.source("shevchyk"), "shevchyk");
assert.strictEqual(site.source("<b>"), "site");
assert.strictEqual(site.source(null), "site");
await site.count(env, "shevchyk"); await site.count(env, "shevchyk"); await site.count(env, "site");
assert.deepStrictEqual((await collect(env)).downloads.map(r => ({ ...r })), [{ k: "shevchyk", n: 2 }, { k: "site", n: 1 }]);
assert.ok(statsText(await collect(env)).includes("shevchyk — 2"));
db.prepare("UPDATE downloads SET n=3000 WHERE src='site'").run();
await site.count(env, "site");                                              // потолок за день
assert.strictEqual(db.prepare("SELECT n FROM downloads WHERE src='site'").get().n, 3000);
console.log("downloads ok");
