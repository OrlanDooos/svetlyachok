// POST /pin        {region, address, lon, lat, install, app}  — отметка жителя.
// GET  /confirmed?region=zaporizhia                              — дома, подтверждённые 2+ установками.
// PUT  /data/v1/<файл>.json  — сборщик (GitHub Actions, вход по OIDC-токену GitHub) кладёт свежие графики.
// GET  /data/v1/<файл>.json  — приложение читает их (кеш 20 с), без 5-минутной задержки raw.githubusercontent.
// GET  /maps/v1/index.json, /maps/v1/<город>.bin — карты домов с адресами из нашей базы (кеш 1 ч).
// PUT  /maps/v1/<файл> — сборка карт (GitHub Actions по OIDC или ADMIN_KEY). Эти карты НЕ кладём в публичный git:
//      в них адреса © Візіком, их разрешено хранить только для работы приложения, без передачи третьим лицам.
// GET/PUT /addr/v1/<область>.json — своя база адресов домов {osm way id: адрес} (только OIDC или ADMIN_KEY).
// PUT /addr/v1/<область>/queue {items: [{way, ring, prio}]} — дома без адреса; cron спрашивает их у Visicom (visicom.js).
// PUT /addr/v1/<область>/cover {cells: [[cx, cy]], offset} — клетки «обзора» (все адреса с точкой и рамкой), когда очередь пуста;
// GET /addr/v1/<область>/points — найденное обзором: [{"cx,cy": [[адрес, x, y, x0, y0, x1, y1]]}, …] (только OIDC или ADMIN_KEY).
// POST /ping — анонимный счётчик пользователей (stats.js); GET /admin/stats — сводка (ADMIN_KEY).
// GET/POST /home, POST /home/* — «світло за фактом»: телефон-датчик и сообщения близким (home.js).
// POST /feedback, /tg/*, /admin/*, cron — личный Telegram-бот владельца, см. telegram.js.
// Наружу отдаём только адрес и усреднённую точку: id установок и хеши IP не публикуются.

import { route as botRoute, scheduled as botScheduled } from "./telegram.js";
import { fill as visicomFill } from "./visicom.js";
import { route as homeRoute, scheduled as homeScheduled } from "./home.js";
import { ping as statsPing, scheduled as statsScheduled, collect as statsCollect } from "./stats.js";

const REGIONS = new Set(["zaporizhia"]);
const MIN_CONFIRM = 2;          // столько разных установок должны отметить одно место
const SAME_PLACE_M = 15;        // отметки ближе этого — одно и то же место
const DAY = 86400;
const MAX_PER_INSTALL_DAY = 20;
const MAX_PER_IP_DAY = 60;

// noStore — личные ответы (отзывы установки): не кешировать.
const json = (obj, status = 200, noStore = false) => new Response(JSON.stringify(obj), {
  status, headers: { "content-type": "application/json; charset=utf-8", "access-control-allow-origin": "*", "cache-control": status === 200 && !noStore ? "public, max-age=300" : "no-store" },
});

async function sha256(s) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(d)].map(b => b.toString(16).padStart(2, "0")).join("");
}

function dist(a, b) {
  const k = 111320 * Math.cos(a.lat * Math.PI / 180);
  return Math.hypot((a.lon - b.lon) * k, (a.lat - b.lat) * 110540);
}

export function validate(p) {
  if (!p || typeof p !== "object") return "bad body";
  if (!REGIONS.has(p.region)) return "bad region";
  if (typeof p.address !== "string" || p.address.length < 3 || p.address.length > 120 || !/,\s*\d/.test(p.address)) return "bad address";
  if (typeof p.lon !== "number" || typeof p.lat !== "number" || p.lon < 22 || p.lon > 40.3 || p.lat < 44.3 || p.lat > 52.4) return "bad point";
  if (typeof p.install !== "string" || !/^[0-9a-f-]{36}$/i.test(p.install)) return "bad install";
  return null;
}

