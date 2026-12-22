// Анонимный подсчёт пользователей приложения.
//
// POST /ping {install, app, code, build, region, fg} — приложение раз в сутки (по Киеву) говорит «я есть».
//      install — случайный id только для счётчика (не тот, что у отзывов и отметок), build — main/own,
//      region — область выбранного адреса, fg — сегодня открывали приложение (false — работал только фон).
//      Ни адресов, ни IP, ни данных устройства не храним.
// GET  /admin/stats (Bearer ADMIN_KEY) — то же, что /stats в Telegram-боте, в JSON.
//
// Бюджет записей D1 (бесплатно 100 тыс. строк в сутки): одна строка на установку, WITHOUT ROWID (без лишнего
// индекса), запись только когда что-то поменялось — то есть не больше двух записей на установку в сутки
// (фон + открытие). Новых установок принимаем не больше NEW_PER_DAY в сутки (защита от накрутки).
// Итог дня — одна строка stats_day (cron в 23:50 по Киеву и каждый /stats).

const NEW_PER_DAY = 5000;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Дата по Киеву: "2026-12-02". */
export const kyivDay = (t = Date.now()) => new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Kyiv" }).format(new Date(t));
/** Минуты от полуночи по Киеву. */
export const kyivMinutes = (t = Date.now()) => {
  const [h, m] = new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Kyiv", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(new Date(t)).split(":").map(Number);
  return h * 60 + m;
};
export const minusDays = (day, n) => new Date(Date.parse(day + "T12:00:00Z") - n * 86400e3).toISOString().slice(0, 10);

export function validatePing(p) {
  if (!p || typeof p !== "object") return "bad body";
  if (typeof p.install !== "string" || !UUID.test(p.install)) return "bad install";
  if (p.build !== "main" && p.build !== "own") return "bad build";
  if (typeof p.app !== "string" || !/^[0-9][0-9a-z.-]{0,19}$/i.test(p.app)) return "bad app";
  if (typeof p.region !== "string" || !/^[a-z][a-z-]{1,29}$/.test(p.region)) return "bad region";
  return null;
}

/** Что записать: null — ничего не поменялось (запись не тратим). */
export function pingUpdate(row, p, day) {
  const fgDay = p.fg === true ? day : null;
  if (!row) return { insert: true, first: day, day, fg_day: fgDay };
  const next = { day, fg_day: fgDay || row.fg_day };
  if (row.day === next.day && row.fg_day === next.fg_day && row.app === p.app && row.build === p.build && row.region === p.region) return null;
  return { insert: false, ...next };
}

export async function ping(req, env, json) {
  let p; try { p = await req.json(); } catch { return json({ error: "bad json" }, 400); }
  const err = validatePing(p); if (err) return json({ error: err }, 400);
  const day = kyivDay();
  const row = await env.DB.prepare("SELECT day, fg_day, app, build, region FROM installs WHERE install=?1").bind(p.install).first();
  const u = pingUpdate(row, p, day);
  if (!u) return json({ ok: true }, 200, true);
  if (u.insert) {
    const n = await env.DB.prepare("SELECT COUNT(*) AS n FROM installs WHERE first=?1").bind(day).first();
    if (n.n >= NEW_PER_DAY) return json({ error: "busy" }, 429);
    await env.DB.prepare("INSERT OR IGNORE INTO installs (install, first, day, fg_day, app, build, region) VALUES (?1, ?2, ?2, ?3, ?4, ?5, ?6)")
      .bind(p.install, day, u.fg_day, p.app, p.build, p.region).run();
  } else {
    await env.DB.prepare("UPDATE installs SET day=?2, fg_day=?3, app=?4, build=?5, region=?6 WHERE install=?1")
      .bind(p.install, u.day, u.fg_day, p.app, p.build, p.region).run();
  }
  return json({ ok: true }, 200, true);
}

