// node test-home.mjs — «світло за фактом» на настоящем SQLite (вместо D1) и подменённом Telegram.
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { route, command, scheduled, apply, validateBeat, newCode, CODE, when, duration, MAX_CHATS } from "./src/home.js";

const db = new DatabaseSync(":memory:");
db.exec(readFileSync(new URL("./migrations/2026-12-homes.sql", import.meta.url), "utf8"));
const DB = { prepare: sql => { const st = db.prepare(sql); let args = {}; const o = {
  bind: (...a) => { args = Object.fromEntries(a.map((v, i) => [`?${i + 1}`, v])); return o; },
  first: async () => st.get(args) ?? null,
  all: async () => ({ results: st.all(args) }),
  run: async () => ({ meta: { changes: Number(st.run(args).changes) } }),
}; return o; } };
const env = { DB, TG_BOT_TOKEN: "t" };
let sent = [], blocked = null;
globalThis.fetch = async (u, o) => {
  const b = JSON.parse(o.body);
  if (b.chat_id === blocked) return { status: 403, json: async () => ({ ok: false, error_code: 403 }) };
  sent.push([b.chat_id, b.text]); return { status: 200, json: async () => ({ ok: true, result: {} }) };
};
const json = (o, status = 200) => ({ status, o });
let ip = 0;
const call = (method, path, body) => route({ method, headers: new Headers({ "cf-connecting-ip": "10.0.0." + ip }), json: async () => body }, env, new URL("https://x" + path), json);
const row = id => db.prepare("SELECT * FROM homes WHERE id=?").get(id);
const back = (id, sec) => db.prepare("UPDATE homes SET seen=seen-?, since=since-? WHERE id=?").run(sec, sec, id);

for (let i = 0; i < 200; i++) assert.match(newCode(), CODE);
assert.strictEqual(duration(97 * 60, "uk"), "1 год 37 хв");
assert.strictEqual(duration(7200, "ru"), "2 ч");
assert.strictEqual(duration(20, "en"), "1 min");
const T0 = Date.parse("2026-12-22T12:03:00Z") / 1000;
assert.strictEqual(when(T0, T0 + 60), "14:03");
assert.strictEqual(when(T0, T0 + 86400), "22.12 14:03");

// Чистая логика: свет пропал вместе с интернетом, датчик прислал оба события потом — верное время обоих.
const h0 = { name: "Дім <1>", lang: "uk", power: 1, since: T0 - 9999, lost: 1, log: "[]" };
const r = apply(h0, { power: 1, ev: [{ p: 1, ago: 60 }, { p: 0, ago: 60 + 97 * 60 }] }, T0);
assert.match(r.msg, /світло є.*з 14:02\. Не було з 12:25 \(1 год 37 хв\)/);
assert.ok(r.msg.includes("&lt;1&gt;"));
assert.deepStrictEqual(JSON.parse(r.next.log), [[0, T0 - 98 * 60], [1, T0 - 60]]);
assert.match(apply(h0, { power: 1 }, T0).msg, /не зникало/);
assert.strictEqual(apply({ ...h0, lost: 0 }, { power: 1 }, T0).msg, null);

assert.strictEqual((await call("POST", "/home", { name: "", lang: "uk", power: 1 })).status, 400);
const { o: s } = await call("POST", "/home", { name: "Дім", lang: "uk", power: 1 });
assert.ok(s.id && s.key && CODE.test(s.code));
assert.ok(validateBeat({ id: s.id, key: s.key, power: 1, ev: [{ p: 0, ago: -5 }] }));

// Подписка: дважды — один раз в списке; чужой /start не наш.
assert.match(await command(env, "77", `/start h_${s.code}`), /Готово[\s\S]*світло є/);
await command(env, "77", `/start h_${s.code}`);
await command(env, "-100", `/start@svitlyachokUA_bot h_${s.code.toLowerCase()}`);
assert.deepStrictEqual(JSON.parse(row(s.id).chats), ["77", "-100"]);
assert.strictEqual(await command(env, "77", "/start claim"), null);
assert.strictEqual(await command(env, "77", "привіт"), null);
assert.match(await command(env, "77", "/start h_AAAAAAAAAA"), /немає/);

// Чужой ключ не подходит.
assert.strictEqual((await call("POST", "/home/beat", { id: s.id, key: s.id, power: 0 })).status, 404);

const beat = (power, ev) => call("POST", "/home/beat", { id: s.id, key: s.key, power, ev });
assert.strictEqual((await beat(1)).o.chats, 2);
assert.strictEqual(sent.length, 0);
await beat(0, [{ p: 0, ago: 30 }]);
assert.strictEqual(sent.length, 2); assert.match(sent[0][1], /світло зникло/);
sent = []; await beat(1, [{ p: 1, ago: 20 }]);
assert.match(sent[0][1], /світло є/);

// Молчание: одно сообщение, повторный cron молчит; вернулся без изменений — «не зникало».
sent = []; await scheduled(env); assert.strictEqual(sent.length, 0);
back(s.id, 13 * 60); await scheduled(env); await scheduled(env);
assert.strictEqual(sent.length, 2); assert.match(sent[0][1], /датчик мовчить/);
let st = (await call("GET", "/home?code=" + s.code)).o;
assert.deepStrictEqual([st.name, st.power, st.lost, st.log.length], ["Дім", 1, 1, 2]);
assert.ok(!("chats" in st) && !("id" in st));
sent = []; await beat(1); assert.match(sent[0][1], /не зникало/);

// Света нет: датчик на батарее отмечается редко, 13 минут тишины — не повод.
await beat(0); sent = []; back(s.id, 13 * 60); await scheduled(env); assert.strictEqual(sent.length, 0);
back(s.id, 50 * 60); await scheduled(env); assert.match(sent[0][1], /розрядився/);

// Бота заблокировали — чат отписан; /stop отписывает.
blocked = "77"; await beat(1); assert.deepStrictEqual(JSON.parse(row(s.id).chats), ["-100"]); blocked = null;
assert.match(await command(env, "-100", "/stop"), /більше не буде/);
assert.match(await command(env, "-100", "/stop"), /не підписаний/);
assert.strictEqual(row(s.id).chats, "[]");
for (let i = 0; i < MAX_CHATS; i++) await command(env, "c" + i, `/start h_${s.code}`);
assert.match(await command(env, "c99", `/start h_${s.code}`), /забагато/);

sent = []; assert.strictEqual((await call("POST", "/home/delete", { id: s.id, key: s.key })).status, 200);
assert.strictEqual(sent.length, MAX_CHATS); assert.strictEqual(row(s.id), undefined);
assert.strictEqual((await call("GET", "/home?code=" + s.code)).status, 404);

// Лимиты: 5 на адрес в сутки; давно молчащие удаляются.
ip = 1; const ids = [];
for (let i = 0; i < 5; i++) ids.push((await call("POST", "/home", { name: "a", lang: "en", power: 0 })).o.id);
assert.strictEqual((await call("POST", "/home", { name: "a", lang: "en", power: 0 })).status, 429);
back(ids[0], 31 * 86400); await scheduled(env); assert.strictEqual(row(ids[0]), undefined); assert.ok(row(ids[1]));
console.log("home ok");