/** Подтверждённые места: для каждого адреса — кластер отметок от MIN_CONFIRM+ разных установок; при равенстве двух кластеров — ничего. */
export function confirmed(rows) {
  const byAddr = new Map();
  for (const r of rows) { if (!byAddr.has(r.address)) byAddr.set(r.address, []); byAddr.get(r.address).push(r); }
  const out = [];
  for (const [address, pins] of byAddr) {
    let best = null, tie = false;
    for (const p of pins) {
      const near = pins.filter(q => dist(p, q) <= SAME_PLACE_M);
      const n = new Set(near.map(q => q.install)).size;
      if (n < MIN_CONFIRM) continue;
      const lon = near.reduce((s, q) => s + q.lon, 0) / near.length, lat = near.reduce((s, q) => s + q.lat, 0) / near.length;
      if (!best || n > best.n) { best = { address, lon, lat, n }; tie = false; }
      else if (n === best.n && dist(best, { lon, lat }) > SAME_PLACE_M) tie = true;
    }
    if (best && !tie) out.push({ address, lon: Math.round(best.lon * 1e6) / 1e6, lat: Math.round(best.lat * 1e6) / 1e6, n: best.n });
  }
  return out.sort((a, b) => a.address.localeCompare(b.address));
}

const REPO = "OrlanDooos/svetlyachok";
const OIDC_ISS = "https://token.actions.githubusercontent.com";
const OIDC_AUD = "svetlyachok-data";
const DATA_PATH = /^\/data\/v1\/([a-z0-9-]+\.json)$/;
const MAPS_PATH = /^\/maps\/v1\/([a-z0-9-]+\.(?:json|bin))$/;
const ADDR_PATH = /^\/addr\/v1\/([a-z0-9-]+)(\.json|\/queue|\/priority|\/cover|\/points)$/;
const STALE_SEC = 10 * 60;      // regions.json старше — сборщик не пишет, отдаём 503
const QCHUNK = 250;             // домов в одной строке очереди адресов
const CCHUNK = 100;             // клеток «обзора» в одной строке
const CHUNK = 900_000;           // D1: строка не больше ~1 МБ, большие файлы режем на части
const MAX_MAP = 20_000_000;
let jwks = null, jwksAt = 0;

const b64u = s => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4)), c => c.charCodeAt(0));

/** Проверяет OIDC-токен GitHub Actions: подпись (RS256, ключи GitHub), издатель, аудитория, репозиторий, срок. */
export async function verifyGithubOidc(token, now = Date.now() / 1000, fetchKeys = null) {
  const parts = (token || "").split(".");
  if (parts.length !== 3) return false;
  let head, claims;
  try { head = JSON.parse(new TextDecoder().decode(b64u(parts[0]))); claims = JSON.parse(new TextDecoder().decode(b64u(parts[1]))); } catch { return false; }
  if (head.alg !== "RS256" || claims.iss !== OIDC_ISS || claims.aud !== OIDC_AUD || claims.repository !== REPO) return false;
  if (!(claims.exp > now) || (claims.nbf && claims.nbf > now + 60)) return false;
  if (!jwks || Date.now() - jwksAt > 3600e3) {
    jwks = fetchKeys ? await fetchKeys() : await (await fetch(OIDC_ISS + "/.well-known/jwks")).json();
    jwksAt = Date.now();
  }
  const jwk = (jwks.keys || []).find(k => k.kid === head.kid);
  if (!jwk) { jwks = null; return false; }
  const key = await crypto.subtle.importKey("jwk", jwk, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]);
  return crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, b64u(parts[2]), new TextEncoder().encode(parts[0] + "." + parts[1]));
}

const bearer = req => (req.headers.get("authorization") || "").replace(/^Bearer\s+/i, "");

async function putBlob(env, path, body) {
  const st = [env.DB.prepare("DELETE FROM blobs WHERE path=?1").bind(path)];
  for (let i = 0, n = 0; i < body.length || n === 0; i += CHUNK, n++)
    st.push(env.DB.prepare("INSERT INTO blobs (path, part, data) VALUES (?1, ?2, ?3)").bind(path, n, body.subarray(i, i + CHUNK)));
  await env.DB.batch(st);
}

