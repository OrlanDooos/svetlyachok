// node test.mjs — проверка подсчёта подтверждений без Cloudflare.
import assert from "node:assert";
import { confirmed, validate } from "./src/index.js";
const A = "11111111-1111-1111-1111-111111111111", B = "22222222-2222-2222-2222-222222222222", C = "33333333-3333-3333-3333-333333333333";
const p = (install, lon, lat, address = "вул. Дальня, 14") => ({ install, address, lon, lat });
assert.deepStrictEqual(confirmed([p(A, 35.2034, 47.8131)]), []);                                  // одна отметка — мало
assert.strictEqual(confirmed([p(A, 35.2034, 47.8131), p(A, 35.20341, 47.8131)]).length, 0);       // одна установка дважды
const ok = confirmed([p(A, 35.2034, 47.8131), p(B, 35.20345, 47.81312)]);
assert.strictEqual(ok.length, 1); assert.strictEqual(ok[0].n, 2);
assert.strictEqual(confirmed([p(A, 35.2034, 47.8131), p(B, 35.21, 47.82)]).length, 0);          // далеко друг от друга
assert.strictEqual(confirmed([p(A, 35.2034, 47.8131), p(B, 35.2034, 47.8131), p(C, 35.25, 47.85), p("4" + C.slice(1), 35.25, 47.85)]).length, 0); // ничья двух мест
assert.strictEqual(validate({ region: "zaporizhia", address: "вул. Дальня, 14", lon: 35.2, lat: 47.8, install: A }), null);
assert.notStrictEqual(validate({ region: "kyiv", address: "вул. Дальня, 14", lon: 35.2, lat: 47.8, install: A }), null);
assert.notStrictEqual(validate({ region: "zaporizhia", address: "Дальня", lon: 35.2, lat: 47.8, install: A }), null);
console.log("ok");

