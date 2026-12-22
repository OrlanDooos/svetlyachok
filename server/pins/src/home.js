// «Світло за фактом»: старый телефон на зарядке (датчик) сообщает, есть ли дома свет, а близкие узнают об этом
// сразу в Telegram-боте и в самом приложении. На статус и графики в приложении это не влияет.
//
// POST /home         {name, lang, power}            — новый датчик → {id, key, code}. key знает только телефон-датчик,
//                                                     code он показывает близким (по нему можно только смотреть).
// POST /home/beat    {id, key, power, ev: [{p, ago}]} — «я на связи» раз в 5 минут; ev — изменения, которые не удалось
//                                                     отправить сразу (ago — сколько секунд назад это случилось).
// POST /home/delete  {id, key}                      — датчик выключили, данные стираем.
// GET  /home?code=                                  — состояние для близких.
// Telegram: /start h_<code> — подписаться (лично или в группе), /stop — отписаться.
// cron каждые 2 минуты — датчик замолчал: чаще всего вместе со светом пропал и домашний интернет.
//
// Храним только название («Дім»), состояние и id чатов Telegram. Ни адреса, ни имён.
// Бюджет D1: отметка — одна запись; датчик — ~290 записей в сутки, MAX_HOMES датчиков — меньше трети бесплатных 100 тыс.

import { esc, tg } from "./telegram.js";

const DAY = 86400;
export const MAX_HOMES = 100;
const PER_IP_DAY = 5;
export const MAX_CHATS = 10;
export const SILENT_ON = 12 * 60;      // свет был, датчик молчит столько секунд — сообщаем
export const SILENT_OFF = 60 * 60;     // света нет, датчик на батарее отмечается раз в 15 минут
const FORGET = 30 * DAY;               // датчик, о котором столько ничего не слышно, удаляем
const MAX_SENDS = 40;                  // сообщений за один запуск cron (лимит подзапросов Workers — 50)
const LOG = 60;                        // изменений в истории
const ABC = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const CODE = /^[A-HJKMNP-Z2-9]{10}$/;
const LANGS = ["uk", "ru", "en"];

async function sha256(s) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(d)].map(b => b.toString(16).padStart(2, "0")).join("");
}

export function newCode() {
  let out = "";
  while (out.length < 10) for (const b of crypto.getRandomValues(new Uint8Array(16))) {
    if (b < 248 && out.length < 10) out += ABC[b % 31];      // 248 = 31·8: без перекоса
  }
  return out;
}

const list = raw => { try { const a = JSON.parse(raw || "[]"); return Array.isArray(a) ? a : []; } catch { return []; } };

