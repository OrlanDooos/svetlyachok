// Своя база адресов: сервер сам спрашивает Visicom Data API (© Візіком) адреса домов из очереди.
// Разрешение Visicom (письма 27.11.2026): хранить данные можно только для работы «Світлячка»,
// третьим лицам не передавать, в приложении указывать «Візіком». Поэтому эти адреса живут только в D1.
// Секрет VISICOM_KEY; VISICOM_DAILY — сколько запросов в сутки можно тратить (тариф с 01.12.2026 — 25 тыс./сутки
// на ключ вместе с запросами приложения, поэтому серверу 14 тыс.).
// Логика поиска та же, что в приложении (Visicom.kt): точка внутри дома → контур → ближайший адрес ≤ 12 м.

const API = "https://api.visicom.ua/data-api/5.0/uk/geocode.json";
const PER_RUN = 40;   // запросов за один запуск cron (лимит подзапросов Workers — 50)

function features(o) {
  if (!o || typeof o !== "object") return [];
  return o.type === "Feature" ? [o] : (o.features || []);
}

export function addressOf(f, polygonsOnly) {
  const p = f.properties || {};
  if (!String(p.categories || "").includes("adr_address")) return null;
  const gt = (f.geometry && f.geometry.type) || "";
  if (polygonsOnly && gt && !gt.includes("Polygon")) return null;
  const name = String(p.name || "").trim(), street = String(p.street || "").trim();
  if (!name || !street || !/^\d/.test(name)) return null;
  const t = String(p.street_type || "").trim();
  return (t ? `${t} ${street}` : street) + ", " + name;
}

export const addresses = (o, polygonsOnly) => [...new Set(features(o).map(f => addressOf(f, polygonsOnly)).filter(Boolean))];

export function nearest(o) {
  const lst = features(o).map(f => [addressOf(f, false), (f.properties || {}).dist_meters])
    .filter(([a, d]) => a && typeof d === "number").sort((a, b) => a[1] - b[1]);
  if (!lst.length || lst[0][1] > 12) return null;
  const [a0, d0] = lst[0];
  const second = lst.find(([a]) => a !== a0);
  if (second && second[1] < Math.max(2 * d0, d0 + 6)) return null;
  return a0;
}

/** Точка внутри контура: середина первого отрезка горизонтального сечения на средней широте. */
export function insidePoint(ring) {
  const ys = ring.map(p => p[1]);
  const y = (Math.min(...ys) + Math.max(...ys)) / 2;
  const xs = [];
  for (let i = 0; i < ring.length; i++) {
    const a = ring[i], b = ring[(i + 1) % ring.length];
    if ((a[1] > y) !== (b[1] > y)) xs.push(a[0] + (y - a[1]) * (b[0] - a[0]) / (b[1] - a[1]));
  }
  xs.sort((a, b) => a - b);
  if (xs.length >= 2) return [(xs[0] + xs[1]) / 2, y];
  return [ring.reduce((s, p) => s + p[0], 0) / ring.length, y];
}

export function wkt(ring) {
  const step = Math.ceil(ring.length / 249);
  const pts = ring.filter((_, i) => i % step === 0);
  if (pts[0][0] !== pts[pts.length - 1][0] || pts[0][1] !== pts[pts.length - 1][1]) pts.push(pts[0]);
  return "POLYGON((" + pts.map(([x, y]) => `${x.toFixed(7)} ${y.toFixed(7)}`).join(",") + "))";
}

class LimitError extends Error {}
class BudgetError extends Error {}

/** Адрес дома или "" (Visicom не знает / неоднозначно). Бросает LimitError при исчерпании ключа.
 *  steps — какие шаги нужны (1 точка, 2 контур, 4 ближайший): шаг, который по ответу «квадрата» заведомо пуст, пропускаем. */
export async function lookup(ring, call, steps = 7) {
  const [x, y] = insidePoint(ring);
  const ck = `${x.toFixed(6)},${y.toFixed(6)}`;
  if (steps & 1) {
    const byPoint = addresses(await call("intersect", ck), true);
    if (byPoint.length === 1) return byPoint[0];
    if (byPoint.length > 1) return "";
  }
  if (steps & 2) {
    const byShape = addresses(await call("intersect", wkt(ring)), false);
    if (byShape.length === 1) return byShape[0];
  }
  if (steps & 4) return nearest(await call("near", ck, "&r=25")) || "";
  return "";
}