async function getMap(req, env, name) {
  const cache = caches.default;
  const hit = await cache.match(req.url);
  if (hit) return hit;
  const { results } = await env.DB.prepare("SELECT data FROM blobs WHERE path=?1 ORDER BY part").bind("maps/" + name).all();
  if (!results.length) return json({ error: "not found" }, 404);
  const parts = results.map(r => new Uint8Array(r.data));
  const out = new Uint8Array(parts.reduce((a, p) => a + p.length, 0));
  let o = 0; for (const p of parts) { out.set(p, o); o += p.length; }
  const res = new Response(out, { headers: {
    "content-type": name.endsWith(".json") ? "application/json; charset=utf-8" : "application/octet-stream",
    "access-control-allow-origin": "*", "cache-control": "public, max-age=" + (name.endsWith(".json") ? 300 : 3600) } });
  await cache.put(req.url, res.clone());
  return res;
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    if (req.method === "OPTIONS") return new Response(null, { headers: { "access-control-allow-origin": "*", "access-control-allow-methods": "GET, POST", "access-control-allow-headers": "content-type" } });
    const dm = url.pathname.match(DATA_PATH);
    if (dm && req.method === "GET") {
      // Сборщик не смог записать (лимит D1, сбой)? Тогда не отдаём старое: приложение возьмёт GitHub Pages.
      const fresh = await env.DB.prepare("SELECT updated FROM files WHERE path='regions.json'").first();
      if (!fresh || Date.now() / 1000 - fresh.updated > STALE_SEC) return json({ error: "stale" }, 503);
      const row = await env.DB.prepare("SELECT body FROM files WHERE path=?1").bind(dm[1]).first();
      if (!row) return json({ error: "not found" }, 404);
      return new Response(row.body, { headers: { "content-type": "application/json; charset=utf-8", "access-control-allow-origin": "*", "cache-control": "public, max-age=20" } });
    }
    if (dm && req.method === "PUT") {
      const auth = (req.headers.get("authorization") || "").replace(/^Bearer\s+/i, "");
      if (!(await verifyGithubOidc(auth))) return json({ error: "forbidden" }, 403);
      const body = await req.text();
      if (body.length > 2_000_000) return json({ error: "too big" }, 413);
      try { JSON.parse(body); } catch { return json({ error: "bad json" }, 400); }
      await env.DB.prepare("INSERT OR REPLACE INTO files (path, body, updated) VALUES (?1, ?2, ?3)").bind(dm[1], body, Math.floor(Date.now() / 1000)).run();
      return json({ ok: true });
    }
    const mm = url.pathname.match(MAPS_PATH);
    if (mm && req.method === "GET") return getMap(req, env, mm[1]);
    if (mm && req.method === "PUT") {
      const t = bearer(req);
      if (!((env.ADMIN_KEY && t === env.ADMIN_KEY) || (await verifyGithubOidc(t)))) return json({ error: "forbidden" }, 403);
      const body = new Uint8Array(await req.arrayBuffer());
      if (body.length > MAX_MAP) return json({ error: "too big" }, 413);
      await putBlob(env, "maps/" + mm[1], body);
      return json({ ok: true, bytes: body.length });
    }
    const am = url.pathname.match(ADDR_PATH);
    if (am) {
      const t = bearer(req);
      if (!((env.ADMIN_KEY && t === env.ADMIN_KEY) || (await verifyGithubOidc(t)))) return json({ error: "forbidden" }, 403);
      if (am[2] === "/priority") {
        // Район, который заполнять первым: {polys: [[[lon, lat], …]], center: [lon, lat]} в kv (в git не храним —
        // это может быть чей-то дом). Сборка карт (build_maps.py) ставит его дома в начало очереди, ближние к center — раньше.
        const k = "addr_prio_" + am[1];
        if (req.method === "PUT") {
          const v = await req.text();
          try { JSON.parse(v); } catch { return json({ error: "bad json" }, 400); }
          await env.DB.prepare("INSERT OR REPLACE INTO kv (k, v) VALUES (?1, ?2)").bind(k, v).run();
          return json({ ok: true });
        }
        const row = await env.DB.prepare("SELECT v FROM kv WHERE k=?1").bind(k).first();
        return new Response(row ? row.v : "{}", { headers: { "content-type": "application/json" } });
      }
      if (am[2] === "/points") {
        // Строки отдаём как есть, без разбора JSON: их много, а CPU воркера мало.
        const { results } = await env.DB.prepare("SELECT items FROM addr_points WHERE region=?1 ORDER BY k").bind(am[1]).all();
        return new Response("[" + results.map(r => r.items).join(",") + "]",
          { headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } });
      }
      if (am[2] === "/cover") {
        // {cells: [[cx, cy]], offset}: частями по CCHUNK клеток, offset 0 начинает список заново (сборка уже убрала пройденные).
        if (req.method === "GET") {
          const left = await env.DB.prepare("SELECT COALESCE(SUM(json_array_length(cells)), 0) AS n FROM addr_cover WHERE region=?1").bind(am[1]).first();
          return json({ cells: left.n });
        }
        if (req.method !== "PUT") return json({ error: "method" }, 405);
        let p; try { p = await req.json(); } catch { return json({ error: "bad json" }, 400); }
        const offset = Number.isInteger(p.offset) && p.offset >= 0 ? p.offset : 0;
        if (offset % CCHUNK) return json({ error: "offset must be a multiple of " + CCHUNK }, 400);
        const cells = (Array.isArray(p.cells) ? p.cells : []).filter(c => Array.isArray(c) && c.length === 2 && c.every(Number.isInteger));
        const st = offset === 0 ? [env.DB.prepare("DELETE FROM addr_cover WHERE region=?1").bind(am[1])] : [];
        const put = env.DB.prepare("INSERT OR REPLACE INTO addr_cover (region, n, cells) VALUES (?1, ?2, ?3)");
        for (let i = 0; i < cells.length; i += CCHUNK) st.push(put.bind(am[1], (offset + i) / CCHUNK, JSON.stringify(cells.slice(i, i + CCHUNK))));
        if (st.length) await env.DB.batch(st);
        const left = await env.DB.prepare("SELECT COALESCE(SUM(json_array_length(cells)), 0) AS n FROM addr_cover WHERE region=?1").bind(am[1]).first();
        return json({ ok: true, cells: left.n });
      }
      if (am[2] === "/queue") {
        // {items: [{way, ring, prio}], offset}: очередь (уже без домов с адресом, по prio) кладём частями по QCHUNK домов —
        // одна запись D1 на часть, а не на дом. offset 0 начинает очередь области заново.
        if (req.method !== "PUT") return json({ error: "method" }, 405);
        let p; try { p = await req.json(); } catch { return json({ error: "bad json" }, 400); }
        const offset = Number.isInteger(p.offset) && p.offset >= 0 ? p.offset : 0;
        if (offset % QCHUNK) return json({ error: "offset must be a multiple of " + QCHUNK }, 400);
        const items = (Array.isArray(p.items) ? p.items : [])
          .filter(i => Number.isInteger(i.way) && Array.isArray(i.ring) && i.ring.length >= 3 && i.ring.length < 2000)
          .map(i => [i.way, i.ring, Number(i.prio) || 0]);
        const st = offset === 0 ? [env.DB.prepare("DELETE FROM addr_qchunk WHERE region=?1").bind(am[1])] : [];
        const put = env.DB.prepare("INSERT OR REPLACE INTO addr_qchunk (region, n, items) VALUES (?1, ?2, ?3)");
        for (let i = 0; i < items.length; i += QCHUNK) st.push(put.bind(am[1], (offset + i) / QCHUNK, JSON.stringify(items.slice(i, i + QCHUNK))));
        if (st.length) await env.DB.batch(st);
        const left = await env.DB.prepare("SELECT COALESCE(SUM(json_array_length(items)), 0) AS n FROM addr_qchunk WHERE region=?1").bind(am[1]).first();
        return json({ ok: true, queued: left.n });
      }
      if (req.method === "GET") {
        // Найденное Visicom (одна строка на день), затем адреса, записанные явно (PUT ниже), — они главнее.
        const out = {};
        const found = await env.DB.prepare("SELECT items FROM addr_found WHERE region=?1 ORDER BY day").bind(am[1]).all();
        for (const r of found.results) Object.assign(out, JSON.parse(r.items));
        const { results } = await env.DB.prepare("SELECT way, address FROM addresses WHERE region=?1").bind(am[1]).all();
        for (const r of results) out[r.way] = r.address;
        return new Response(JSON.stringify(out), { headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } });
      }
      if (req.method === "PUT") {
        // {source, items: {way id: адрес или ""}} — "" значит «источник адреса не знает», тоже запоминаем.
        let p; try { p = await req.json(); } catch { return json({ error: "bad json" }, 400); }
        const src = String(p.source || "");
        if (!/^[a-z]{2,20}$/.test(src) || typeof p.items !== "object") return json({ error: "bad body" }, 400);
        const now = Math.floor(Date.now() / 1000);
        const st = env.DB.prepare("INSERT OR REPLACE INTO addresses (region, way, address, source, updated) VALUES (?1, ?2, ?3, ?4, ?5)");
        const rows = Object.entries(p.items).filter(([w, a]) => /^\d{1,15}$/.test(w) && typeof a === "string" && a.length < 200)
          .map(([w, a]) => st.bind(am[1], Number(w), a.trim(), src, now));
        for (let i = 0; i < rows.length; i += 500) await env.DB.batch(rows.slice(i, i + 500));
        return json({ ok: true, saved: rows.length });
      }
    }
    if (req.method === "POST" && url.pathname === "/pin") {
      let p; try { p = await req.json(); } catch { return json({ error: "bad json" }, 400); }
      const err = validate(p); if (err) return json({ error: err }, 400);
      const now = Math.floor(Date.now() / 1000);
      const ip = await sha256((req.headers.get("cf-connecting-ip") || "") + (env.IP_SALT || "svetlyachok"));
      const lim = await env.DB.prepare("SELECT (SELECT COUNT(*) FROM pins WHERE install=?1 AND created>?3) AS a, (SELECT COUNT(*) FROM pins WHERE ip_hash=?2 AND created>?3) AS b")
        .bind(p.install, ip, now - DAY).first();
      if (lim.a >= MAX_PER_INSTALL_DAY || lim.b >= MAX_PER_IP_DAY) return json({ error: "too many" }, 429);
      await env.DB.prepare("INSERT OR REPLACE INTO pins (install, region, address, lon, lat, ip_hash, app, created) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)")
        .bind(p.install, p.region, p.address.trim(), p.lon, p.lat, ip, String(p.app || "").slice(0, 20), now).run();
      return json({ ok: true });
    }
    if (req.method === "POST" && url.pathname === "/ping") return statsPing(req, env, json);
    if (req.method === "GET" && url.pathname === "/admin/stats") {
      if (!env.ADMIN_KEY || bearer(req) !== env.ADMIN_KEY) return json({ error: "forbidden" }, 403);
      return json(await statsCollect(env), 200, true);
    }
    if (req.method === "GET" && url.pathname === "/confirmed") {
      const region = url.searchParams.get("region");
      if (!REGIONS.has(region)) return json({ error: "bad region" }, 400);
      const { results } = await env.DB.prepare("SELECT install, address, lon, lat FROM pins WHERE region=?1").bind(region).all();
      return json({ region, minConfirm: MIN_CONFIRM, houses: confirmed(results) });
    }
    const home = await homeRoute(req, env, url, json);
    if (home) return home;
    const bot = await botRoute(req, env, url, json);
    if (bot) return bot;
    return json({ error: "not found" }, 404);
  },
  async scheduled(event, env, ctx) {
    if (event.cron === "*/10 * * * *") ctx.waitUntil(botScheduled(env, env.PUBLIC_URL || "https://svetlyachok-pins.svetlyachok.workers.dev"));
    if (event.cron === "*/10 * * * *") ctx.waitUntil(statsScheduled(env).catch(e => console.log("stats error", String(e))));
    if (event.cron === "*/2 * * * *") ctx.waitUntil(homeScheduled(env).catch(e => console.log("home error", String(e))));
    if (event.cron === "* * * * *") ctx.waitUntil(visicomFill(env).then(r => r.done ? console.log("visicom", JSON.stringify(r)) : null, e => console.log("visicom error", String(e))));
  },
};