// OIDC-токен GitHub Actions: подпись своим ключом вместо ключей GitHub.
import { verifyGithubOidc } from "./src/index.js";
const kp = await crypto.subtle.generateKey({ name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" }, true, ["sign", "verify"]);
const pub = { ...(await crypto.subtle.exportKey("jwk", kp.publicKey)), kid: "k1" };
const enc = o => Buffer.from(JSON.stringify(o)).toString("base64url");
async function jwt(claims) {
  const h = enc({ alg: "RS256", kid: "k1" }), b = enc(claims);
  const sig = Buffer.from(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", kp.privateKey, new TextEncoder().encode(h + "." + b))).toString("base64url");
  return `${h}.${b}.${sig}`;
}
const keys = async () => ({ keys: [pub] });
const good = { iss: "https://token.actions.githubusercontent.com", aud: "svetlyachok-data", repository: "OrlanDooos/svetlyachok", exp: 2e9 };
assert.strictEqual(await verifyGithubOidc(await jwt(good), 1.9e9, keys), true);
assert.strictEqual(await verifyGithubOidc(await jwt({ ...good, repository: "evil/repo" }), 1.9e9, keys), false);
assert.strictEqual(await verifyGithubOidc(await jwt({ ...good, aud: "x" }), 1.9e9, keys), false);
assert.strictEqual(await verifyGithubOidc(await jwt({ ...good, exp: 1 }), 1.9e9, keys), false);
const t = await jwt(good); assert.strictEqual(await verifyGithubOidc(t.slice(0, -4) + "AAAA", 1.9e9, keys), false);
console.log("oidc ok");

// Telegram-бот: отзывы и тревоги сторожа.
import { validateFeedback, feedbackMessage, diffIssues, esc, cleanCtx, parseReplies } from "./src/telegram.js";
assert.strictEqual(validateFeedback({ text: "Не бачу свою чергу", install: A }), null);
assert.notStrictEqual(validateFeedback({ text: "ok", install: A }), null);
assert.notStrictEqual(validateFeedback({ text: "x".repeat(2001), install: A }), null);
assert.notStrictEqual(validateFeedback({ text: "нормальний текст", install: "nope" }), null);
assert.ok(feedbackMessage({ text: "<script>", contact: "@me", app: "1.5" }).includes("&lt;script&gt;"));
assert.strictEqual(esc("a&b"), "a&amp;b");
assert.strictEqual(validateFeedback({ text: "Не та черга", install: A, kind: "queue", ctx: { queue: "3.2" } }), null);
assert.notStrictEqual(validateFeedback({ text: "Не та черга", install: A, kind: "spam" }), null);
assert.notStrictEqual(validateFeedback({ text: "Не та черга", install: A, ctx: { a: "x".repeat(900) } }), null);
assert.notStrictEqual(validateFeedback({ text: "Не та черга", install: A, parent: "1" }), null);
assert.deepStrictEqual(cleanCtx({ address: " вул. Хлібна, 5 ", queue: "3.2", evil: "x", status: 5 }), { address: "вул. Хлібна, 5", queue: "3.2" });
{ const m = feedbackMessage({ text: "Графік інший", kind: "schedule", ctx: { address: "вул. <b>", queue: "3.2", status: "світло є" }, app: "1.12" }, 42);
  assert.ok(m.includes("#42") && m.includes("Ошибка в графике") && m.includes("очередь 3.2") && m.includes("&lt;b&gt;") && m.includes("Приложение показывало: світло є")); }
assert.ok(feedbackMessage({ text: "дякую", parent: 42 }, 43).includes("на #42"));
assert.deepStrictEqual(parseReplies('[{"t":"ok","at":1},{"x":1}]'), [{ t: "ok", at: 1 }]);
assert.deepStrictEqual(parseReplies("oops"), []);
let d = diffIssues({}, [{ number: 7, title: "⚠️ Київ: нет графика" }]);
assert.strictEqual(d.opened.length, 1);
d = diffIssues(d.next, []);
assert.deepStrictEqual(d.closed, [{ number: 7, title: "⚠️ Київ: нет графика" }]);
console.log("bot ok");

// Visicom: разбор ответов и порядок поиска (без сети).
import { lookup, nearest, insidePoint, fill } from "./src/visicom.js";
const vf = (n, d, poly = true) => ({ type: "Feature", geometry: { type: poly ? "Polygon" : "Point" }, properties: { categories: "adr_address", name: n, street: "Дальня", street_type: "вул.", dist_meters: d } });
const fc = (...f) => ({ type: "FeatureCollection", features: f });
assert.strictEqual(nearest(fc(vf("14", 5), vf("16", 20))), "вул. Дальня, 14");
assert.strictEqual(nearest(fc(vf("14", 5), vf("16", 8))), null);
assert.strictEqual(nearest(fc(vf("14", 15))), null);
assert.deepStrictEqual(insidePoint([[0, 0], [2, 0], [2, 1], [0, 1]]), [1, 0.5]);
const sq = [[35.1, 47.8], [35.1001, 47.8], [35.1001, 47.8001], [35.1, 47.8001]];
let calls = [];
const fake = answers => async (p, g, e) => { calls.push(p); return answers.shift() || {}; };
assert.strictEqual(await lookup(sq, fake([fc(vf("14", 0))])), "вул. Дальня, 14"); assert.deepStrictEqual(calls, ["intersect"]);
calls = []; assert.strictEqual(await lookup(sq, fake([fc(vf("14", 0), vf("16", 0))])), ""); assert.strictEqual(calls.length, 1);
calls = []; assert.strictEqual(await lookup(sq, fake([{}, fc(vf("3", 0, false))])), "вул. Дальня, 3"); assert.strictEqual(calls.length, 2);
calls = []; assert.strictEqual(await lookup(sq, fake([{}, {}, fc(vf("5", 4, false))])), "вул. Дальня, 5"); assert.deepStrictEqual(calls, ["intersect", "intersect", "near"]);

// fill: дневной лимит и запись результатов (D1 подменён простым объектом).
const kv = {}, writes = [];
let chunk = { region: "zaporizhia", n: 0, items: "[]" };
const DB = {
  prepare(sql) { return { sql, args: [], bind(...a) { this.args = a; return this; },
    async run() { if (sql.includes("INTO kv")) kv.visicom_used = this.args[0]; },
    async first() { return sql.includes("kv") ? (kv.visicom_used ? { v: kv.visicom_used } : null) : chunk; } }; },
  async batch(st) { for (const s of st) { writes.push(s); if (s.sql.includes("INTO kv")) kv.visicom_used = s.args[0]; if (s.sql.startsWith("UPDATE addr_qchunk")) chunk.items = s.args[2]; } },
};
// Ответ «квадрата»: точка адреса «14» внутри дома 1; дом 2 далеко от всех адресов; дом 3 рядом с рамкой «16», но без точки.
const far = [[35.1020, 47.8010], [35.1021, 47.8010], [35.1021, 47.8011], [35.1020, 47.8011]];
const near3 = [[35.10120, 47.8], [35.10130, 47.8], [35.10130, 47.8001], [35.10120, 47.8001]];
const bf = (n, c, b) => ({ ...vf(n, 0, false), geo_centroid: { type: "Point", coordinates: c }, bbox: b });
const boxAnswer = fc(bf("14", [35.10005, 47.80005], [35.09995, 47.79995, 35.10015, 47.80015]),
                     bf("16", [35.10140, 47.80005], [35.10127, 47.79995, 35.10150, 47.80015]));
let urls = [];
const fetchFn = async url => { urls.push(url); const box = url.includes("limit=250");
  return { status: 200, ok: true, json: async () => box ? boxAnswer : fc(vf("16", 3, false)) }; };
chunk.items = JSON.stringify([[1, sq, 0], [2, far, 0], [3, near3, 0]]);
let r = await fill({ DB, VISICOM_KEY: "k", VISICOM_DAILY: "1" }, fetchFn);
assert.deepStrictEqual([r.boxes, r.done, r.found], [1, 2, 1], "один запрос: дом 1 по точке, дом 2 — пусто");
assert.strictEqual(writes.length, 3, "один запуск — три записи: счётчик, остаток очереди, найденное");
assert.deepStrictEqual(JSON.parse(writes.find(w => w.sql.includes("addr_found")).args[2]), { 1: "вул. Дальня, 14", 2: "" });
const left = JSON.parse(chunk.items);
assert.deepStrictEqual(left.map(i => [i[0], i[3]]), [[3, 6]], "дому 3 нужны только шаги «контур» и «рядом»");
r = await fill({ DB, VISICOM_KEY: "k", VISICOM_DAILY: "1" }, fetchFn);
assert.strictEqual(r.skipped, "daily limit");
writes.length = 0; urls = [];
r = await fill({ DB, VISICOM_KEY: "k", VISICOM_DAILY: "10" }, fetchFn);
assert.strictEqual(r.done, 1); assert.strictEqual(r.boxes, 0);
assert.strictEqual(urls.length, 1); assert.ok(urls[0].includes("intersect=POLYGON") && urls[0].includes("limit=5"), "шаг 1 пропущен, адрес найден по контуру");
assert.ok(writes.some(w => w.sql.startsWith("DELETE FROM addr_qchunk")), "пустая часть удаляется");
assert.strictEqual((await fill({ DB }, fetchFn)).skipped, "no key");
calls = []; assert.strictEqual(await lookup(sq, fake([fc(vf("5", 4, false))]), 4), "вул. Дальня, 5"); assert.deepStrictEqual(calls, ["near"]);

// Обзор: очередь домов пуста → клетки addr_cover; одна строка addr_points на запуск, остаток клеток — обратно.
{
  const kv2 = {}, w2 = [];
  let cov = { region: "zaporizhia", n: 0, cells: JSON.stringify([[8775, 15936], [8776, 15936], [8777, 15936]]) };
  const DB2 = {
    prepare(sql) { return { sql, args: [], bind(...a) { this.args = a; return this; },
      async run() { if (sql.includes("INTO kv")) kv2.v = this.args[0]; },
      async first() { return sql.includes("FROM kv") ? (kv2.v ? { v: kv2.v } : null) : sql.includes("addr_cover") ? cov : null; } }; },
    async batch(st) { for (const s of st) { w2.push(s); if (s.sql.includes("INTO kv")) kv2.v = s.args[0];
      if (s.sql.startsWith("UPDATE addr_cover")) cov.cells = s.args[2]; if (s.sql.startsWith("DELETE FROM addr_cover")) cov = null; } },
  };
  const ff = async url => ({ status: 200, ok: true, json: async () => fc(bf("7", [35.1001, 47.80805], [35.1, 47.808, 35.1002, 47.8081])) });
  let r2 = await fill({ DB: DB2, VISICOM_KEY: "k", VISICOM_DAILY: "2" }, ff);
  assert.deepStrictEqual([r2.cells, r2.points, r2.used], [2, 2, 2]);
  const pts = JSON.parse(w2.find(w => w.sql.includes("addr_points")).args[2]);
  assert.deepStrictEqual(pts["8775,15936"], [["вул. Дальня, 7", 35.1001, 47.80805, 35.1, 47.808, 35.1002, 47.8081]]);
  assert.deepStrictEqual(JSON.parse(cov.cells), [[8777, 15936]]);
  assert.strictEqual((await fill({ DB: DB2, VISICOM_KEY: "k", VISICOM_DAILY: "2" }, ff)).skipped, "daily limit");
  r2 = await fill({ DB: DB2, VISICOM_KEY: "k", VISICOM_DAILY: "10" }, ff);
  assert.strictEqual(r2.cells, 1); assert.strictEqual(cov, null, "пройденная часть удаляется");
  r2 = await fill({ DB: DB2, VISICOM_KEY: "k", VISICOM_DAILY: "10" }, ff);
  assert.deepStrictEqual([r2.skipped, kv2.v.split(" ")[1]], ["queue empty", "3"], "пустой обзор не съедает лимит");
}
console.log("visicom ok");