// «Квадраты»: один запрос intersect=<прямоугольник> отдаёт до BOX_LIMIT адресов с точкой (geo_centroid) и рамкой (bbox)
// участка. Этого хватает, чтобы без отдельных запросов
//  • дать адрес дому, внутри которого лежит точка ровно одного адреса (проверено на 223 домах: 109 из 109 совпали
//    с пошаговым поиском);
//  • понять, какие шаги lookup заведомо пусты: точка внутри дома не попала ни в одну рамку → шаг 1 пуст (контур
//    адреса внутри рамки); рамка дома не пересекает ни одной рамки → шаг 2 пуст; ни одной рамки ближе 30 м → шаг 3 пуст.
// Спорные дома (сараи во дворах, дома на стыке участков) потом проходят обычный lookup только по нужным шагам.
const BOX_LIMIT = 250;
const CELL_X = 0.004, CELL_Y = 0.003;          // ≈ 300 × 330 м
const PAD_X = 0.0007, PAD_Y = 0.00045;         // ≈ 50 м запаса: дом на краю клетки и радиус 25 м поиска «рядом»
const NEAR_X = 30 / 74800, NEAR_Y = 30 / 111000;

function pointIn(pt, r) {
  let ins = false;
  for (let i = 0, j = r.length - 1; i < r.length; j = i++) {
    const [xi, yi] = r[i], [xj, yj] = r[j];
    if ((yi > pt[1]) !== (yj > pt[1]) && pt[0] < (xj - xi) * (pt[1] - yi) / (yj - yi) + xi) ins = !ins;
  }
  return ins;
}

export const cellOf = ring => { const [x, y] = insidePoint(ring); return [Math.floor(x / CELL_X), Math.floor(y / CELL_Y)]; };

/** Все адреса в прямоугольнике; если упёрлись в BOX_LIMIT — делим на четыре части. */
export async function boxAddresses(x0, y0, x1, y1, call, depth = 0) {
  const poly = `POLYGON((${x0} ${y0},${x1} ${y0},${x1} ${y1},${x0} ${y1},${x0} ${y0}))`;
  const fs = features(await call("intersect", poly, "", BOX_LIMIT));
  if (fs.length >= BOX_LIMIT && depth < 3) {
    const mx = (x0 + x1) / 2, my = (y0 + y1) / 2;
    const parts = [];
    for (const [a, b, c, d] of [[x0, y0, mx, my], [mx, y0, x1, my], [x0, my, mx, y1], [mx, my, x1, y1]])
      parts.push(...await boxAddresses(a, b, c, d, call, depth + 1));
    return parts;
  }
  return fs.map(f => ({ a: addressOf(f, false), c: f.geo_centroid && f.geo_centroid.coordinates, b: f.bbox }))
    .filter(f => f.a && Array.isArray(f.b) && f.b.length === 4);
}

/** Разбор одного дома по адресам его клетки: {addr} — готово (адрес или ""), {steps} — что ещё спросить. */
export function classify(ring, box, cell) {
  const xs = ring.map(p => p[0]), ys = ring.map(p => p[1]);
  const rb = [Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)];
  // Дом не помещается в запрошенный прямоугольник с запасом — судить по нему нельзя.
  if (rb[0] - NEAR_X < cell[0] * CELL_X - PAD_X || rb[2] + NEAR_X > (cell[0] + 1) * CELL_X + PAD_X ||
      rb[1] - NEAR_Y < cell[1] * CELL_Y - PAD_Y || rb[3] + NEAR_Y > (cell[1] + 1) * CELL_Y + PAD_Y) return { steps: 7 };
  const inside = [...new Set(box.filter(f => f.c && pointIn(f.c, ring)).map(f => f.a))];
  if (inside.length === 1) return { addr: inside[0] };
  const [x, y] = insidePoint(ring);
  const b = box.map(f => f.b);
  const s1 = inside.length > 1 || b.some(q => x >= q[0] && x <= q[2] && y >= q[1] && y <= q[3]);
  const s2 = b.some(q => q[0] <= rb[2] && q[2] >= rb[0] && q[1] <= rb[3] && q[3] >= rb[1]);
  const s3 = b.some(q => q[0] - NEAR_X <= x && q[2] + NEAR_X >= x && q[1] - NEAR_Y <= y && q[3] + NEAR_Y >= y);
  const steps = (s1 ? 1 : 0) | (s2 ? 2 : 0) | (s3 ? 4 : 0);
  return steps ? { steps } : { addr: "" };
}