/** Сводка: счётчики за сегодня / 7 / 30 дней и разбивки за 7 дней. Читает таблицу целиком (чтения дешёвые). */
export async function collect(env, today = kyivDay()) {
  const w = minusDays(today, 6), m = minusDays(today, 29);
  const tot = await env.DB.prepare(`SELECT COUNT(*) AS total,
      COALESCE(SUM(day=?1),0) AS d1, COALESCE(SUM(fg_day=?1),0) AS f1, COALESCE(SUM(first=?1),0) AS new1,
      COALESCE(SUM(day>=?2),0) AS d7, COALESCE(SUM(fg_day>=?2),0) AS f7, COALESCE(SUM(first>=?2),0) AS new7,
      COALESCE(SUM(day>=?3),0) AS d30, COALESCE(SUM(fg_day>=?3),0) AS f30 FROM installs`).bind(today, w, m).first();
  const by = async col => (await env.DB.prepare(`SELECT ${col} AS k, COUNT(*) AS n FROM installs WHERE day>=?1 GROUP BY ${col} ORDER BY n DESC`).bind(w).all()).results;
  const days = (await env.DB.prepare("SELECT day, v FROM stats_day WHERE day>=?1 ORDER BY day DESC").bind(minusDays(today, 13)).all()).results
    .map(r => ({ day: r.day, ...JSON.parse(r.v) }));
  // Скачивания с сайта (server/site) по меткам ссылок. База отдельная (SITE_DB), с базой приложения не связана.
  const downloads = env.SITE_DB ? (await env.SITE_DB.prepare("SELECT src AS k, SUM(n) AS n FROM downloads WHERE day>=?1 GROUP BY src ORDER BY n DESC").bind(m).all()).results : [];
  return { today, ...tot, downloads, build: await by("build"), app: await by("app"), region: await by("region"), days };
}

/** Итог дня в stats_day (одна запись). */
export async function snapshot(env, s) {
  const v = JSON.stringify({ d1: s.d1, f1: s.f1, new1: s.new1, total: s.total });
  await env.DB.prepare("INSERT OR REPLACE INTO stats_day (day, v) VALUES (?1, ?2)").bind(s.today, v).run();
}

/** Cron каждые 10 минут: итог дня пишем один раз, в последние 10 минут суток по Киеву. */
export async function scheduled(env, t = Date.now()) {
  if (kyivMinutes(t) < 23 * 60 + 50) return;
  await snapshot(env, await collect(env, kyivDay(t)));
}

const dm = day => day.slice(8, 10) + "." + day.slice(5, 7);

/** Текст для /stats в Telegram (HTML). names — {id области: название}. */
export function statsText(s, names = {}, esc = x => String(x)) {
  const list = (rows, label = k => k) => rows.length ? rows.slice(0, 12).map(r => `${esc(label(r.k ?? "—"))} — ${r.n}`).join("\n") : "—";
  const days = [{ day: s.today, d1: s.d1, f1: s.f1, new1: s.new1 }, ...s.days.filter(d => d.day !== s.today)].slice(0, 14);
  return [
    "👥 <b>Пользователи «Світлячка»</b>",
    `Сегодня: <b>${s.d1}</b> активных, открывали ${s.f1}, новых ${s.new1}`,
    `За 7 дней: <b>${s.d7}</b> (открывали ${s.f7}, новых ${s.new7})`,
    `За 30 дней: <b>${s.d30}</b> (открывали ${s.f30})`,
    `Всего установок: ${s.total}`,
    "",
    "<b>Скачали с сайта</b> (за 30 дней, по ссылкам)\n" + list(s.downloads || [], k => k === "site" ? "без метки" : k),
    "",
    "<b>Сборки</b> (за 7 дней)\n" + list(s.build, k => k === "own" ? "без Visicom" : k === "main" ? "основная" : k),
    "",
    "<b>Версии</b> (за 7 дней)\n" + list(s.app),
    "",
    "<b>Области</b> (за 7 дней)\n" + list(s.region, k => names[k] || k),
    "",
    "<b>По дням</b> (активные / открывали / новые)\n" + days.map(d => `${dm(d.day)}  ${d.d1} / ${d.f1} / ${d.new1}`).join("\n"),
    "",
    "<i>Активные — телефоны, где приложение работало в этот день (в том числе только фоном ради уведомлений). " +
      "Считаем анонимно, с версии 1.17: кто ещё не обновился, не виден.</i>",
  ].join("\n");
}