/** Время по Киеву: «14:03», а если не сегодня — «21.12 14:03». */
export function when(at, now) {
  const f = (t, o) => new Intl.DateTimeFormat("uk-UA", { timeZone: "Europe/Kyiv", ...o }).format(new Date(t * 1000));
  const day = t => f(t, { day: "2-digit", month: "2-digit" });
  const hm = f(at, { hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
  return day(at) === day(now) ? hm : `${day(at)} ${hm}`;
}

export function duration(sec, lang) {
  const m = Math.max(1, Math.round(sec / 60)), h = Math.floor(m / 60);
  const [H, M] = { uk: ["год", "хв"], ru: ["ч", "мин"], en: ["h", "min"] }[lang];
  return [h && `${h} ${H}`, (m % 60 || !h) && `${m % 60} ${M}`].filter(Boolean).join(" ");
}

const T = {
  off: { uk: (n, t) => `🔴 <b>${n}: світло зникло</b> о ${t}.`, ru: (n, t) => `🔴 <b>${n}: свет пропал</b> в ${t}.`, en: (n, t) => `🔴 <b>${n}: power went off</b> at ${t}.` },
  on: { uk: (n, t, a, d) => `🟢 <b>${n}: світло є</b> з ${t}. Не було з ${a} (${d}).`, ru: (n, t, a, d) => `🟢 <b>${n}: свет есть</b> с ${t}. Не было с ${a} (${d}).`, en: (n, t, a, d) => `🟢 <b>${n}: power is back</b> since ${t}. It was off from ${a} (${d}).` },
  lost: { uk: (n, t) => `🟠 <b>${n}: датчик мовчить</b> з ${t}. Імовірно, зникло світло, а разом із ним інтернет.`, ru: (n, t) => `🟠 <b>${n}: датчик молчит</b> с ${t}. Вероятно, пропал свет, а вместе с ним интернет.`, en: (n, t) => `🟠 <b>${n}: the sensor has been silent</b> since ${t}. The power probably went off together with the internet.` },
  lostOff: { uk: (n, t, a) => `⚪️ <b>${n}: датчик мовчить</b> з ${t} (розрядився або без інтернету). Світла не було з ${a}. Щойно датчик з'явиться, повідомимо.`, ru: (n, t, a) => `⚪️ <b>${n}: датчик молчит</b> с ${t} (разрядился или без интернета). Света не было с ${a}. Как только датчик появится, сообщим.`, en: (n, t, a) => `⚪️ <b>${n}: the sensor has been silent</b> since ${t} (flat battery or no internet). Power had been off since ${a}. We'll tell you once it is back online.` },
  backOn: { uk: n => `🟢 <b>${n}: датчик знову на зв'язку.</b> Світло не зникало, не було лише інтернету.`, ru: n => `🟢 <b>${n}: датчик снова на связи.</b> Свет не пропадал, не было только интернета.`, en: n => `🟢 <b>${n}: the sensor is back online.</b> The power stayed on, only the internet was down.` },
  backOff: { uk: (n, t) => `🔴 <b>${n}: датчик знову на зв'язку.</b> Світла досі немає, з ${t}.`, ru: (n, t) => `🔴 <b>${n}: датчик снова на связи.</b> Света всё ещё нет, с ${t}.`, en: (n, t) => `🔴 <b>${n}: the sensor is back online.</b> Still no power since ${t}.` },
  gone: { uk: n => `<b>${n}:</b> датчик вимкнули, повідомлень більше не буде.`, ru: n => `<b>${n}:</b> датчик выключили, сообщений больше не будет.`, en: n => `<b>${n}:</b> the sensor was turned off, no more messages.` },
  sub: { uk: n => `✅ Готово. Сюди приходитимуть повідомлення, коли «${n}» залишиться без світла і коли воно повернеться.\nВідписатися: /stop`, ru: n => `✅ Готово. Сюда будут приходить сообщения, когда «${n}» останется без света и когда он вернётся.\nОтписаться: /stop`, en: n => `✅ Done. You will get a message here when "${n}" loses power and when it is back.\nUnsubscribe: /stop` },
  nowOn: { uk: t => `\n\nЗараз: 🟢 світло є (з ${t}).`, ru: t => `\n\nСейчас: 🟢 свет есть (с ${t}).`, en: t => `\n\nNow: 🟢 power is on (since ${t}).` },
  nowOff: { uk: t => `\n\nЗараз: 🔴 світла немає (з ${t}).`, ru: t => `\n\nСейчас: 🔴 света нет (с ${t}).`, en: t => `\n\nNow: 🔴 no power (since ${t}).` },
};
const text = (h, k, ...a) => T[k][LANGS.includes(h.lang) ? h.lang : "uk"](esc(h.name), ...a);

export function validateNew(p) {
  if (!p || typeof p !== "object") return "bad body";
  if (typeof p.name !== "string" || !p.name.trim() || p.name.length > 30) return "bad name";
  if (!LANGS.includes(p.lang)) return "bad lang";
  if (p.power !== 0 && p.power !== 1) return "bad power";
  return null;
}

export function validateBeat(p) {
  if (!p || typeof p !== "object") return "bad body";
  if (!UUID.test(p.id || "") || !UUID.test(p.key || "")) return "bad id";
  if (p.power !== 0 && p.power !== 1) return "bad power";
  if (p.ev != null && (!Array.isArray(p.ev) || p.ev.length > 50 ||
    p.ev.some(e => !e || (e.p !== 0 && e.p !== 1) || !Number.isInteger(e.ago) || e.ago < 0 || e.ago > FORGET))) return "bad ev";
  return null;
}

/** Отметка датчика: новое состояние и текст для близких (null — сообщать нечего). */
export function apply(h, beat, now) {
  const log = list(h.log);
  let { power, since } = h, changed = false, offAt = power ? null : since;
  const step = (p, at) => {
    if (p === power) return;
    since = Math.min(now, Math.max(at, since)); power = p; changed = true;
    if (!p) offAt = since;
    log.push([p, since]);
  };
  for (const e of [...(beat.ev || [])].sort((a, b) => b.ago - a.ago)) step(e.p, now - e.ago);
  step(beat.power, now);
  const next = { power, since, seen: now, lost: 0, log: JSON.stringify(log.slice(-LOG)) };
  let msg = null;
  if (changed) msg = power ? text(h, "on", when(since, now), when(offAt, now), duration(since - offAt, h.lang)) : text(h, "off", when(since, now));
  else if (h.lost) msg = power ? text(h, "backOn") : text(h, "backOff", when(since, now));
  return { next, msg };
}

/** Рассылка по чатам. Чат, где бота удалили или заблокировали, отписываем. */
async function send(env, h, msg) {
  const chats = list(h.chats);
  if (!msg || !chats.length || !env.TG_BOT_TOKEN) return;
  const res = await Promise.all(chats.map(c => tg(env, "sendMessage", { chat_id: c, text: msg, parse_mode: "HTML" }).catch(() => ({ ok: false }))));
  for (let i = 0; i < chats.length; i++) if (res[i].error_code === 403) await dropChat(env, chats[i], h.id);
}

const dropChat = (env, chat, id = null) => env.DB.prepare(
  "UPDATE homes SET chats=(SELECT json_group_array(value) FROM json_each(homes.chats) WHERE value<>?1) " +
  "WHERE (?2 IS NULL OR id=?2) AND EXISTS (SELECT 1 FROM json_each(homes.chats) WHERE value=?1)").bind(chat, id).run();

async function create(req, env, json) {
  const p = await req.json().catch(() => null);
  const err = validateNew(p); if (err) return json({ error: err }, 400);
  const now = Math.floor(Date.now() / 1000);
  const ip = await sha256((req.headers.get("cf-connecting-ip") || "") + (env.IP_SALT || "svetlyachok"));
  const lim = await env.DB.prepare("SELECT COUNT(*) AS n, COALESCE(SUM(ip_hash=?1 AND created>?2), 0) AS mine FROM homes").bind(ip, now - DAY).first();
  if (lim.mine >= PER_IP_DAY) return json({ error: "too many" }, 429);
  if (lim.n >= MAX_HOMES) return json({ error: "full" }, 503);
  const id = crypto.randomUUID(), key = crypto.randomUUID(), code = newCode();
  await env.DB.prepare("INSERT INTO homes (id, key_hash, code, name, lang, power, since, seen, lost, log, chats, ip_hash, created) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?7, 0, '[]', '[]', ?8, ?7)")
    .bind(id, await sha256(key), code, p.name.trim(), p.lang, p.power, now, ip).run();
  return json({ ok: true, id, key, code }, 200, true);
}

const own = async (env, p) => {
  const h = await env.DB.prepare("SELECT * FROM homes WHERE id=?1").bind(p.id).first();
  return h && h.key_hash === await sha256(p.key) ? h : null;
};

async function beat(req, env, json) {
  const p = await req.json().catch(() => null);
  const err = validateBeat(p); if (err) return json({ error: err }, 400);
  const h = await own(env, p);
  if (!h) return json({ error: "not found" }, 404);
  const { next, msg } = apply(h, p, Math.floor(Date.now() / 1000));
  await env.DB.prepare("UPDATE homes SET power=?2, since=?3, seen=?4, lost=0, log=?5 WHERE id=?1").bind(h.id, next.power, next.since, next.seen, next.log).run();
  await send(env, h, msg);
  return json({ ok: true, chats: list(h.chats).length }, 200, true);
}

async function remove(req, env, json) {
  const p = await req.json().catch(() => null);
  const h = p && UUID.test(p.id || "") && UUID.test(p.key || "") ? await own(env, p) : null;
  if (!h) return json({ error: "not found" }, 404);
  await env.DB.prepare("DELETE FROM homes WHERE id=?1").bind(h.id).run();
  await send(env, h, text(h, "gone"));
  return json({ ok: true }, 200, true);
}

async function state(url, env, json) {
  const code = (url.searchParams.get("code") || "").toUpperCase();
  if (!CODE.test(code)) return json({ error: "bad code" }, 400);
  const h = await env.DB.prepare("SELECT name, power, since, seen, lost, log FROM homes WHERE code=?1").bind(code).first();
  if (!h) return json({ error: "not found" }, 404, true);
  return json({ name: h.name, power: h.power, since: h.since, seen: h.seen, lost: h.lost, log: list(h.log), now: Math.floor(Date.now() / 1000) }, 200, true);
}

/** Маршруты датчика; null — не наш путь. */
export async function route(req, env, url, json) {
  if (url.pathname === "/home") return req.method === "GET" ? state(url, env, json) : req.method === "POST" ? create(req, env, json) : null;
  if (req.method === "POST" && url.pathname === "/home/beat") return beat(req, env, json);
  if (req.method === "POST" && url.pathname === "/home/delete") return remove(req, env, json);
  return null;
}

/** Команды бота для близких: текст ответа; null — сообщение не про датчик. */
export async function command(env, chat, msg) {
  const m = msg.match(/^\/(start|stop)(?:@\w+)?(?:\s+(\S+))?$/i);
  if (!m) return null;
  if (m[1].toLowerCase() === "stop") {
    const r = await dropChat(env, chat);
    return (r.meta ? r.meta.changes : r.changes) ? "Готово, повідомлень про світло тут більше не буде." : "Цей чат не підписаний на повідомлення про світло.";
  }
  const code = m[2] && m[2].startsWith("h_") ? m[2].slice(2).toUpperCase() : null;
  if (!code) return null;
  const h = CODE.test(code) ? await env.DB.prepare("SELECT * FROM homes WHERE code=?1").bind(code).first() : null;
  if (!h) return "Такого датчика немає: посилання застаріло або датчик вимкнули. Попросіть нове посилання.";
  const chats = list(h.chats);
  if (!chats.includes(chat)) {
    if (chats.length >= MAX_CHATS) return "На цей датчик уже підписано забагато чатів. Додайте бота в сімейну групу і підпишіть її.";
    await env.DB.prepare("UPDATE homes SET chats=json_insert(chats, '$[#]', ?2) WHERE id=?1 AND NOT EXISTS (SELECT 1 FROM json_each(homes.chats) WHERE value=?2)").bind(h.id, chat).run();
  }
  const now = Math.floor(Date.now() / 1000);
  return text(h, "sub") + (h.lost ? "\n\n" + silent(h, now) : T[h.power ? "nowOn" : "nowOff"][h.lang](when(h.since, now)));
}

const silent = (h, now) => h.power ? text(h, "lost", when(h.seen, now)) : text(h, "lostOff", when(h.seen, now), when(h.since, now));

/** Датчики, которые замолчали. Сначала помечаем в базе, потом пишем: сбой базы не даёт ни ложных, ни повторных сообщений. */
export async function scheduled(env, now = Math.floor(Date.now() / 1000)) {
  const { results } = await env.DB.prepare("SELECT * FROM homes WHERE lost=0 AND seen < CASE power WHEN 1 THEN ?1 ELSE ?2 END ORDER BY seen")
    .bind(now - SILENT_ON, now - SILENT_OFF).all();
  let left = MAX_SENDS;
  for (const h of results) {
    left -= list(h.chats).length;
    if (left < 0) break;                 // остальные — в следующий запуск
    const r = await env.DB.prepare("UPDATE homes SET lost=1 WHERE id=?1 AND seen=?2").bind(h.id, h.seen).run();
    if (r.meta ? r.meta.changes : r.changes) await send(env, h, silent(h, now));
  }
  await env.DB.prepare("DELETE FROM homes WHERE seen < ?1").bind(now - FORGET).run();
}