export async function fill(env, fetchFn = fetch) {
  if (!env.VISICOM_KEY) return { skipped: "no key" };
  // Сутки Visicom считаются по Киеву.
  const day = new Date().toLocaleDateString("sv-SE", { timeZone: "Europe/Kyiv" });
  const daily = Number(env.VISICOM_DAILY || 1400);
  const row = await env.DB.prepare("SELECT v FROM kv WHERE k='visicom_used'").first();
  let used = 0;
  if (row) { const [d, n] = row.v.split(" "); if (d === day) used = Number(n) || 0; }
  let budget = Math.min(PER_RUN, daily - used);
  if (budget < 1) return { skipped: "daily limit", used };
  // Сначала резервируем запросы в базе: если D1 не пишет (лимит записей), Visicom не трогаем —
  // иначе запросы тратятся, а найденные адреса не сохраняются.
  await env.DB.prepare("INSERT OR REPLACE INTO kv (k, v) VALUES ('visicom_used', ?1)").bind(`${day} ${used + budget}`).run();
  const call = async (param, geom, extra = "", limit = 5) => {
    if (budget < 1) throw new BudgetError();
    budget--; used++;
    const r = await fetchFn(`${API}?categories=adr_address&${param}=${encodeURIComponent(geom)}${extra}&limit=${limit}&key=${encodeURIComponent(env.VISICOM_KEY)}`,
      { headers: { "user-agent": "svetlyachok-server" } });
    if (r.status === 404) return {};
    if (r.status === 401 || r.status === 403 || r.status === 429) throw new LimitError("visicom " + r.status);
    if (!r.ok) throw new Error("visicom " + r.status);
    return r.json();
  };
  // Очередь лежит частями по QCHUNK домов (одна строка D1 на часть), результаты — одной строкой на область и день:
  // так запуск cron стоит 3 записи D1, сколько бы домов он ни обработал (бесплатный лимит — 100 тыс. записей в сутки).
  const chunk = await env.DB.prepare("SELECT region, n, items FROM addr_qchunk ORDER BY n, region LIMIT 1").first();
  if (!chunk) return cover(env, day, call, () => [used, budget], daily);
  // Дом в очереди: [way, ring, prio] или [way, ring, prio, steps] — steps уже посчитаны по «квадрату».
  const items = JSON.parse(chunk.items);
  const found = {};
  let stop = null, boxes = 0;
  const fail = e => {
    if (e instanceof LimitError) { stop = e.message; used = daily; }
    else if (!(e instanceof BudgetError)) stop = String(e.message || e);   // сеть/ошибка API — попробуем в следующий раз
  };
  // 1) «Квадраты» для домов, по которым ещё не спрашивали.
  const cells = new Map();
  for (const it of items) if (it[3] === undefined) {
    const c = cellOf(it[1]), k = c.join(",");
    if (!cells.has(k)) cells.set(k, { c, list: [] });
    cells.get(k).list.push(it);
  }
  for (const { c, list } of cells.values()) {
    if (stop || budget < 1) break;
    let box;
    try {
      box = await boxAddresses(c[0] * CELL_X - PAD_X, c[1] * CELL_Y - PAD_Y, (c[0] + 1) * CELL_X + PAD_X, (c[1] + 1) * CELL_Y + PAD_Y, call);
    } catch (e) { fail(e); break; }
    boxes++;
    for (const it of list) {
      const r = classify(it[1], box, c);
      if ("addr" in r) found[it[0]] = r.addr; else it[3] = r.steps;
    }
  }
  // 2) Точная проверка спорных домов — только нужными шагами.
  for (const it of items) {
    if (stop || budget < 1) break;
    if (it[0] in found || it[3] === undefined) continue;
    try { found[it[0]] = await lookup(it[1], call, it[3]); } catch (e) { fail(e); break; }
  }
  const taken = Object.keys(found).length;
  const rest = items.filter(it => !(it[0] in found));
  const st = [env.DB.prepare("INSERT OR REPLACE INTO kv (k, v) VALUES ('visicom_used', ?1)").bind(`${day} ${used}`)];
  if (taken || boxes || !rest.length) st.push(rest.length
    ? env.DB.prepare("UPDATE addr_qchunk SET items=?3 WHERE region=?1 AND n=?2").bind(chunk.region, chunk.n, JSON.stringify(rest))
    : env.DB.prepare("DELETE FROM addr_qchunk WHERE region=?1 AND n=?2").bind(chunk.region, chunk.n));
  if (taken) st.push(env.DB.prepare("INSERT INTO addr_found (region, day, items) VALUES (?1, ?2, ?3) " +
    "ON CONFLICT (region, day) DO UPDATE SET items=json_patch(items, excluded.items)").bind(chunk.region, day, JSON.stringify(found)));
  await env.DB.batch(st);
  const done = Object.values(found);
  return { done: done.length, found: done.filter(Boolean).length, boxes, used, stop };
}

// «Обзор» города: все адреса Visicom с точкой и рамкой по клеткам CELL_X × CELL_Y (точно по клетке, без запаса).
// Из них сборка карт рисует квадратом дома из официальных списков облэнерго, которых нет в OpenStreetMap
// (gen_city_bin.py, флаг 16). Работает, когда очередь домов пуста. Клетки кладёт build_maps.py (PUT /addr/v1/<область>/cover),
// результат одного запуска — одна строка addr_points {"cx,cy": [[адрес, x, y, рамка x0, y0, x1, y1], …]}.
const r6 = v => Math.round(v * 1e6) / 1e6;

async function cover(env, day, call, state, daily) {
  const c = await env.DB.prepare("SELECT region, n, cells FROM addr_cover ORDER BY n, region LIMIT 1").first();
  const save = env.DB.prepare("INSERT OR REPLACE INTO kv (k, v) VALUES ('visicom_used', ?1)");
  if (!c) { await save.bind(`${day} ${state()[0]}`).run(); return { skipped: "queue empty", used: state()[0] }; }
  const cells = JSON.parse(c.cells), found = {};
  let i = 0, stop = null, limit = false;
  for (; i < cells.length && state()[1] > 0; i++) {
    const [cx, cy] = cells[i];
    try {
      const pts = await boxAddresses(r6(cx * CELL_X), r6(cy * CELL_Y), r6((cx + 1) * CELL_X), r6((cy + 1) * CELL_Y), call);
      found[`${cx},${cy}`] = pts.filter(p => Array.isArray(p.c)).map(p => [p.a, r6(p.c[0]), r6(p.c[1]), ...p.b.map(r6)]);
    } catch (e) {
      if (e instanceof LimitError) { stop = e.message; limit = true; }
      else if (!(e instanceof BudgetError)) stop = String(e.message || e);   // сеть — клетку спросим в следующий раз
      break;
    }
  }
  const used = limit ? daily : state()[0];
  const st = [save.bind(`${day} ${used}`)];
  if (i) {
    const rest = cells.slice(i);
    st.push(rest.length
      ? env.DB.prepare("UPDATE addr_cover SET cells=?3 WHERE region=?1 AND n=?2").bind(c.region, c.n, JSON.stringify(rest))
      : env.DB.prepare("DELETE FROM addr_cover WHERE region=?1 AND n=?2").bind(c.region, c.n));
    st.push(env.DB.prepare("INSERT OR REPLACE INTO addr_points (region, k, items) VALUES (?1, ?2, ?3)")
      .bind(c.region, `${new Date().toISOString()}-${c.n}`, JSON.stringify(found)));
  }
  await env.DB.batch(st);
  return { cells: i, points: Object.values(found).reduce((s, v) => s + v.length, 0), used, stop };
}
